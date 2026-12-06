using System.Collections.ObjectModel;
using System.Windows.Threading;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Playback;

namespace Nexus.Desktop.ViewModels;

public sealed record ProblemFileViewModel(string Name, string? Folder, string Message);

public sealed record ProblemGroupViewModel(string Reason, string Hint, IReadOnlyList<ProblemFileViewModel> Files)
{
    public string CountText => " · " + Files.Count;
}

public sealed partial class LibraryItemViewModel(LibraryResponse library, LibrariesViewModel owner) : ObservableObject
{
    public LibraryResponse Library { get; } = library;
    public string Name => Library.Name;
    public string Kind => LibrariesViewModel.TypeLabel(Library.ContentType);
    public IReadOnlyList<FolderResponse> Folders => Library.Folders;

    [ObservableProperty] private string? _scanStatus;
    [ObservableProperty] private double _scanProgress;
    [ObservableProperty] private bool _isScanning;
    [ObservableProperty] private bool _hasProblems;
    [ObservableProperty] private bool _problemsExpanded;
    [ObservableProperty] private string _problemsTitle = "";
    [ObservableProperty] private IReadOnlyList<ProblemGroupViewModel> _problemGroups = [];

    private long? _problemsJobId;

    public string ProblemsSubtitle => ProblemsExpanded
        ? "They are skipped or shown without details. Click to hide."
        : "They are skipped or shown without details. Click to see which ones and why.";

    public string ProblemsChevron => ProblemsExpanded ? "" : "";

    partial void OnProblemsExpandedChanged(bool value)
    {
        OnPropertyChanged(nameof(ProblemsSubtitle));
        OnPropertyChanged(nameof(ProblemsChevron));
    }

    [RelayCommand]
    private async Task ToggleProblemsAsync()
    {
        ProblemsExpanded = !ProblemsExpanded;
        if (!ProblemsExpanded || _problemsJobId is not { } jobId || ProblemGroups.Count > 0) return;
        try
        {
            var issues = await owner.Api.ScanIssuesAsync(jobId);
            ProblemGroups = issues
                .Select(i => (Issue: i, Text: Nexus.Desktop.Core.Library.ScanIssueText.Explain(i.Message)))
                .GroupBy(x => x.Text.Reason)
                .Select(g => new ProblemGroupViewModel(g.Key, g.First().Text.Hint, g.Select(x => File(x.Issue)).ToList()))
                .ToList();
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            ProblemGroups = [new ProblemGroupViewModel("Could not load the list", PageViewModel.Describe(e), [])];
        }
    }

    private static ProblemFileViewModel File(ScanIssueResponse issue)
    {
        var path = issue.RelativePath ?? "";
        var cut = Math.Max(path.LastIndexOf('\\'), path.LastIndexOf('/'));
        return cut < 0
            ? new ProblemFileViewModel(path.Length > 0 ? path : "(library folder)", null, issue.Message)
            : new ProblemFileViewModel(path[(cut + 1)..], path[..cut].Replace("\\", " › ").Replace("/", " › "), issue.Message);
    }

    public void Apply(ScanJobResponse? job)
    {
        if (job is null)
        {
            IsScanning = false;
            ScanStatus = Library.LastScanAt is null ? "Not scanned yet" : "Last scanned " + Local(Library.LastScanAt);
            return;
        }
        IsScanning = job.Status is "QUEUED" or "RUNNING";
        var problems = IsScanning ? 0 : job.ErrorCount;
        if (_problemsJobId != job.Id)
        {
            _problemsJobId = job.Id;
            ProblemGroups = [];
            ProblemsExpanded = false;
        }
        HasProblems = problems > 0;
        ProblemsTitle = problems == 1 ? "1 file had problems in the last scan" : $"{problems} files had problems in the last scan";
        ScanProgress = job.FilesTotal > 0 ? (double)job.FilesDone / job.FilesTotal : 0;
        ScanStatus = job.Status switch
        {
            "QUEUED" => "Waiting to scan…",
            "RUNNING" => job.FilesTotal > 0 ? $"Scanning {job.FilesDone} of {job.FilesTotal} files…" : "Looking for files…",
            "COMPLETED" => $"Scan finished: {job.FilesAdded} added, {job.FilesUpdated} updated, {job.FilesRemoved} removed",
            "FAILED" => "Scan failed",
            "CANCELLED" => "Scan cancelled",
            _ => job.Status,
        };
    }

