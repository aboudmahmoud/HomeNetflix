package app.nexus.playback.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import app.nexus.playback.internal.DecisionEngine.AudioTrack;
import app.nexus.playback.internal.DecisionEngine.Decision;
import app.nexus.playback.internal.DecisionEngine.DeviceProfile;
import app.nexus.playback.internal.DecisionEngine.MediaInfo;
import app.nexus.playback.internal.DecisionEngine.Method;

class DecisionEngineTests {

    /** Chrome on Windows without HEVC support. */
    private static final DeviceProfile CHROME = new DeviceProfile(List.of("mp4", "webm", "mov"),
            List.of("h264", "vp9", "av1"), List.of("aac", "mp3", "opus", "flac"), List.of("http", "hls"), null);
    /** A browser that also decodes HEVC (e.g. Edge/Safari with hardware support). */
    private static final DeviceProfile HEVC_BROWSER = new DeviceProfile(List.of("mp4", "webm", "mov"),
            List.of("h264", "hevc", "vp9", "av1"), List.of("aac", "mp3", "opus"), List.of("http", "hls"), null);
    /** Android with ExoPlayer: plays nearly everything. */
    private static final DeviceProfile ANDROID = new DeviceProfile(List.of("mp4", "matroska", "webm", "mov"),
            List.of("h264", "hevc", "vp9", "av1"), List.of("aac", "ac3", "eac3", "opus", "mp3", "dts"), List.of("http", "hls"), null);

    private static MediaInfo media(String container, String video, int height, String... audio) {
        List<AudioTrack> tracks = new java.util.ArrayList<>();
        for (int i = 0; i < audio.length; i++) {
            tracks.add(new AudioTrack(i + 1, audio[i], 2, i == 0));
        }
        return new MediaInfo(container, video, height, 8, 5_000_000L, tracks);
    }

    @Test
    void mp4H264AacPlaysDirectly() {
        Decision d = DecisionEngine.decide(media("mp4", "h264", 1080, "aac"), CHROME, null, null);
        assertThat(d.method()).isEqualTo(Method.DIRECT_PLAY);
        assertThat(d.reasons()).isEmpty();
    }

    @Test
    void mkvH264IsRemuxedNotTranscoded() {
        Decision d = DecisionEngine.decide(media("matroska", "h264", 1080, "aac"), CHROME, null, null);
        assertThat(d.method()).isEqualTo(Method.DIRECT_STREAM);
        assertThat(d.copyVideo()).isTrue();
        assertThat(d.copyAudio()).isTrue();
        assertThat(d.reasons()).contains("CONTAINER_NOT_SUPPORTED:matroska");
    }

    @Test
    void unsupportedAudioIsConvertedAloneWhileVideoIsCopied() {
        Decision d = DecisionEngine.decide(media("mp4", "h264", 1080, "ac3"), CHROME, null, null);
        assertThat(d.method()).isEqualTo(Method.DIRECT_STREAM);
        assertThat(d.copyVideo()).isTrue();
        assertThat(d.copyAudio()).isFalse();
        assertThat(d.reasons()).contains("AUDIO_CODEC_NOT_SUPPORTED:ac3");
    }

    @Test
    void hevcIsTranscodedForBrowsersWithoutHevcButCopiedWhereSupported() {
        MediaInfo hevc = media("matroska", "hevc", 2160, "eac3", "aac");
        Decision chrome = DecisionEngine.decide(hevc, CHROME, null, null);
        assertThat(chrome.method()).isEqualTo(Method.TRANSCODE);
        assertThat(chrome.targetHeight()).isEqualTo(1080);
        assertThat(chrome.reasons()).contains("VIDEO_CODEC_NOT_SUPPORTED:hevc");

        Decision edge = DecisionEngine.decide(hevc, HEVC_BROWSER, null, null);
        assertThat(edge.method()).isEqualTo(Method.DIRECT_STREAM);
        assertThat(edge.copyVideo()).isTrue();
        assertThat(edge.videoCodec()).isEqualTo("hevc");
    }

    @Test
    void androidPlaysMkvWithSurroundDirectly() {
        Decision d = DecisionEngine.decide(media("matroska", "hevc", 2160, "eac3", "aac"), ANDROID, null, null);
        assertThat(d.method()).isEqualTo(Method.DIRECT_PLAY);
    }

    @Test
    void choosingASecondAudioTrackRequiresRemux() {
        MediaInfo m = media("mp4", "h264", 1080, "aac", "aac");
        assertThat(DecisionEngine.decide(m, CHROME, 1, null).method()).isEqualTo(Method.DIRECT_PLAY);
        Decision second = DecisionEngine.decide(m, CHROME, 2, null);
        assertThat(second.method()).isEqualTo(Method.DIRECT_STREAM);
        assertThat(second.audio().index()).isEqualTo(2);
        assertThat(second.reasons()).contains("AUDIO_TRACK_SELECTION");
    }

    @Test
    void legacyMpeg4InAviIsTranscoded() {
        Decision d = DecisionEngine.decide(media("avi", "mpeg4", 480, "mp3"), ANDROID, null, null);
        assertThat(d.method()).isEqualTo(Method.TRANSCODE);
        assertThat(d.copyAudio()).isFalse(); // only AAC is copied into HLS
    }

    @Test
    void hi10pH264IsTranscoded() {
        MediaInfo tenBit = new MediaInfo("matroska", "h264", 1080, 10, 5_000_000L, List.of(new AudioTrack(1, "aac", 2, true)));
        Decision d = DecisionEngine.decide(tenBit, CHROME, null, null);
        assertThat(d.method()).isEqualTo(Method.TRANSCODE);
        assertThat(d.reasons()).contains("VIDEO_BIT_DEPTH_NOT_SUPPORTED:10");
    }

    @Test
    void qualityCapBelowSourceBitrateTranscodesToMatchingHeight() {
        Decision d = DecisionEngine.decide(media("mp4", "h264", 1080, "aac"), CHROME, null, 1_500_000L);
        assertThat(d.method()).isEqualTo(Method.TRANSCODE);
        assertThat(d.targetHeight()).isEqualTo(480);
        assertThat(d.targetBitrate()).isEqualTo(1_500_000L);
        assertThat(d.reasons()).contains("BITRATE_EXCEEDS_LIMIT");
    }

    @Test
    void nativeDesktopPlayerDirectPlaysEverythingItDecodes() {
        DeviceProfile vlc = new DeviceProfile(List.of("matroska", "mp4", "avi"), List.of("h264", "hevc", "mpeg4"),
                List.of("aac", "dts", "ac3", "mp3"), List.of("http"), null, true, true);
        MediaInfo anime = new MediaInfo("matroska", "h264", 1080, 10, 5_000_000L,
                List.of(new AudioTrack(1, "aac", 2, false), new AudioTrack(2, "dts", 6, true)));
        Decision d = DecisionEngine.decide(anime, vlc, null, null);
        assertThat(d.method()).isEqualTo(Method.DIRECT_PLAY); // 10-bit H.264, default audio is not the first track
        assertThat(DecisionEngine.decide(media("avi", "mpeg4", 480, "mp3"), vlc, null, null).method())
                .isEqualTo(Method.DIRECT_PLAY);
    }

    @Test
    void fileWithoutAudioStillPlays() {
        Decision d = DecisionEngine.decide(media("mp4", "h264", 720), CHROME, null, null);
        assertThat(d.method()).isEqualTo(Method.DIRECT_PLAY);
        assertThat(d.audio()).isNull();
    }
}
