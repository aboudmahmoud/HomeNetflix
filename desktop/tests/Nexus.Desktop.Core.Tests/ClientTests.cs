using System.Net;
using System.Text;
using Nexus.Desktop.Core;
using Nexus.Desktop.Core.Api;
using Nexus.Desktop.Core.Playback;
using Xunit;

namespace Nexus.Desktop.Core.Tests;

public class ClientTests
{
    private sealed class StubHandler(HttpStatusCode status, string json) : HttpMessageHandler
    {
        public List<HttpRequestMessage> Requests { get; } = [];
        public List<string> Bodies { get; } = [];

        protected override async Task<HttpResponseMessage> SendAsync(HttpRequestMessage request, CancellationToken ct)
        {
            Requests.Add(request);
            Bodies.Add(request.Content is null ? "" : await request.Content.ReadAsStringAsync(ct));
            return new HttpResponseMessage(status) { Content = new StringContent(json, Encoding.UTF8, "application/json") };
        }
    }

    [Fact]
    public async Task HomeRowsAreParsedAndUnknownFieldsIgnored()
    {
        var handler = new StubHandler(HttpStatusCode.OK,
            """[{"id":"movies","title":"Movies","items":[{"id":7,"type":"MOVIE","title":"Arrival","year":2016,"thumbnailUrl":"/api/v1/items/7/thumbnail","extra":true}]}]""");
        using var client = new NexusClient(new Uri("http://pc:8420/"), handler);

        var rows = await client.HomeAsync();

        Assert.Equal("http://pc:8420/api/v1/home", handler.Requests.Single().RequestUri!.ToString());
        Assert.Equal("Arrival", rows.Single().Items.Single().Title);
        Assert.Equal("http://pc:8420/api/v1/items/7/thumbnail",
            client.Absolute(rows.Single().Items.Single().ThumbnailUrl!).ToString());
    }

    [Fact]
    public async Task ProblemResponsesBecomeTypedExceptions()
    {
        var handler = new StubHandler(HttpStatusCode.Forbidden,
            """{"code":"ADMIN_LOCALHOST_ONLY","detail":"Administration is only allowed from the server PC."}""");
        using var client = new NexusClient(new Uri("http://pc:8420/"), handler);

        var e = await Assert.ThrowsAsync<NexusApiException>(() => client.LibrariesAsync());

        Assert.Equal(403, e.Status);
        Assert.Equal("ADMIN_LOCALHOST_ONLY", e.Code);
    }

    [Fact]
    public async Task PlaybackStartSendsTheDesktopProfile()
    {
        var handler = new StubHandler(HttpStatusCode.Created,
            """{"sessionId":"s1","method":"DIRECT_PLAY","reasons":[],"protocol":"HTTP","streamUrl":"/api/v1/stream/s1/t/file","streamOffsetMs":0,"startPositionMs":0,"itemId":5,"type":"MOVIE","title":"A","displayTitle":"A","audioTracks":[],"subtitles":[]}""");
        using var client = new NexusClient(new Uri("http://pc:8420/"), handler);

        var session = await client.StartPlaybackAsync(new StartRequest(5, null, DesktopProfile.Create()));

        Assert.Equal("DIRECT_PLAY", session.Method);
        var body = handler.Bodies.Single();
        Assert.Contains("\"selectsAudioTrack\":true", body);
        Assert.Contains("\"highBitDepthH264\":true", body);
        Assert.Contains("\"matroska\"", body);
        Assert.DoesNotContain("startPositionMs", body); // null = resume from saved progress
    }

    [Theory]
    [InlineData("localhost", "http://localhost:8420/")]
    [InlineData("192.168.1.20", "http://192.168.1.20:8420/")]
    [InlineData("pc:9000", "http://pc:9000/")]
    [InlineData("http://pc/", "http://pc:8420/")]
    [InlineData("http://pc:80/", "http://pc/")]
    public void ServerAddressesAreNormalized(string input, string expected) =>
        Assert.Equal(expected, AppSettings.NormalizeServerUrl(input)!.ToString());

    [Theory]
    [InlineData("")]
    [InlineData("ftp://pc")]
    public void InvalidServerAddressesAreRejected(string input) => Assert.Null(AppSettings.NormalizeServerUrl(input));

    [Fact]
    public void TimesAndCodesAreFormatted()
    {
        Assert.Equal("4:09", PlaybackFormat.Time(249_000));
        Assert.Equal("1:02:05", PlaybackFormat.Time(3_725_000));
        Assert.Equal("S01E03", PlaybackFormat.EpisodeCode(1, 3));
        Assert.Equal("English", PlaybackFormat.Language("eng"));
    }
}
