using System.Globalization;
using System.Text.Json;

namespace Nexus.Desktop.Core;

/// <summary>Per-user desktop settings, kept in %APPDATA%\Nexus\desktop.json.</summary>
public sealed class AppSettings
{
    public const string DefaultServer = "http://localhost:8420/";
    public const int DefaultPort = 8420;

    public string ServerUrl { get; set; } = DefaultServer;
    public int Volume { get; set; } = 100;

    private static string FilePath =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Nexus", "desktop.json");

    public static AppSettings Load()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                return JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(FilePath)) ?? new AppSettings();
            }
        }
        catch (Exception e) when (e is IOException or JsonException or UnauthorizedAccessException)
        {
            // unreadable settings: start from defaults
        }
        return new AppSettings();
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // settings are a convenience; never crash over them
        }
    }

    /// <summary>
    /// Accepts "pc-name", "192.168.1.5", "192.168.1.5:9000" or a full URL. Without a port, the Nexus default
    /// port is used. Returns null for input that is not an http(s) address.
    /// </summary>
    public static Uri? NormalizeServerUrl(string input)
    {
        var text = input.Trim();
        if (text.Length == 0)
        {
            return null;
        }
        var hadScheme = text.Contains("://", StringComparison.Ordinal);
        if (!hadScheme)
        {
            text = "http://" + text;
        }
        if (!Uri.TryCreate(text, UriKind.Absolute, out var uri) || (uri.Scheme != "http" && uri.Scheme != "https"))
        {
            return null;
        }
        var authority = text[(text.IndexOf("://", StringComparison.Ordinal) + 3)..].Split('/')[0];
        var explicitPort = authority.LastIndexOf(':') > authority.LastIndexOf(']');
        var builder = new UriBuilder(uri) { Path = "/", Query = "", Fragment = "" };
        if (!explicitPort)
        {
            builder.Port = DefaultPort;
        }
        return builder.Uri;
    }

    public static string Describe(Uri server) =>
        server.Port == DefaultPort ? server.Host : server.Host + ":" + server.Port.ToString(CultureInfo.InvariantCulture);
}
