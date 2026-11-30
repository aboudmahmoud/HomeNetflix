namespace Nexus.Desktop.Core.Server;

/// <summary>
/// When to start the server again after it stopped. Crashes back off exponentially (2 s, 4 s, 8 s … 60 s) so a broken
/// setup does not spin; a run that stayed up for 5 minutes resets the back-off. A requested restart (exit code 0)
/// comes back after 1 s; exit code <see cref="StopRequested"/> means the owner asked to stop, so the host stops too.
/// </summary>
public sealed class RestartPolicy
{
    /// <summary>The server's exit code for "shut down and do not restart" (POST /admin/system/shutdown?restart=false).</summary>
    public const int StopRequested = 3;

    public static readonly TimeSpan HealthyRun = TimeSpan.FromMinutes(5);
    public static readonly TimeSpan MaxDelay = TimeSpan.FromSeconds(60);
    private static readonly TimeSpan FirstDelay = TimeSpan.FromSeconds(2);

    private TimeSpan _next = FirstDelay;

    /// <returns>How long to wait before starting again, or null to stop supervising.</returns>
    public TimeSpan? AfterExit(int? exitCode, TimeSpan uptime)
    {
        if (exitCode == StopRequested) return null;
        if (uptime >= HealthyRun) _next = FirstDelay;
        if (exitCode == 0) return TimeSpan.FromSeconds(1);
        var delay = _next;
        _next = TimeSpan.FromTicks(Math.Min(_next.Ticks * 2, MaxDelay.Ticks));
        return delay;
    }
}
