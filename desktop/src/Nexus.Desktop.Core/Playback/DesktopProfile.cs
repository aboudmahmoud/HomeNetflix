using Nexus.Desktop.Core.Api;

namespace Nexus.Desktop.Core.Playback;

/// <summary>
/// What the desktop player (libVLC) decodes. libVLC plays practically every container and codec in software and
/// switches audio and subtitle tracks inside the file itself, so the server sends the original file (direct play)
/// and never needs to convert it for this app.
/// </summary>
public static class DesktopProfile
{
    // Container names as the server reports them (ProbeResult.normalizeContainer / ffprobe format_name).
    private static readonly string[] Containers =
        ["matroska", "webm", "mp4", "mov", "avi", "mpegts", "asf", "mpeg", "flv", "ogg", "3gp"];

    private static readonly string[] VideoCodecs =
    [
        "h264", "hevc", "av1", "vp9", "vp8", "mpeg4", "mpeg2video", "mpeg1video", "vc1", "wmv3", "wmv2", "wmv1",
        "msmpeg4v3", "msmpeg4v2", "h263", "theora", "prores", "mjpeg",
    ];

    private static readonly string[] AudioCodecs =
    [
        "aac", "mp3", "mp2", "ac3", "eac3", "dts", "truehd", "mlp", "flac", "opus", "vorbis", "alac", "wmav2", "wmapro",
        "pcm_s16le", "pcm_s24le", "pcm_s32le", "pcm_f32le", "pcm_s16be", "pcm_u8",
    ];

    public static DeviceProfile Create() =>
        new(Containers, VideoCodecs, AudioCodecs, ["http"], MaxHeight: null, SelectsAudioTrack: true,
            HighBitDepthH264: true);
}
