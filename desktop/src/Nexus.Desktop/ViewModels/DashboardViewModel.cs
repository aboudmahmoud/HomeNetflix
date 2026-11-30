using System.Collections.ObjectModel;
using System.Globalization;
using System.IO;
using System.Windows;
using System.Windows.Threading;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Server;

namespace Nexus.Desktop.ViewModels;

public sealed record MeterViewModel(string Label, string Value, double Fraction);

public sealed record StreamRowViewModel(string Title, string Client, string Method, bool Converting, string Position,
    double Fraction, bool Paused);

public sealed record ScanRowViewModel(string Library, string Status, string When);

/// <summary>
/// Server dashboard (server PC only): status, addresses other devices connect to, CPU/memory/disk use, who is watching
/// what, recent scans; start, restart or stop the server; start it with Windows. Refreshes every 2 s while shown.
/// </summary>
public sealed partial class DashboardViewModel : PageViewModel
{
    private readonly DispatcherTimer _poll;
    private bool _busy;

    public DashboardViewModel(Shell shell) : base(shell)
    {
        _poll = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2) };
        _poll.Tick += async (_, _) => await PollAsync();
        CanStartServer = ServerControl.CanStart;
        CanStartWithWindows = ServerControl.ServiceHostPath is not null;
        _startsWithWindows = ServerControl.StartsWithWindows;
    }

    public override string? NavKey => "server";

    public ObservableCollection<string> Addresses { get; } = [];
    public ObservableCollection<MeterViewModel> Meters { get; } = [];
    public ObservableCollection<MeterViewModel> Disks { get; } = [];
    public ObservableCollection<StreamRowViewModel> Streams { get; } = [];
    public ObservableCollection<ScanRowViewModel> Scans { get; } = [];

    [ObservableProperty] private bool _isRunning;
    [ObservableProperty] private bool _isRemote;
    [ObservableProperty] private bool _isStarting;
    [ObservableProperty] private string _statusText = "Checking…";
    [ObservableProperty] private string? _serverName;
    [ObservableProperty] private string? _version;
    [ObservableProperty] private string? _dataDir;
    [ObservableProperty] private string _streamsTitle = "Watching now";
    [ObservableProperty] private string? _actionMessage;
    [ObservableProperty] private bool _startsWithWindows;

    public bool CanStartServer { get; }
    public bool CanStartWithWindows { get; }

    public void Start() => _poll.Start();

    public void Stop() => _poll.Stop();

    protected override Task LoadAsync() => PollAsync();

    private async Task PollAsync()
    {
        if (_busy) return;
        _busy = true;
        try
        {
            var dashboard = await Api.DashboardAsync();
            var scans = await Api.ScanJobsAsync();
            var libraries = await Api.LibrariesAsync();
            Apply(dashboard, scans, libraries);
            IsStarting = false;
        }
        catch (NexusApiException e) when (e.Code == "ADMIN_LOCALHOST_ONLY")
        {
            IsRunning = true;
            IsRemote = true;
            StatusText = "Running on another PC";
            _poll.Stop();
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException)
        {
            IsRunning = false;
            StatusText = IsStarting ? "Starting…" : "Not running";
            Streams.Clear();
        }
        finally
        {
            _busy = false;
        }
    }

    private void Apply(DashboardResponse d, List<ScanJobResponse> scans, List<LibraryResponse> libraries)
    {
        IsRunning = true;
        IsRemote = false;
        ServerName = d.Server.ServerName;
        Version = "Version " + d.Server.Version;
        DataDir = d.Server.DataDir;
        StatusText = "Running for " + Duration(TimeSpan.FromSeconds(d.Server.UptimeSeconds));

        Sync(Addresses, d.Server.Addresses.Select(a => $"http://{a}:{d.Server.Port}").ToList());

        var meters = new List<MeterViewModel>();
        if (d.Machine.CpuPercent is { } cpu)
        {
            meters.Add(new MeterViewModel("CPU (whole PC)", $"{cpu:0}%", cpu / 100));
        }
        if (d.Machine.ServerCpuPercent is { } serverCpu)
        {
            meters.Add(new MeterViewModel("CPU (Nexus server)", $"{serverCpu:0}%", serverCpu / 100));
        }
        if (d.Machine is { MemoryTotalBytes: { } total and > 0, MemoryUsedBytes: { } used })
        {
            meters.Add(new MeterViewModel("Memory (whole PC)", $"{Bytes(used)} of {Bytes(total)}", (double)used / total));
        }
        if (d.Machine.ServerMemoryMaxBytes > 0)
        {
            meters.Add(new MeterViewModel("Memory (Nexus server)",
                $"{Bytes(d.Machine.ServerMemoryUsedBytes)} of {Bytes(d.Machine.ServerMemoryMaxBytes)}",
                (double)d.Machine.ServerMemoryUsedBytes / d.Machine.ServerMemoryMaxBytes));
        }
        Sync(Meters, meters);

        Sync(Disks, d.Disks.Select(disk => new MeterViewModel(disk.Path,
            $"{Bytes(disk.FreeBytes)} free of {Bytes(disk.TotalBytes)}",
            disk.TotalBytes > 0 ? 1 - (double)disk.FreeBytes / disk.TotalBytes : 0)).ToList());

        Sync(Streams, d.Streams.Select(s => new StreamRowViewModel(
            s.Title, s.Client,
            s.Method switch { "DIRECT_PLAY" => "Original file", "DIRECT_STREAM" => "Repackaged", _ => "Converting" },
            s.Transcoding,
            s.DurationMs is { } dur and > 0 ? $"{Clock(s.PositionMs)} / {Clock(dur)}" : Clock(s.PositionMs),
            s.DurationMs is { } total2 and > 0 ? (double)s.PositionMs / total2 : 0,
            s.Paused)).ToList());
        StreamsTitle = d.Streams.Count switch
        {
            0 => "Watching now",
            _ => $"Watching now · {d.Streams.Count}" + (d.Transcodes > 0 ? $" ({d.Transcodes} converting)" : ""),
        };

        var names = libraries.ToDictionary(l => l.Id, l => l.Name);
        Sync(Scans, scans.Take(6).Select(j => new ScanRowViewModel(
            j.LibraryId is { } id && names.TryGetValue(id, out var n) ? n : "All libraries",
            j.Status switch
            {
                "RUNNING" => j.FilesTotal > 0 ? $"Scanning {j.FilesDone} of {j.FilesTotal}" : "Looking for files",
                "QUEUED" => "Waiting",
                "COMPLETED" => $"{j.FilesAdded} added, {j.FilesUpdated} updated, {j.FilesRemoved} removed"
                               + (j.ErrorCount > 0 ? $", {j.ErrorCount} problems" : ""),
                "FAILED" => "Failed",
                "CANCELLED" => "Cancelled",
                _ => j.Status,
            },
            When(j.FinishedAt ?? j.StartedAt))).ToList());
    }

    // ------------------------------------------------------------ actions

    [RelayCommand]
    private void StartServer()
    {
        ActionMessage = ServerControl.Start();
        if (ActionMessage is null)
        {
            IsStarting = true;
            StatusText = "Starting…";
        }
    }

    [RelayCommand]
    private async Task RestartServerAsync()
    {
        if (!Confirm("Restart the Nexus server? Anyone watching will be interrupted for a few seconds.")) return;
        await ShutdownAsync(restart: true);
    }

    [RelayCommand]
    private async Task StopServerAsync()
    {
        if (!Confirm("Stop the Nexus server? Nobody can watch until it is started again.")) return;
        await ShutdownAsync(restart: false);
    }

    private async Task ShutdownAsync(bool restart)
    {
        try
        {
            await Api.ShutdownServerAsync(restart);
            IsStarting = restart;
            ActionMessage = restart && ServerControl.ServiceHostPath is null
                ? "The server stopped. Press Start server to run it again."
                : null;
            StatusText = restart ? "Restarting…" : "Stopping…";
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            ActionMessage = Describe(e);
        }
    }

    partial void OnStartsWithWindowsChanged(bool value)
    {
        try
        {
            ServerControl.StartsWithWindows = value;
        }
        catch (Exception e) when (e is UnauthorizedAccessException or System.Security.SecurityException or IOException)
        {
            ActionMessage = "Could not change the startup setting: " + e.Message;
        }
    }

    [RelayCommand]
    private void CopyAddress(string address) => Clipboard.SetText(address);

    [RelayCommand]
    private void OpenDataFolder()
    {
        if (DataDir is not null) ServerControl.OpenFolder(DataDir);
    }

    [RelayCommand]
    private void OpenLogs()
    {
        if (DataDir is not null) ServerControl.OpenFolder(Path.Combine(DataDir, "logs"));
    }

    // ------------------------------------------------------------ formatting

    private static bool Confirm(string text) =>
        MessageBox.Show(text, "Nexus server", MessageBoxButton.OKCancel, MessageBoxImage.Question) == MessageBoxResult.OK;

    private static void Sync<T>(ObservableCollection<T> target, IReadOnlyList<T> items)
    {
        if (target.SequenceEqual(items)) return;
        target.Clear();
        foreach (var item in items) target.Add(item);
    }

    public static string Bytes(long bytes)
    {
        string[] units = ["B", "KB", "MB", "GB", "TB"];
        double value = bytes;
        var unit = 0;
        while (value >= 1024 && unit < units.Length - 1)
        {
            value /= 1024;
            unit++;
        }
        return value.ToString(value >= 100 || unit == 0 ? "0" : "0.0", CultureInfo.CurrentCulture) + " " + units[unit];
    }

    public static string Duration(TimeSpan t) =>
        t.TotalDays >= 1 ? $"{(int)t.TotalDays} d {t.Hours} h"
        : t.TotalHours >= 1 ? $"{(int)t.TotalHours} h {t.Minutes} min"
        : t.TotalMinutes >= 1 ? $"{(int)t.TotalMinutes} min"
        : "less than a minute";

    private static string Clock(long ms)
    {
        var t = TimeSpan.FromMilliseconds(ms);
        return t.TotalHours >= 1 ? t.ToString(@"h\:mm\:ss", CultureInfo.InvariantCulture)
            : t.ToString(@"m\:ss", CultureInfo.InvariantCulture);
    }

    private static string When(string? iso) =>
        DateTimeOffset.TryParse(iso, CultureInfo.InvariantCulture, DateTimeStyles.None, out var t)
            ? t.LocalDateTime.ToString("g", CultureInfo.CurrentCulture)
            : "";
}
