using System.Net.Http.Json;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Nexus.Desktop.Core.Api;

/// <summary>
/// Typed client for the Nexus server API (contract: shared/api/openapi.json). There are no accounts: every call is
/// anonymous. Library management (<c>/api/v1/admin/**</c>) only works when this app runs on the server PC.
/// </summary>
public sealed class NexusClient : IDisposable
{
    public static readonly JsonSerializerOptions Json = new(JsonSerializerDefaults.Web)
    {
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
    };

    private readonly HttpClient _http;

    public NexusClient(Uri baseAddress, HttpMessageHandler? handler = null)
    {
        BaseAddress = baseAddress;
        _http = handler is null ? new HttpClient() : new HttpClient(handler);
        _http.BaseAddress = baseAddress;
        _http.Timeout = TimeSpan.FromSeconds(30);
        _http.DefaultRequestHeaders.Accept.ParseAdd("application/json");
        // The server dashboard labels streams by app ("Windows app · 192.168.1.20").
        _http.DefaultRequestHeaders.UserAgent.ParseAdd("NexusDesktop/" + (typeof(NexusClient).Assembly.GetName().Version?.ToString(3) ?? "0"));
    }

    public Uri BaseAddress { get; }

    /// <summary>Turns a server-relative URL (thumbnails, streams, subtitles) into an absolute one.</summary>
    public Uri Absolute(string relativeOrAbsolute) => new(BaseAddress, relativeOrAbsolute);

    // ------------------------------------------------------------ system

    public Task<SystemInfo> InfoAsync(CancellationToken ct = default) => GetAsync<SystemInfo>("api/v1/system/info", ct);

    // ------------------------------------------------------------ catalog

    public Task<List<HomeRow>> HomeAsync(CancellationToken ct = default) => GetAsync<List<HomeRow>>("api/v1/home", ct);

    public Task<ItemDetail> ItemAsync(long id, CancellationToken ct = default) =>
        GetAsync<ItemDetail>($"api/v1/items/{id}", ct);

    public Task<List<EpisodeSummary>> EpisodesAsync(long showId, int? season, CancellationToken ct = default) =>
        GetAsync<List<EpisodeSummary>>($"api/v1/items/{showId}/episodes" + Query(("season", season?.ToString())), ct);

    public Task<List<ItemCard>> SearchAsync(string q, CancellationToken ct = default) =>
        GetAsync<List<ItemCard>>("api/v1/search" + Query(("q", q), ("limit", "40")), ct);

    /// <summary>One folder of movies ("MOVIES"), shows ("SHOWS") or anime ("ANIME") as on disk; the top level when root is null.</summary>
    public Task<FolderListing> FolderAsync(string kind, long? root, string? path, CancellationToken ct = default) =>
        GetAsync<FolderListing>("api/v1/folders" + Query(("kind", kind),
            ("root", root?.ToString(System.Globalization.CultureInfo.InvariantCulture)), ("path", path)), ct);

    public Task<MoveResult> MoveToSectionAsync(MoveRequest request, CancellationToken ct = default) =>
        SendAsync<MoveResult>(HttpMethod.Put, "api/v1/folders/category", request, ct);

    public Task MarkPlayedAsync(long itemId, bool played, CancellationToken ct = default) =>
        SendAsync(played ? HttpMethod.Post : HttpMethod.Delete, $"api/v1/me/played/{itemId}", null, ct);

    // ------------------------------------------------------------ libraries (server PC only)

    public Task<List<LibraryResponse>> LibrariesAsync(CancellationToken ct = default) =>
        GetAsync<List<LibraryResponse>>("api/v1/admin/libraries", ct);

    public Task<LibraryResponse> CreateLibraryAsync(CreateLibraryRequest request, CancellationToken ct = default) =>
        SendAsync<LibraryResponse>(HttpMethod.Post, "api/v1/admin/libraries", request, ct);

    public Task DeleteLibraryAsync(long id, CancellationToken ct = default) =>
        SendAsync(HttpMethod.Delete, $"api/v1/admin/libraries/{id}", null, ct);

    public Task<LibraryResponse> AddFolderAsync(long libraryId, string path, CancellationToken ct = default) =>
        SendAsync<LibraryResponse>(HttpMethod.Post, $"api/v1/admin/libraries/{libraryId}/folders", new FolderBody(path), ct);