    [RelayCommand]
    private Task ScanAsync() => owner.RunAsync(() => owner.Api.ScanAsync(Library.Id));

    [RelayCommand]
    private Task RemoveFolderAsync(FolderResponse folder) =>
        owner.RunAsync(() => owner.Api.RemoveFolderAsync(Library.Id, folder.Id), reload: true);

    [RelayCommand]
    private Task DeleteAsync() => owner.ConfirmDeleteAsync(this);

    [RelayCommand]
    private void AddFolder() => owner.PickFolder(path => owner.RunAsync(async () =>
    {
        await owner.Api.AddFolderAsync(Library.Id, path);
        await owner.Api.ScanAsync(Library.Id);
    }, reload: true));

    private static string Local(string iso) =>
        DateTimeOffset.TryParse(iso, out var t) ? t.LocalDateTime.ToString("g") : iso;
}

public sealed record DriveViewModel(string Path, string Label);

/// <summary>
/// Add folders from this PC as libraries and watch their scans. The server only allows this from the server PC.
/// </summary>
public sealed partial class LibrariesViewModel : PageViewModel
{
    public static readonly IReadOnlyList<KeyValuePair<string, string>> ContentTypes =
    [
        new("MOVIES", "Movies"), new("SHOWS", "TV Shows"), new("ANIME", "Anime"), new("MIXED", "Mixed"),
    ];

    private readonly DispatcherTimer _poll;
    private Func<string, Task>? _onFolderPicked;

    public LibrariesViewModel(Shell shell, bool startAdding) : base(shell)
    {
        IsAdding = startAdding;
        _poll = new DispatcherTimer { Interval = TimeSpan.FromSeconds(2) };
        _poll.Tick += async (_, _) => await PollScansAsync();
    }

    public new NexusClient Api => base.Api;
    public override string? NavKey => "libraries";

    public ObservableCollection<LibraryItemViewModel> Libraries { get; } = [];

    // ---- new library form
    [ObservableProperty] private bool _isAdding;
    [ObservableProperty] private string _newType = "MOVIES";
    [ObservableProperty] private string _newName = "";
    public ObservableCollection<string> NewFolders { get; } = [];

    // ---- folder picker
    [ObservableProperty] private bool _isPicking;
    [ObservableProperty] private string? _pickerPath;
    [ObservableProperty] private string? _pickerParent;
    [ObservableProperty] private string? _pickerError;
    public ObservableCollection<DriveViewModel> Drives { get; } = [];
    public ObservableCollection<DirectoryEntry> Directories { get; } = [];

    public static string TypeLabel(string type) =>
        ContentTypes.FirstOrDefault(t => t.Key == type).Value ?? type;

    protected override async Task LoadAsync()
    {
        var libraries = await Api.LibrariesAsync();
        Libraries.Clear();
        foreach (var lib in libraries) Libraries.Add(new LibraryItemViewModel(lib, this));
        await PollScansAsync();
        if (Libraries.Count == 0) IsAdding = true;
        if (IsAdding && NewFolders.Count == 0 && !IsPicking) PickForNewLibrary();
    }

    public void Start() => _poll.Start();

    public void Stop() => _poll.Stop();

    private async Task PollScansAsync()
    {
        try
        {
            var jobs = await Api.ScanJobsAsync();
            var wasScanning = Libraries.Any(l => l.IsScanning);
            foreach (var lib in Libraries)
            {
                lib.Apply(jobs.Where(j => j.LibraryId == lib.Library.Id).MaxBy(j => j.Id));
            }
            if (wasScanning && !Libraries.Any(l => l.IsScanning))
            {
                Shell.LibraryChanged();
            }
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            // polling is best effort; the page shows load errors
        }
    }

    // ------------------------------------------------------------ new library

