package app.nexus.playback.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Chooses the cheapest way to play a file on a client (docs/04-streaming-and-network.md §A2). Pure function: no I/O,
 * fully covered by table-driven tests.
 */
public final class DecisionEngine {

    private DecisionEngine() {
    }

    public enum Method { DIRECT_PLAY, DIRECT_STREAM, TRANSCODE }

    /**
     * What the client can decode, reported by the client itself. All lists hold lower-case codec/container names.
     *
     * @param selectsAudioTrack the player can switch between the audio tracks of a file itself (VLC, ExoPlayer), so a
     *                          non-first audio track does not need remuxing
     * @param highBitDepthH264  the player decodes 10-bit H.264 (Hi10P, common in anime), e.g. in software
     */
    public record DeviceProfile(List<String> containers, List<String> videoCodecs, List<String> audioCodecs,
                                List<String> protocols, Integer maxHeight, boolean selectsAudioTrack,
                                boolean highBitDepthH264) {

        public DeviceProfile(List<String> containers, List<String> videoCodecs, List<String> audioCodecs,
                             List<String> protocols, Integer maxHeight) {
            this(containers, videoCodecs, audioCodecs, protocols, maxHeight, false, false);
        }

        public DeviceProfile {
            containers = lower(containers);
            videoCodecs = lower(videoCodecs);
            audioCodecs = lower(audioCodecs);
            protocols = lower(protocols);
        }

        boolean supportsHls() {
            return protocols.contains("hls");
        }

        private static List<String> lower(List<String> values) {
            return values == null ? List.of() : values.stream().map(v -> v.toLowerCase(Locale.ROOT)).toList();
        }
    }

    public record AudioTrack(int index, String codec, Integer channels, boolean isDefault) {
    }

    public record MediaInfo(String container, String videoCodec, Integer height, Integer bitDepth, Long bitrate,
                            List<AudioTrack> audio) {
    }

    /**
     * @param audio       the audio track that will be heard (null if the file has none)
     * @param copyVideo   video is passed through untouched (direct play/stream)
     * @param copyAudio   audio is passed through untouched
     * @param targetHeight output height when transcoding (null = source height)
     * @param targetBitrate video bitrate cap when transcoding (bits/s)
     */
    public record Decision(Method method, List<String> reasons, String videoCodec, AudioTrack audio, boolean copyVideo,
                           boolean copyAudio, Integer targetHeight, Long targetBitrate) {
    }

    /** Video codecs that can be carried in fragmented-MP4 HLS without re-encoding. */
    private static final Set<String> HLS_COPYABLE_VIDEO = Set.of("h264", "hevc", "av1", "vp9");
    /** Transcodes are capped at 1080p: software 4K encoding is not realtime on typical home PCs. */
    static final int MAX_TRANSCODE_HEIGHT = 1080;

    public static Decision decide(MediaInfo media, DeviceProfile profile, Integer requestedAudioIndex, Long maxBitrate) {
        List<String> reasons = new ArrayList<>();
        AudioTrack audio = selectAudio(media.audio(), requestedAudioIndex);

        String video = media.videoCodec() == null ? "" : media.videoCodec().toLowerCase(Locale.ROOT);
        boolean videoSupported = profile.videoCodecs().contains(video);
        if (!videoSupported) {
            reasons.add("VIDEO_CODEC_NOT_SUPPORTED:" + video);
        } else if (video.equals("h264") && media.bitDepth() != null && media.bitDepth() > 8 && !profile.highBitDepthH264()) {
            videoSupported = false; // Hi10P H.264 has no hardware decoders in browsers/phones
            reasons.add("VIDEO_BIT_DEPTH_NOT_SUPPORTED:" + media.bitDepth());
        }
        if (videoSupported && profile.maxHeight() != null && media.height() != null && media.height() > profile.maxHeight()) {
            videoSupported = false;
            reasons.add("VIDEO_RESOLUTION_NOT_SUPPORTED:" + media.height());
        }
        boolean bitrateOk = maxBitrate == null || media.bitrate() == null || media.bitrate() <= maxBitrate;
        if (!bitrateOk) {
            reasons.add("BITRATE_EXCEEDS_LIMIT");
        }

        String audioCodec = audio == null ? null : audio.codec().toLowerCase(Locale.ROOT);
        boolean audioSupported = audio == null || profile.audioCodecs().contains(audioCodec);
        if (!audioSupported) {
            reasons.add("AUDIO_CODEC_NOT_SUPPORTED:" + audioCodec);
        }
        // Browsers and most players only play the first audio track of a file; another track needs remuxing.
        boolean firstAudio = audio == null || media.audio().isEmpty() || audio.index() == media.audio().getFirst().index()
                || profile.selectsAudioTrack();
        if (!firstAudio) {
            reasons.add("AUDIO_TRACK_SELECTION");
        }
        String container = media.container() == null ? "" : media.container().toLowerCase(Locale.ROOT);
        boolean containerOk = profile.containers().contains(container);
        if (!containerOk) {
            reasons.add("CONTAINER_NOT_SUPPORTED:" + container);
        }
        // AAC is the only audio codec every HLS client (hls.js, Safari, ExoPlayer, AVPlayer) decodes in fMP4.
        boolean copyAudio = audio != null && "aac".equals(audioCodec) && audioSupported;

        if (!videoSupported || !bitrateOk || !HLS_COPYABLE_VIDEO.contains(video) && !(containerOk && audioSupported && firstAudio)) {
            if (videoSupported && bitrateOk) {
                reasons.add("VIDEO_NOT_REMUXABLE:" + video);
            }
            int sourceHeight = media.height() == null ? MAX_TRANSCODE_HEIGHT : media.height();
            Integer height = Math.min(sourceHeight, heightFor(maxBitrate));
            if (profile.maxHeight() != null) {
                height = Math.min(height, profile.maxHeight());
            }
            return new Decision(Method.TRANSCODE, List.copyOf(reasons), video, audio, false, copyAudio, height,
                    maxBitrate != null ? maxBitrate : 10_000_000L);
        }
        if (containerOk && audioSupported && firstAudio) {
            return new Decision(Method.DIRECT_PLAY, List.of(), video, audio, true, true, null, null);
        }
        if (!profile.supportsHls()) {
            reasons.add("CLIENT_HAS_NO_HLS");
        }
        return new Decision(Method.DIRECT_STREAM, List.copyOf(reasons), video, audio, true, copyAudio, null, null);
    }

    static int heightFor(Long maxBitrate) {
        if (maxBitrate == null || maxBitrate >= 8_000_000) return MAX_TRANSCODE_HEIGHT;
        if (maxBitrate >= 4_000_000) return 720;
        return 480;
    }

    private static AudioTrack selectAudio(List<AudioTrack> tracks, Integer requested) {
        if (tracks.isEmpty()) {
            return null;
        }
        if (requested != null) {
            for (AudioTrack t : tracks) {
                if (t.index() == requested) {
                    return t;
                }
            }
        }
        return tracks.stream().filter(AudioTrack::isDefault).findFirst().orElse(tracks.getFirst());
    }
}
