using System.Globalization;

namespace Nexus.Desktop.Core.Playback;

public static class PlaybackFormat
{
    /// <summary>"1:02:05" / "4:09".</summary>
    public static string Time(long ms)
    {
        var t = TimeSpan.FromMilliseconds(Math.Max(0, ms));
        return t.TotalHours >= 1
            ? string.Create(CultureInfo.InvariantCulture, $"{(int)t.TotalHours}:{t.Minutes:00}:{t.Seconds:00}")
            : string.Create(CultureInfo.InvariantCulture, $"{t.Minutes}:{t.Seconds:00}");
    }

    /// <summary>"S01E03" style code, or null when the numbers are unknown.</summary>
    public static string? EpisodeCode(int? season, int? episode) =>
        season is null || episode is null
            ? null
            : string.Create(CultureInfo.InvariantCulture, $"S{season:00}E{episode:00}");

    public static string Bytes(long? bytes)
    {
        if (bytes is null) return "";
        string[] units = ["B", "KB", "MB", "GB", "TB"];
        double value = bytes.Value;
        var unit = 0;
        while (value >= 1024 && unit < units.Length - 1)
        {
            value /= 1024;
            unit++;
        }
        return string.Create(CultureInfo.InvariantCulture, $"{value:0.#} {units[unit]}");
    }

    /// <summary>English language name for an ISO 639 code ("eng" → "English"); the code itself if unknown.</summary>
    public static string Language(string? iso639)
    {
        if (string.IsNullOrWhiteSpace(iso639) || iso639 == "und") return "Unknown";
        foreach (var culture in CultureInfo.GetCultures(CultureTypes.NeutralCultures))
        {
            if (string.Equals(culture.ThreeLetterISOLanguageName, iso639, StringComparison.OrdinalIgnoreCase)
                || string.Equals(culture.TwoLetterISOLanguageName, iso639, StringComparison.OrdinalIgnoreCase))
            {
                return culture.EnglishName;
            }
        }
        return iso639;
    }
}