    [RelayCommand]
    private void BeginAdd()
    {
        IsAdding = true;
        NewFolders.Clear();
        NewName = "";
        PickForNewLibrary();
    }

    [RelayCommand]
    private void CancelAdd()
    {
        IsAdding = false;
        IsPicking = false;
        NewFolders.Clear();
    }

    [RelayCommand]
    private void AddNewFolder() => PickForNewLibrary();

    [RelayCommand]
    private void RemoveNewFolder(string path) => NewFolders.Remove(path);

    private void PickForNewLibrary() => PickFolder(path =>
    {
        if (!NewFolders.Contains(path, StringComparer.OrdinalIgnoreCase)) NewFolders.Add(path);
        if (NewName.Length == 0) NewName = System.IO.Path.GetFileName(path.TrimEnd('\\', '/')) is { Length: > 0 } n ? n : TypeLabel(NewType);
        return Task.CompletedTask;
    });

    [RelayCommand]
    private Task CreateAsync()
    {
        if (NewFolders.Count == 0)
        {
            Error = "Choose at least one folder.";
            return Task.CompletedTask;
        }
        var name = NewName.Trim().Length > 0 ? NewName.Trim() : TypeLabel(NewType);
        return RunAsync(async () =>
        {
            await Api.CreateLibraryAsync(new CreateLibraryRequest(name, NewType, NewFolders.ToList(), ScanNow: true));
            IsAdding = false;
            NewFolders.Clear();
            NewName = "";
        }, reload: true);
    }

    // ------------------------------------------------------------ folder picker

    public void PickFolder(Func<string, Task> onPicked)
    {
        _onFolderPicked = onPicked;
        IsPicking = true;
        _ = ShowDrivesAsync();
    }

    [RelayCommand]
    private async Task ShowDrivesAsync()
    {
        PickerError = null;
        PickerPath = null;
        PickerParent = null;
        Directories.Clear();
        try
        {
            var drives = await Api.DrivesAsync();
            Drives.Clear();
            foreach (var d in drives)
            {
                var label = d.TotalBytes is > 0
                    ? $"{d.Path}   {PlaybackFormat.Bytes(d.FreeBytes)} free of {PlaybackFormat.Bytes(d.TotalBytes)}"
                    : d.Path;
                Drives.Add(new DriveViewModel(d.Path, label));
            }
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            PickerError = Describe(e);
        }
    }

    [RelayCommand]
    private async Task OpenFolderAsync(string path)
    {
        PickerError = null;
        try
        {
            var listing = await Api.BrowseFolderAsync(path);
            Drives.Clear();
            PickerPath = listing.Path;
            PickerParent = listing.Parent;
            Directories.Clear();
            foreach (var d in listing.Directories) Directories.Add(d);
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            PickerError = Describe(e);
        }
    }

    [RelayCommand]
    private Task UpAsync() => PickerParent is null ? ShowDrivesAsync() : OpenFolderAsync(PickerParent);

    [RelayCommand]
    private async Task UseFolderAsync()
    {
        if (PickerPath is null || _onFolderPicked is null) return;
        var path = PickerPath;
        IsPicking = false;
        await _onFolderPicked(path);
    }

    [RelayCommand]
    private void CancelPick() => IsPicking = false;

    // ------------------------------------------------------------ helpers

    public async Task ConfirmDeleteAsync(LibraryItemViewModel library)
    {
        var answer = System.Windows.MessageBox.Show(
            $"Remove the library \"{library.Name}\" from Nexus?\n\nYour video files are not touched; only Nexus forgets them.",
            "Remove library", System.Windows.MessageBoxButton.OKCancel, System.Windows.MessageBoxImage.Question);
        if (answer == System.Windows.MessageBoxResult.OK)
        {
            await RunAsync(() => Api.DeleteLibraryAsync(library.Library.Id), reload: true);
            Shell.LibraryChanged();
        }
    }

    public async Task RunAsync(Func<Task> action, bool reload = false)
    {
        Error = null;
        try
        {
            await action();
            if (reload) await RefreshAsync();
            else await PollScansAsync();
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            Error = Describe(e);
        }
    }
}
