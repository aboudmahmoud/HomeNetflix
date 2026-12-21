using System.Collections.ObjectModel;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Playback;

namespace Nexus.Desktop.ViewModels;

/// <summary>A sub-folder tile: opens that folder as its own page (Back returns here).</summary>
public sealed partial class FolderCardViewModel(FolderEntry entry, FolderViewModel owner)
{
    public string Name => entry.Name;
    public string? ThumbnailUrl => owner.AbsoluteUrl(entry.ThumbnailUrl);
    public string Count => entry.FileCount.ToString(System.Globalization.CultureInfo.CurrentCulture);
    public double Progress => entry.FileCount == 0 ? 0 : (double)entry.WatchedCount / entry.FileCount;
    public bool HasProgress => entry.WatchedCount > 0;

    public string Subtitle => (entry.FileCount == 1 ? "1 file" : $"{entry.FileCount} files")
                              + (entry.WatchedCount == 0 ? ""
                                  : entry.WatchedCount == entry.FileCount ? " · watched"
                                  : $" · {entry.WatchedCount} watched");

    [RelayCommand]
    private void Open() => owner.Open(entry.RootId, entry.Path);

    public SectionMoves Moves { get; } = new(owner, new MoveRequest(entry.RootId, entry.Path, null, null), entry.Name, entry.Moved);
}

/// <summary>A video file in the folder, numbered in folder order; clicking plays exactly this file.</summary>
public sealed partial class FileRowViewModel(FileEntry file, int number, FolderViewModel owner, Shell shell)
{
    public string Number { get; } = number.ToString(System.Globalization.CultureInfo.CurrentCulture);
    public string Title => file.Name;
    public string? ThumbnailUrl => owner.AbsoluteUrl(file.ThumbnailUrl);

    public string Meta => string.Join(" · ", new[]
    {
        file.Subtitle,
        file.Resolution is { } r && r != "SD" ? r : null,
        file.DurationMs is { } d ? PlaybackFormat.Time(d) : null,
        file.Played ? "watched" : null,
    }.Where(p => !string.IsNullOrEmpty(p)));

    public double Progress => file.DurationMs is { } d and > 0 ? (double)file.PositionMs / d : 0;
    public bool HasProgress => !file.Played && file.PositionMs > 0 && file.DurationMs is > 0;

    [RelayCommand]
    private void Play() => shell.Play(file.ItemId, startPositionMs: null, fileId: file.FileId);

    public SectionMoves Moves { get; } = new(owner, new MoveRequest(null, null, file.FileId, null), file.Name, file.Moved);
}

/// <summary>
/// "Move to" menu of a folder tile or file row: to another section (Movies, TV Shows, Anime), or back where its library
/// puts it. A folder moves with everything inside it.
/// </summary>
public sealed partial class SectionMoves(FolderViewModel owner, MoveRequest target, string name, bool moved)
{
    public bool CanMoveToMovies => owner.Kind != "MOVIES";
    public bool CanMoveToShows => owner.Kind != "SHOWS";
    public bool CanMoveToAnime => owner.Kind != "ANIME";
    public bool CanUndo { get; } = moved;

    [RelayCommand]
    private Task MoveTo(string? kind) => owner.MoveAsync(target with { Kind = string.IsNullOrEmpty(kind) ? null : kind }, name);
}

public sealed partial class CrumbViewModel(string name, long? rootId, string? path, bool isLast, FolderViewModel owner)
{
    public string Name { get; } = name;
    public bool IsLast { get; } = isLast;
    public bool IsFirst => rootId is null;

    [RelayCommand]
    private void Open()
    {
        if (!IsLast) owner.Open(rootId, path);
    }
}

/// <summary>
/// Movies / TV Shows / Anime as they sit on disk: a folder's sub-folders as tiles and its video files as a numbered list in
/// file-manager order. Each folder is its own page, so Back walks up the way it came.
/// </summary>
public sealed partial class FolderViewModel(Shell shell, string navKey, string title, string kind, long? rootId,
    string? path) : PageViewModel(shell)
{
    public override string? NavKey => navKey;
    public string Title { get; } = title;
    public string Kind => kind;

    /// <summary>What the last move did ("Moved “Naruto” to Anime."), shown above the folder.</summary>
    [ObservableProperty] private string? _notice;

    public ObservableCollection<CrumbViewModel> Breadcrumbs { get; } = [];
    public ObservableCollection<FolderCardViewModel> Folders { get; } = [];
    public ObservableCollection<FileRowViewModel> Files { get; } = [];

    [ObservableProperty] private bool _isEmpty;
    [ObservableProperty] private bool _hasFolders;
    [ObservableProperty] private bool _hasFiles;
    [ObservableProperty] private string _emptyText = "";

    protected override async Task LoadAsync()
    {
        var listing = await Api.FolderAsync(kind, rootId, path);

        Breadcrumbs.Clear();
        Breadcrumbs.Add(new CrumbViewModel(Title, null, null, listing.Breadcrumbs.Count == 0, this));
        for (var i = 0; i < listing.Breadcrumbs.Count; i++)
        {
            var c = listing.Breadcrumbs[i];
            Breadcrumbs.Add(new CrumbViewModel(c.Name, c.RootId, c.Path, i == listing.Breadcrumbs.Count - 1, this));
        }

        Folders.Clear();
        foreach (var folder in listing.Folders) Folders.Add(new FolderCardViewModel(folder, this));
        Files.Clear();
        var n = 1;
        foreach (var file in listing.Files) Files.Add(new FileRowViewModel(file, n++, this, Shell));

        HasFolders = Folders.Count > 0;
        HasFiles = Files.Count > 0;
        IsEmpty = !HasFolders && !HasFiles;
        EmptyText = rootId is null
            ? $"No {Title.ToLowerInvariant()} yet. Add your {Title.ToLowerInvariant()} folder as a library on the Libraries page and it shows here folder by folder."
            : "This folder is empty.";
    }

    internal void Open(long? root, string? folderPath)
    {
        if (root is null) Shell.Navigate(NavKey!);
        else Shell.OpenFolder(NavKey!, Title, kind, root.Value, folderPath ?? "");
    }

    internal async Task MoveAsync(MoveRequest request, string name)
    {
        try
        {
            await Api.MoveToSectionAsync(request);
            Notice = request.Kind is null
                ? $"“{name}” is back in its library's section."
                : $"Moved “{name}” to {SectionName(request.Kind)}.";
            await RefreshAsync();
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            Notice = "Could not move it: " + Describe(e);
        }
    }

    [RelayCommand]
    private void DismissNotice() => Notice = null;

    private static string SectionName(string kind) => kind switch
    {
        "MOVIES" => "Movies",
        "SHOWS" => "TV Shows",
        _ => "Anime",
    };

    internal string? AbsoluteUrl(string? url) => url is null ? null : Api.Absolute(url).ToString();
}
