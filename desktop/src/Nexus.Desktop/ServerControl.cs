using System.Diagnostics;
using System.IO;
using Microsoft.Win32;
using Nexus.Desktop.Core.Server;

namespace Nexus.Desktop;

/// <summary>
/// Starts the Nexus server on this PC. Prefers the service host (keeps the server running and restarts it after a
/// crash); falls back to starting Java directly. Also manages "start the server when I sign in" (a per-user Run entry,
/// no administrator rights needed).
/// </summary>
public static class ServerControl
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string RunValue = "NexusServer";

    private static readonly ServerLocator Locator = ServerLocator.ForThisPc();

    private static string BaseDir => AppContext.BaseDirectory;

    public static string? ServiceHostPath => Locator.FindServiceHost(BaseDir);

    public static bool CanStart => ServiceHostPath is not null || Locator.Find(BaseDir, out _) is not null;

    /// <summary>The server's data folder (database, logs, caches) if this PC runs one.</summary>
    public static string? DataDir => Locator.Find(BaseDir, out _)?.DataDir;

    /// <returns>null when started, otherwise why not.</returns>
    public static string? Start()
    {
        try
        {
            if (ServiceHostPath is { } host)
            {
                Process.Start(new ProcessStartInfo(host)
                {
                    UseShellExecute = false,
                    CreateNoWindow = true,
                    WorkingDirectory = Path.GetDirectoryName(host)!,
                })?.Dispose();
                return null;
            }
            var launch = Locator.Find(BaseDir, out var problem);
            if (launch is null) return problem;
            Directory.CreateDirectory(launch.DataDir);
            var info = new ProcessStartInfo(launch.JavaPath)
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                WorkingDirectory = launch.DataDir,
            };
            foreach (var arg in launch.Arguments) info.ArgumentList.Add(arg);
            Process.Start(info)?.Dispose();
            return null;
        }
        catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException or IOException)
        {
            return "Could not start the server: " + e.Message;
        }
    }

    public static bool StartsWithWindows
    {
        get
        {
            using var key = Registry.CurrentUser.OpenSubKey(RunKey);
            return key?.GetValue(RunValue) is string;
        }
        set
        {
            using var key = Registry.CurrentUser.CreateSubKey(RunKey);
            if (value && ServiceHostPath is { } host)
            {
                key.SetValue(RunValue, $"\"{host}\"");
            }
            else
            {
                key.DeleteValue(RunValue, throwOnMissingValue: false);
            }
        }
    }

    public static void OpenFolder(string path)
    {
        if (Directory.Exists(path))
        {
            Process.Start(new ProcessStartInfo("explorer.exe", $"\"{path}\"") { UseShellExecute = true })?.Dispose();
        }
    }
}
