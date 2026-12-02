namespace Nexus.Desktop.Core.Server;

/// <summary>Everything needed to run the Nexus server process on this PC.</summary>
public sealed record ServerLaunch(string JavaPath, string JarPath, string DataDir, int Port, string? FfmpegDir = null)
{
    public IReadOnlyList<string> Arguments =>
    [
        "-jar", JarPath, $"--nexus.data-dir={DataDir}", $"--server.port={Port}",
        .. FfmpegDir is null ? Array.Empty<string>() : [$"--nexus.ffmpeg.dir={FfmpegDir}"],
    ];

    /// <summary>The same choices as environment variables, so a Windows service (another account) uses them too.</summary>
    public IReadOnlyList<string> AsEnvironment() =>
    [
        $"NEXUS_JAVA={JavaPath}", $"NEXUS_JAR={JarPath}", $"NEXUS_DATA_DIR={DataDir}", $"NEXUS_PORT={Port}",
        .. FfmpegDir is null ? Array.Empty<string>() : [$"NEXUS_FFMPEG_DIR={FfmpegDir}"],
    ];
}

/// <summary>
/// Finds the Java runtime, the server jar and the data folder on this PC, for the service host and for the desktop
/// app's "Start server" button. Installed layout: <c>server\nexus-backend.jar</c> and <c>server\jre</c> next to the
/// executable. Development layout: the repository's <c>backend\build\libs\nexus-backend.jar</c> with data in
/// <c>backend\data</c>. Environment variables NEXUS_JAVA, NEXUS_JAR, NEXUS_DATA_DIR and NEXUS_PORT override each part.
/// </summary>
public sealed class ServerLocator(Func<string, string?> env, Func<string, bool> fileExists)
{
    public const int DefaultPort = 8420;
    private const string JarName = "nexus-backend.jar";

    public static ServerLocator ForThisPc() => new(Environment.GetEnvironmentVariable, File.Exists);

    /// <returns>null with <paramref name="problem"/> set when Java or the server jar cannot be found.</returns>
    public ServerLaunch? Find(string baseDir, out string? problem)
    {
        problem = null;
        var (jar, repoRoot) = FindJar(baseDir);
        if (jar is null)
        {
            problem = "The Nexus server files (nexus-backend.jar) were not found. Build the backend or set NEXUS_JAR.";
            return null;
        }
        var java = FindJava(baseDir);
        if (java is null)
        {
            problem = "Java 21 or newer was not found. Install it or set NEXUS_JAVA to java.exe.";
            return null;
        }
        var dataDir = env("NEXUS_DATA_DIR") is { Length: > 0 } d ? d
            : repoRoot is not null ? Path.Combine(repoRoot, "backend", "data")
            : Path.Combine(env("ProgramData") ?? @"C:\ProgramData", "Nexus");
        var port = int.TryParse(env("NEXUS_PORT"), out var p) && p is > 0 and < 65536 ? p : DefaultPort;
        return new ServerLaunch(java, jar, dataDir, port, FindFfmpeg());
    }

    /// <summary>The service host executable: next to this app (installed) or in the repository's build output.</summary>
    public string? FindServiceHost(string baseDir)
    {
        const string exe = "Nexus.ServiceHost.exe";
        var local = Path.Combine(baseDir, exe);
        if (fileExists(local)) return local;
        foreach (var dir in Ancestors(baseDir))
        {
            foreach (var config in new[] { "Release", "Debug" })
            {
                var candidate = Path.Combine(dir, "desktop", "src", "Nexus.ServiceHost", "bin", config, "net10.0-windows", exe);
                if (fileExists(candidate)) return candidate;
            }
        }
        return null;
    }

    private (string? Jar, string? RepoRoot) FindJar(string baseDir)
    {
        if (env("NEXUS_JAR") is { Length: > 0 } explicitJar) return (fileExists(explicitJar) ? explicitJar : null, null);
        var installed = Path.Combine(baseDir, "server", JarName);
        if (fileExists(installed)) return (installed, null);
        foreach (var dir in Ancestors(baseDir))
        {
            var dev = Path.Combine(dir, "backend", "build", "libs", JarName);
            if (fileExists(dev)) return (dev, dir);
        }
        return (null, null);
    }

    private string? FindJava(string baseDir)
    {
        if (env("NEXUS_JAVA") is { Length: > 0 } explicitJava) return fileExists(explicitJava) ? explicitJava : null;
        var candidates = new List<string> { Path.Combine(baseDir, "server", "jre", "bin", "java.exe") };
        if (env("JAVA_HOME") is { Length: > 0 } home) candidates.Add(Path.Combine(home, "bin", "java.exe"));
        var programFiles = env("ProgramFiles") ?? @"C:\Program Files";
        candidates.Add(Path.Combine(programFiles, "Android", "Android Studio", "jbr", "bin", "java.exe"));
        foreach (var dir in (env("PATH") ?? "").Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            candidates.Add(Path.Combine(dir.Trim('"'), "java.exe"));
        }
        return candidates.FirstOrDefault(fileExists);
    }

    /// <summary>The folder holding ffmpeg.exe and ffprobe.exe, or null to let the server look for itself.</summary>
    private string? FindFfmpeg()
    {
        if (env("NEXUS_FFMPEG_DIR") is { Length: > 0 } explicitDir) return explicitDir;
        foreach (var dir in (env("PATH") ?? "").Split(Path.PathSeparator, StringSplitOptions.RemoveEmptyEntries))
        {
            var d = dir.Trim('"');
            if (fileExists(Path.Combine(d, "ffmpeg.exe")) && fileExists(Path.Combine(d, "ffprobe.exe"))) return d;
        }
        if (env("LOCALAPPDATA") is { Length: > 0 } local)
        {
            var packages = Path.Combine(local, "Microsoft", "WinGet", "Packages");
            if (Directory.Exists(packages))
            {
                foreach (var bin in Directory.EnumerateDirectories(packages, "Gyan.FFmpeg*")
                             .SelectMany(p => Directory.EnumerateDirectories(p, "*", SearchOption.TopDirectoryOnly))
                             .Select(p => Path.Combine(p, "bin")).OrderDescending())
                {
                    if (fileExists(Path.Combine(bin, "ffmpeg.exe")) && fileExists(Path.Combine(bin, "ffprobe.exe"))) return bin;
                }
            }
        }
        return null;
    }

    private static IEnumerable<string> Ancestors(string start)
    {
        for (var dir = new DirectoryInfo(start); dir is not null; dir = dir.Parent)
        {
            yield return dir.FullName;
        }
    }
}
