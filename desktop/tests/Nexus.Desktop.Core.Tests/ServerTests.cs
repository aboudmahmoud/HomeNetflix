using Nexus.Desktop.Core.Server;
using Xunit;

namespace Nexus.Desktop.Core.Tests;

public class ServerTests
{
    private const string Repo = @"C:\src\HomeNetfilx";
    private const string DesktopBin = Repo + @"\desktop\src\Nexus.Desktop\bin\Debug\net10.0-windows";
    private const string DevJar = Repo + @"\backend\build\libs\nexus-backend.jar";
    private const string StudioJava = @"C:\Program Files\Android\Android Studio\jbr\bin\java.exe";

    private static ServerLocator Locator(Dictionary<string, string> env, params string[] files) =>
        new(name => env.GetValueOrDefault(name), files.Contains);

    [Fact]
    public void DevelopmentLayoutUsesTheRepositoryJarAndBackendDataFolder()
    {
        var env = new Dictionary<string, string> { ["ProgramFiles"] = @"C:\Program Files" };
        var launch = Locator(env, DevJar, StudioJava).Find(DesktopBin, out var problem);

        Assert.Null(problem);
        Assert.NotNull(launch);
        Assert.Equal(DevJar, launch.JarPath);
        Assert.Equal(StudioJava, launch.JavaPath);
        Assert.Equal(Repo + @"\backend\data", launch.DataDir);
        Assert.Equal(8420, launch.Port);
        Assert.Equal(["-jar", DevJar, $@"--nexus.data-dir={Repo}\backend\data", "--server.port=8420"], launch.Arguments);
    }

    [Fact]
    public void InstalledLayoutPrefersBundledJavaAndProgramData()
    {
        const string app = @"C:\Program Files\Nexus";
        var env = new Dictionary<string, string>
        {
            ["ProgramData"] = @"C:\ProgramData", ["JAVA_HOME"] = @"C:\jdk", ["NEXUS_PORT"] = "9000",
        };
        var launch = Locator(env, app + @"\server\nexus-backend.jar", app + @"\server\jre\bin\java.exe", @"C:\jdk\bin\java.exe")
            .Find(app, out _);

        Assert.NotNull(launch);
        Assert.Equal(app + @"\server\jre\bin\java.exe", launch.JavaPath);
        Assert.Equal(@"C:\ProgramData\Nexus", launch.DataDir);
        Assert.Equal(9000, launch.Port);
    }

    [Fact]
    public void ExplainsWhatIsMissing()
    {
        var noJar = Locator([], StudioJava).Find(DesktopBin, out var jarProblem);
        Assert.Null(noJar);
        Assert.Contains("nexus-backend.jar", jarProblem);

        var noJava = Locator(new Dictionary<string, string> { ["PATH"] = @"C:\Windows" }, DevJar).Find(DesktopBin, out var javaProblem);
        Assert.Null(noJava);
        Assert.Contains("Java", javaProblem);
    }

    [Fact]
    public void FindsJavaOnPathAndTheServiceHostBuildOutput()
    {
        var env = new Dictionary<string, string> { ["PATH"] = @"C:\Windows;""C:\Tools\jdk\bin""" };
        const string host = Repo + @"\desktop\src\Nexus.ServiceHost\bin\Debug\net10.0-windows\Nexus.ServiceHost.exe";
        var locator = Locator(env, DevJar, @"C:\Tools\jdk\bin\java.exe", host);

        Assert.Equal(@"C:\Tools\jdk\bin\java.exe", locator.Find(DesktopBin, out _)!.JavaPath);
        Assert.Equal(host, locator.FindServiceHost(DesktopBin));
    }

    [Fact]
    public void FfmpegOnPathIsPassedToTheServerAndToTheService()
    {
        const string ffmpeg = @"C:\Tools\ffmpeg\bin";
        var env = new Dictionary<string, string> { ["ProgramFiles"] = @"C:\Program Files", ["PATH"] = @"C:\Windows;" + ffmpeg };
        var launch = Locator(env, DevJar, StudioJava, ffmpeg + @"\ffmpeg.exe", ffmpeg + @"\ffprobe.exe").Find(DesktopBin, out _)!;

        Assert.Equal(ffmpeg, launch.FfmpegDir);
        Assert.Contains($"--nexus.ffmpeg.dir={ffmpeg}", launch.Arguments);
        Assert.Equal(
            [$"NEXUS_JAVA={StudioJava}", $"NEXUS_JAR={DevJar}", $@"NEXUS_DATA_DIR={Repo}\backend\data", "NEXUS_PORT=8420",
             $"NEXUS_FFMPEG_DIR={ffmpeg}"],
            launch.AsEnvironment());

        // The service is handed these values back as environment variables and must end up with the same launch.
        var asService = launch.AsEnvironment().Select(e => e.Split('=', 2)).ToDictionary(p => p[0], p => p[1]);
        var again = Locator(asService, DevJar, StudioJava).Find(@"C:\Windows\System32", out _)!;
        Assert.Equal(launch, again);
    }

    [Fact]
    public void CrashesBackOffAndAHealthyRunResetsIt()
    {
        var policy = new RestartPolicy();
        var quick = TimeSpan.FromSeconds(3);

        Assert.Equal(TimeSpan.FromSeconds(2), policy.AfterExit(1, quick));
        Assert.Equal(TimeSpan.FromSeconds(4), policy.AfterExit(1, quick));
        Assert.Equal(TimeSpan.FromSeconds(8), policy.AfterExit(null, quick));
        for (var i = 0; i < 10; i++) policy.AfterExit(1, quick);
        Assert.Equal(RestartPolicy.MaxDelay, policy.AfterExit(1, quick));

        Assert.Equal(TimeSpan.FromSeconds(2), policy.AfterExit(1, TimeSpan.FromMinutes(10)));
    }

    [Fact]
    public void RequestedRestartIsQuickAndRequestedStopEndsSupervision()
    {
        var policy = new RestartPolicy();
        Assert.Equal(TimeSpan.FromSeconds(1), policy.AfterExit(0, TimeSpan.FromSeconds(30)));
        Assert.Null(policy.AfterExit(RestartPolicy.StopRequested, TimeSpan.FromSeconds(30)));
    }
}