    public Task RemoveFolderAsync(long libraryId, long folderId, CancellationToken ct = default) =>
        SendAsync(HttpMethod.Delete, $"api/v1/admin/libraries/{libraryId}/folders/{folderId}", null, ct);

    public Task<ScanJobResponse> ScanAsync(long libraryId, CancellationToken ct = default) =>
        SendAsync<ScanJobResponse>(HttpMethod.Post, $"api/v1/admin/libraries/{libraryId}/scan", null, ct);

    public Task<List<ScanJobResponse>> ScanJobsAsync(CancellationToken ct = default) =>
        GetAsync<List<ScanJobResponse>>("api/v1/admin/scan-jobs?limit=20", ct);

    public Task<List<ScanIssueResponse>> ScanIssuesAsync(long jobId, CancellationToken ct = default) =>
        GetAsync<List<ScanIssueResponse>>($"api/v1/admin/scan-jobs/{jobId}/issues?limit=200", ct);

    public Task<List<DriveResponse>> DrivesAsync(CancellationToken ct = default) =>
        GetAsync<List<DriveResponse>>("api/v1/admin/filesystem/roots", ct);

    public Task<BrowseResponse> BrowseFolderAsync(string path, CancellationToken ct = default) =>
        GetAsync<BrowseResponse>("api/v1/admin/filesystem/browse" + Query(("path", path)), ct);

    // ------------------------------------------------------------ server dashboard (server PC only)

    public Task<DashboardResponse> DashboardAsync(CancellationToken ct = default) =>
        GetAsync<DashboardResponse>("api/v1/admin/dashboard", ct);

    /// <summary>
    /// Asks the server to stop gracefully. With <paramref name="restart"/> the service host starts it again; without it
    /// the service host stops too. A server not run by the service host just stops.
    /// </summary>
    public Task ShutdownServerAsync(bool restart, CancellationToken ct = default) =>
        SendAsync(HttpMethod.Post, "api/v1/admin/system/shutdown?restart=" + (restart ? "true" : "false"), null, ct);

    public async Task<bool> IsHealthyAsync(CancellationToken ct = default)
    {
        try
        {
            using var response = await _http.GetAsync("api/v1/system/health", ct).ConfigureAwait(false);
            return response.IsSuccessStatusCode;
        }
        catch (Exception e) when (e is HttpRequestException or TaskCanceledException)
        {
            return false;
        }
    }

    // ------------------------------------------------------------ playback

    public Task<SessionView> StartPlaybackAsync(StartRequest request, CancellationToken ct = default) =>
        SendAsync<SessionView>(HttpMethod.Post, "api/v1/playback/sessions", request, ct);

    public Task HeartbeatAsync(string sessionId, long positionMs, bool paused, CancellationToken ct = default) =>
        SendAsync(HttpMethod.Post, $"api/v1/playback/sessions/{sessionId}/heartbeat", new HeartbeatBody(positionMs, paused), ct);

    public Task StopPlaybackAsync(string sessionId, long positionMs, CancellationToken ct = default) =>
        SendAsync(HttpMethod.Post, $"api/v1/playback/sessions/{sessionId}/stop", new StopBody(positionMs), ct);

    // ------------------------------------------------------------ plumbing

    private async Task<T> GetAsync<T>(string path, CancellationToken ct)
    {
        using var response = await _http.GetAsync(path, ct).ConfigureAwait(false);
        await EnsureSuccessAsync(response, ct).ConfigureAwait(false);
        return (await response.Content.ReadFromJsonAsync<T>(Json, ct).ConfigureAwait(false))!;
    }

    // ------------------------------------------------------------ subtitles added from the player

    public Task<List<SubtitleOption>> SubtitlesAsync(string sessionId, CancellationToken ct = default) =>
        GetAsync<List<SubtitleOption>>($"api/v1/playback/sessions/{sessionId}/subtitles", ct);

    /// <summary>Subtitle files near the video, or anywhere in its library folder when <paramref name="query"/> is given.</summary>
    public Task<List<SubtitleCandidate>> SubtitleCandidatesAsync(string sessionId, string? query, CancellationToken ct = default) =>
        GetAsync<List<SubtitleCandidate>>($"api/v1/playback/sessions/{sessionId}/subtitles/candidates" + Query(("q", query)), ct);

