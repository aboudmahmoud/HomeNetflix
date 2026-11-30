using System.Diagnostics;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Server;

namespace Nexus.ServiceHost;

/// <summary>
/// Runs the Nexus server (Java) and keeps it running: starts it, checks <c>/api/v1/system/health</c> every 5 s,
/// restarts it after a crash or when it stops answering (with back-off), and stops it gracefully when the host
/// stops. If a server is already answering on the port (started some other way) it is left alone and watched.
/// </summary>
internal sealed class ServerSupervisor(ServerLaunch launch, ILogger<ServerSupervisor> log, IHostApplicationLifetime lifetime)
    : BackgroundService
{
    private static readonly TimeSpan CheckInterval = TimeSpan.FromSeconds(5);
    private static readonly TimeSpan StartupGrace = TimeSpan.FromSeconds(120);
    private const int FailedChecksBeforeRestart = 6; // 30 s without an answer

    private readonly JobObject _job = new();
    private readonly NexusClient _client = new(new Uri($"http://localhost:{launch.Port}/"));
    private readonly Queue<string> _recentOutput = new();
    private Process? _process;

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        log.LogInformation("Nexus service host: java {Java}, server {Jar}, data {Data}, port {Port}",
            launch.JavaPath, launch.JarPath, launch.DataDir, launch.Port);
        var policy = new RestartPolicy();
        while (!stoppingToken.IsCancellationRequested)
        {
            if (await _client.IsHealthyAsync(stoppingToken))
            {
                // Another server (not ours) owns the port: watch it, take over if it goes away.
                log.LogInformation("A Nexus server is already running on port {Port}; watching it", launch.Port);
                while (!stoppingToken.IsCancellationRequested && await _client.IsHealthyAsync(stoppingToken))
                {
                    await Delay(TimeSpan.FromSeconds(10), stoppingToken);
                }
                continue;
            }

            var started = DateTime.UtcNow;
            int? exitCode;
            try
            {
                exitCode = await RunOnceAsync(stoppingToken);
            }
            catch (Exception e) when (e is System.ComponentModel.Win32Exception or InvalidOperationException)
            {
                log.LogError(e, "Could not start the Nexus server");
                exitCode = -1;
            }
            if (stoppingToken.IsCancellationRequested) break;

            var delay = policy.AfterExit(exitCode, DateTime.UtcNow - started);
            if (delay is null)
            {
                log.LogInformation("The server was stopped from the dashboard; the service host stops too");
                lifetime.StopApplication();
                break;
            }
            log.LogWarning("Nexus server stopped (exit code {Code}); starting it again in {Delay:0} s. Last output:{Output}",
                exitCode, delay.Value.TotalSeconds, Environment.NewLine + string.Join(Environment.NewLine, _recentOutput));
            await Delay(delay.Value, stoppingToken);
        }
    }

    /// <summary>Starts the server and returns its exit code when it exits (or null if it was killed for not answering).</summary>
    private async Task<int?> RunOnceAsync(CancellationToken stoppingToken)
    {
        Directory.CreateDirectory(launch.DataDir);
        var info = new ProcessStartInfo(launch.JavaPath)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            WorkingDirectory = launch.DataDir,
        };
        foreach (var arg in launch.Arguments) info.ArgumentList.Add(arg);
        info.Environment["NEXUS_DATA_DIR"] = launch.DataDir;

        var process = new Process { StartInfo = info, EnableRaisingEvents = true };
        process.OutputDataReceived += (_, e) => Remember(e.Data);
        process.ErrorDataReceived += (_, e) => Remember(e.Data);
        process.Start();
        _job.Add(process);
        process.BeginOutputReadLine();
        process.BeginErrorReadLine();
        _process = process;
        log.LogInformation("Started the Nexus server (pid {Pid})", process.Id);

        var startedAt = DateTime.UtcNow;
        var healthy = false;
        var failed = 0;
        while (!stoppingToken.IsCancellationRequested && !process.HasExited)
        {
            await Delay(CheckInterval, stoppingToken);
            if (process.HasExited || stoppingToken.IsCancellationRequested) break;
            if (await _client.IsHealthyAsync(stoppingToken))
            {
                if (!healthy) log.LogInformation("Nexus server is up on port {Port}", launch.Port);
                healthy = true;
                failed = 0;
            }
            else if (healthy || DateTime.UtcNow - startedAt > StartupGrace)
            {
                if (++failed >= FailedChecksBeforeRestart)
                {
                    log.LogError("Nexus server stopped answering; restarting it");
                    process.Kill(entireProcessTree: true);
                    await process.WaitForExitAsync(CancellationToken.None);
                    _process = null;
                    return null;
                }
            }
        }
        if (stoppingToken.IsCancellationRequested) return null;
        await process.WaitForExitAsync(CancellationToken.None);
        _process = null;
        return process.ExitCode;
    }

    public override async Task StopAsync(CancellationToken cancellationToken)
    {
        var process = _process;
        if (process is not null && !process.HasExited)
        {
            log.LogInformation("Stopping the Nexus server");
            try
            {
                await _client.ShutdownServerAsync(restart: false, cancellationToken);
                using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(20));
                await process.WaitForExitAsync(timeout.Token);
            }
            catch (Exception e) when (e is NexusApiException or HttpRequestException or OperationCanceledException)
            {
                log.LogWarning("The server did not stop in time; ending it");
            }
            if (!process.HasExited) process.Kill(entireProcessTree: true);
        }
        await base.StopAsync(cancellationToken);
    }

    public override void Dispose()
    {
        _client.Dispose();
        _job.Dispose(); // kills anything still in the job
        base.Dispose();
    }

    private void Remember(string? line)
    {
        if (line is null) return;
        lock (_recentOutput)
        {
            _recentOutput.Enqueue(line);
            while (_recentOutput.Count > 40) _recentOutput.Dequeue();
        }
    }

    private static async Task Delay(TimeSpan delay, CancellationToken ct)
    {
        try
        {
            await Task.Delay(delay, ct);
        }
        catch (OperationCanceledException)
        {
            // stopping
        }
    }
}
