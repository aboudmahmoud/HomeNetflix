using System.Collections.ObjectModel;
using System.Globalization;
using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Playback;

namespace Nexus.Desktop.ViewModels;

public sealed partial class EpisodeViewModel(EpisodeSummary episode, Shell shell)
{
    public EpisodeSummary Episode { get; } = episode;
    public string Number => Episode.EpisodeNumber?.ToString(CultureInfo.InvariantCulture) ?? "";
    public string Title => Episode.Title;
    public string Meta => string.Join(" · ", new[]
    {
        Episode.DurationMs is { } d ? PlaybackFormat.Time(d) : null,
        Episode.Resolution,
        Episode.Played ? "Watched" : null,
    }.Where(s => s is not null));
    public string? ThumbnailUrl => Episode.ThumbnailUrl is null ? null : shell.Api.Absolute(Episode.ThumbnailUrl).ToString();
    public bool HasProgress => !Episode.Played && Episode.PositionMs > 0;
    public double Progress => Episode.DurationMs is > 0 ? (double)Episode.PositionMs / Episode.DurationMs.Value : 0;

    [RelayCommand]
    private void Play() => shell.Play(Episode.Id, null);
}

/// <summary>Movie, show or episode details with play/resume, seasons and episodes.</summary>
public sealed partial class TitleViewModel(Shell shell, long id) : PageViewModel(shell)
{
    [ObservableProperty] private ItemDetail? _detail;
    [ObservableProperty] private string? _backdropUrl;
    [ObservableProperty] private string _meta = "";
    [ObservableProperty] private string? _techInfo;
    [ObservableProperty] private string _playLabel = "Play";
    [ObservableProperty] private bool _canStartOver;
    [ObservableProperty] private bool _isPlayed;
    [ObservableProperty] private bool _isShow;
    [ObservableProperty] private SeasonSummary? _selectedSeason;

    public ObservableCollection<SeasonSummary> Seasons { get; } = [];
    public ObservableCollection<EpisodeViewModel> Episodes { get; } = [];

    protected override async Task LoadAsync()
    {
        var d = await Api.ItemAsync(id);
        Detail = d;
        IsShow = d.Type == "SHOW";
        BackdropUrl = d.ThumbnailUrl is null ? null : Api.Absolute(d.ThumbnailUrl).ToString();

        var file = d.Files?.FirstOrDefault();
        Meta = string.Join("  ·  ", new[]
        {
            d.Year?.ToString(CultureInfo.InvariantCulture),
            d.Type == "EPISODE" ? Join(d.ShowTitle, PlaybackFormat.EpisodeCode(d.SeasonNumber, d.EpisodeNumber)) : null,
            d.RuntimeMinutes is { } m ? $"{m} min" : file?.DurationMs is { } ms ? PlaybackFormat.Time(ms) : null,
            IsShow && d.Seasons is { Count: > 0 } s ? (s.Count == 1 ? "1 season" : $"{s.Count} seasons") : null,
            file?.Video?.Resolution,
        }.Where(x => !string.IsNullOrEmpty(x)));
        TechInfo = file is null
            ? null
            : string.Join("  ·  ", new[]
            {
                file.FileName,
                file.Video?.Codec?.ToUpperInvariant(),
                file.Audio.Count > 0 ? string.Join(", ", file.Audio.Select(a => PlaybackFormat.Language(a.Language))) : null,
                file.Subtitles.Count > 0 ? $"{file.Subtitles.Count} subtitle tracks" : null,
                PlaybackFormat.Bytes(file.SizeBytes),
            }.Where(x => !string.IsNullOrEmpty(x)));

        var progress = d.Progress;
        IsPlayed = progress?.Played == true;
        if (IsShow && d.NextUp is { } next)
        {
            var code = PlaybackFormat.EpisodeCode(next.SeasonNumber, next.EpisodeNumber);
            PlayLabel = (next.PositionMs > 0 ? "Resume " : "Play ") + (code ?? next.Title);
            CanStartOver = false;
        }
        else if (progress is { Played: false, PositionMs: > 0 })
        {
            PlayLabel = "Resume " + PlaybackFormat.Time(progress.PositionMs);
            CanStartOver = true;
        }
        else
        {
            PlayLabel = "Play";
            CanStartOver = false;
        }

        Seasons.Clear();
        foreach (var season in d.Seasons ?? []) Seasons.Add(season);
        if (IsShow)
        {
            var wanted = d.NextUp?.SeasonNumber;
            SelectedSeason = Seasons.FirstOrDefault(s => s.SeasonNumber == wanted) ?? Seasons.FirstOrDefault();
            if (SelectedSeason is null) await LoadEpisodesAsync(null);
        }
    }

    partial void OnSelectedSeasonChanged(SeasonSummary? value) => _ = LoadEpisodesAsync(value?.SeasonNumber);

    private async Task LoadEpisodesAsync(int? season)
    {
        try
        {
            var episodes = await Api.EpisodesAsync(id, season);
            Episodes.Clear();
            foreach (var e in episodes) Episodes.Add(new EpisodeViewModel(e, Shell));
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            Error = Describe(e);
        }
    }

    /// <summary>Resume (or the show's next-up episode). The server picks the resume point.</summary>
    [RelayCommand]
    private void Play() => Shell.Play(id, null);

    [RelayCommand]
    private void StartOver() => Shell.Play(id, 0);

    [RelayCommand]
    private async Task TogglePlayedAsync()
    {
        try
        {
            await Api.MarkPlayedAsync(id, !IsPlayed);
            await RefreshAsync();
        }
        catch (Exception e) when (e is NexusApiException or HttpRequestException or TaskCanceledException)
        {
            Error = Describe(e);
        }
    }

    [RelayCommand]
    private void OpenShow()
    {
        if (Detail?.ShowId is { } show) Shell.OpenTitle(show);
    }

    private static string? Join(string? a, string? b) =>
        a is null ? b : b is null ? a : a + " " + b;
}
