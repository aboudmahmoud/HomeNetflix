using System.Globalization;
using CommunityToolkit.Mvvm.Input;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Playback;

namespace Nexus.Desktop.ViewModels;

/// <summary>A title tile in a row or grid.</summary>
public sealed partial class CardViewModel(ItemCard card, Shell shell)
{
    public ItemCard Card { get; } = card;
    public string Title => Card.Title;

    public string Subtitle => Card.Subtitle ?? Card.Type switch
    {
        "SHOW" => Join(Card.Year?.ToString(CultureInfo.InvariantCulture),
            Card.SeasonCount is > 1 ? $"{Card.SeasonCount} seasons" : Card.EpisodeCount is { } n ? $"{n} episodes" : null),
        "MOVIE" => Join(Card.Year?.ToString(CultureInfo.InvariantCulture),
            Card.DurationMs is { } d ? PlaybackFormat.Time(d) : null),
        _ => Card.Year?.ToString(CultureInfo.InvariantCulture) ?? "",
    };

    public string? ThumbnailUrl => Card.ThumbnailUrl is null ? null : shell.Api.Absolute(Card.ThumbnailUrl).ToString();
    public double Progress => Card.Progress ?? 0;
    public bool HasProgress => Card.Progress is not null;

    public string? Badge => Card.Resolution switch
    {
        "2160p" => "4K",
        "1080p" => "HD",
        _ => null,
    };

    /// <summary>Cards with progress (Continue Watching) and episodes start playing right away, like Netflix.</summary>
    [RelayCommand]
    private void Open()
    {
        if (Card.Progress is not null || Card.Type == "EPISODE")
        {
            shell.Play(Card.Id, startPositionMs: null);
        }
        else
        {
            shell.OpenTitle(Card.Id);
        }
    }

    private static string Join(params string?[] parts) => string.Join(" · ", parts.Where(p => !string.IsNullOrEmpty(p)));
}
