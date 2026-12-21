namespace Nexus.Desktop.Core.Api;

// Mirrors of the server's JSON (shared/api/openapi.json). Property names map camelCase <-> PascalCase.

public sealed record SystemInfo(string ServerId, string ServerName, string Version);

public sealed record ItemCard(
    long Id, string Type, string Title, int? Year, string? Category, string? Resolution, long? DurationMs,
    int? SeasonCount, int? EpisodeCount, string? AddedAt, string? ThumbnailUrl, string? Subtitle, double? Progress);

public sealed record HomeRow(string Id, string Title, IReadOnlyList<ItemCard> Items);

public sealed record UserProgress(long PositionMs, long? DurationMs, bool Played);

public sealed record EpisodeRef(long Id, string Title, int? SeasonNumber, int? EpisodeNumber, long PositionMs);

public sealed record VideoDetail(string? Codec, int? Width, int? Height, int? BitDepth, string? Hdr, string? Resolution);

public sealed record StreamView(
    long Id, string Type, int Index, string? Codec, string? Language, string? Title, int? Channels,
    string? ChannelLayout, bool IsDefault, bool Forced, bool HearingImpaired, bool External, bool TextSubtitle);

public sealed record FileDetail(
    long Id, string FileName, string? Container, long SizeBytes, long? DurationMs, string? VersionLabel,
    VideoDetail? Video, IReadOnlyList<StreamView> Audio, IReadOnlyList<StreamView> Subtitles);

public sealed record SeasonSummary(long Id, int SeasonNumber, string Title, int EpisodeCount, string? ThumbnailUrl);

public sealed record ItemDetail(
    long Id, string Type, string Title, string? OriginalTitle, int? Year, string? Category, string? Overview,
    int? RuntimeMinutes, string? AddedAt, long? ShowId, string? ShowTitle, int? SeasonNumber, int? EpisodeNumber,
    string? ThumbnailUrl, IReadOnlyList<FileDetail>? Files, IReadOnlyList<SeasonSummary>? Seasons,
    UserProgress? Progress, EpisodeRef? NextUp);

public sealed record EpisodeSummary(
    long Id, int? SeasonNumber, int? EpisodeNumber, int? EpisodeNumberEnd, int? AbsoluteNumber, string Title,
    string? AirDate, long? DurationMs, string? Resolution, string? ThumbnailUrl, long PositionMs, bool Played);

// ---------------------------------------------------------------- libraries (server PC only)

public sealed record FolderResponse(long Id, string Path, bool Available, string? LastAvailableAt);

public sealed record LibraryResponse(
    long Id, string Name, string ContentType, string? DefaultCategory, string? CreatedAt, string? LastScanAt,
    IReadOnlyList<FolderResponse> Folders);

public sealed record ScanIssueResponse(long Id, string? RelativePath, string Severity, string Message);

public sealed record ScanJobResponse(
    long Id, long? LibraryId, string Status, string? Phase, string? Trigger, int FilesTotal, int FilesDone,
    int FilesAdded, int FilesUpdated, int FilesRemoved, int ErrorCount, string? StartedAt, string? FinishedAt);

public sealed record DriveResponse(string Path, long? FreeBytes, long? TotalBytes);

public sealed record DirectoryEntry(string Name, string Path);

public sealed record BrowseResponse(string Path, string? Parent, IReadOnlyList<DirectoryEntry> Directories, bool Truncated);

public sealed record CreateLibraryRequest(string Name, string ContentType, IReadOnlyList<string> Folders, bool ScanNow);

// ---------------------------------------------------------------- playback

public sealed record DeviceProfile(
    IReadOnlyList<string> Containers, IReadOnlyList<string> VideoCodecs, IReadOnlyList<string> AudioCodecs,
    IReadOnlyList<string> Protocols, int? MaxHeight, bool SelectsAudioTrack, bool HighBitDepthH264);

public sealed record StartRequest(long MediaItemId, long? StartPositionMs, DeviceProfile DeviceProfile,
    long? MediaFileId = null);

public sealed record AudioOption(int Index, string? Codec, string? Language, string? Title, int? Channels, bool Selected);

/// <param name="Added">Added from a player (can be removed again); its id is negative.</param>
public sealed record SubtitleOption(
    long Id, string? Language, string? Title, string? Codec, bool Forced, bool HearingImpaired, bool External,
    bool Supported, string? Url, bool Added = false);

/// <summary>A subtitle file in the library that can be added to the playing video.</summary>
public sealed record SubtitleCandidate(string Path, string Name, string Folder, long SizeBytes, string? Language, bool Nearby);

public sealed record NextEpisode(long Id, string Title, int? SeasonNumber, int? EpisodeNumber, long ResumePositionMs);

public sealed record VideoInfo(string? Codec, int? Width, int? Height, bool Transcoded, int? OutputHeight);

public sealed record SessionView(
    string SessionId, string Method, IReadOnlyList<string> Reasons, string Protocol, string StreamUrl,
    long StreamOffsetMs, long StartPositionMs, long? DurationMs, long ItemId, string Type, string Title,
    string DisplayTitle, long? ShowId, VideoInfo? Video, IReadOnlyList<AudioOption> AudioTracks,
    IReadOnlyList<SubtitleOption> Subtitles, NextEpisode? NextEpisode);

// ---------------------------------------------------------------- folders (anime and shows as laid out on disk)

public sealed record FolderCrumb(long RootId, string Path, string Name);

public sealed record FolderEntry(long RootId, string Path, string Name, int FileCount, int WatchedCount,
    string? ThumbnailUrl, bool Moved = false);

public sealed record FileEntry(long FileId, long ItemId, string Type, string Name, string? Subtitle, long? DurationMs,
    string? Resolution, string? ThumbnailUrl, long PositionMs, bool Played, bool Moved = false);

/// <summary>Moves a folder (Root + Path) or one file to MOVIES, SHOWS or ANIME; Kind null undoes a move.</summary>
public sealed record MoveRequest(long? Root, string? Path, long? FileId, string? Kind);

public sealed record MoveResult(int Files);

public sealed record FolderListing(long? RootId, string Path, string? Name, IReadOnlyList<FolderCrumb> Breadcrumbs,
    IReadOnlyList<FolderEntry> Folders, IReadOnlyList<FileEntry> Files);