    public Task<List<SubtitleOption>> AttachSubtitleAsync(string sessionId, string path, string? language,
        CancellationToken ct = default) =>
        SendAsync<List<SubtitleOption>>(HttpMethod.Post, $"api/v1/playback/sessions/{sessionId}/subtitles",
            new AttachBody(path, string.IsNullOrEmpty(language) ? null : language), ct);

    /// <summary>Uploads a subtitle file from this PC (.srt, .ass, .ssa, .vtt; up to 5 MB).</summary>
    public async Task<List<SubtitleOption>> UploadSubtitleAsync(string sessionId, string filePath, string? language,
        CancellationToken ct = default)
    {
        using var form = new MultipartFormDataContent();
        var file = new ByteArrayContent(await File.ReadAllBytesAsync(filePath, ct).ConfigureAwait(false));
        file.Headers.ContentType = new System.Net.Http.Headers.MediaTypeHeaderValue("application/octet-stream");
        form.Add(file, "file", Path.GetFileName(filePath));
        using var request = new HttpRequestMessage(HttpMethod.Post,
            $"api/v1/playback/sessions/{sessionId}/subtitles/upload" + Query(("language", language))) { Content = form };
        using var response = await _http.SendAsync(request, ct).ConfigureAwait(false);
        await EnsureSuccessAsync(response, ct).ConfigureAwait(false);
        return (await response.Content.ReadFromJsonAsync<List<SubtitleOption>>(Json, ct).ConfigureAwait(false))!;
    }

    public Task<List<SubtitleOption>> RemoveSubtitleAsync(string sessionId, long streamId, CancellationToken ct = default) =>
        SendAsync<List<SubtitleOption>>(HttpMethod.Delete, $"api/v1/playback/sessions/{sessionId}/subtitles/{streamId}", null, ct);

    private async Task<T> SendAsync<T>(HttpMethod method, string path, object? body, CancellationToken ct)
    {
        using var response = await SendRawAsync(method, path, body, ct).ConfigureAwait(false);
        return (await response.Content.ReadFromJsonAsync<T>(Json, ct).ConfigureAwait(false))!;
    }

    private async Task SendAsync(HttpMethod method, string path, object? body, CancellationToken ct)
    {
        using var response = await SendRawAsync(method, path, body, ct).ConfigureAwait(false);
    }

    private async Task<HttpResponseMessage> SendRawAsync(HttpMethod method, string path, object? body, CancellationToken ct)
    {
        using var request = new HttpRequestMessage(method, path);
        if (body is not null)
        {
            request.Content = JsonContent.Create(body, body.GetType(), options: Json);
        }
        var response = await _http.SendAsync(request, ct).ConfigureAwait(false);
        try
        {
            await EnsureSuccessAsync(response, ct).ConfigureAwait(false);
            return response;
        }
        catch
        {
            response.Dispose();
            throw;
        }
    }

    private static async Task EnsureSuccessAsync(HttpResponseMessage response, CancellationToken ct)
    {
        if (response.IsSuccessStatusCode)
        {
            return;
        }
        var status = (int)response.StatusCode;
        var code = $"HTTP_{status}";
        var message = response.ReasonPhrase ?? "Request failed";
        try
        {
            var problem = await response.Content.ReadFromJsonAsync<Problem>(Json, ct).ConfigureAwait(false);
            code = problem?.Code ?? code;
            message = problem?.Detail ?? message;
        }
        catch (Exception e) when (e is JsonException or NotSupportedException or InvalidOperationException)
        {
            // not a problem+json body
        }
        throw new NexusApiException(status, code, message);
    }

    private static string Query(params (string Key, string? Value)[] pairs)
    {
        var parts = pairs.Where(p => !string.IsNullOrEmpty(p.Value))
            .Select(p => $"{Uri.EscapeDataString(p.Key)}={Uri.EscapeDataString(p.Value!)}")
            .ToList();
        return parts.Count == 0 ? "" : "?" + string.Join('&', parts);
    }

    public void Dispose() => _http.Dispose();

    private sealed record Problem(string? Code, string? Detail);

    private sealed record FolderBody(string Path);

    private sealed record HeartbeatBody(long PositionMs, bool Paused);

    private sealed record StopBody(long PositionMs);

    private sealed record AttachBody(string Path, string? Language);
}
