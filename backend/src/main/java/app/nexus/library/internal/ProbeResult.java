package app.nexus.library.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import tools.jackson.databind.JsonNode;

/** Technical description of a media file, parsed from {@code ffprobe -show_format -show_streams} JSON. */
public record ProbeResult(
        String container,
        Long durationMs,
        Long bitrate,
        Integer width,
        Integer height,
        String videoCodec,
        String videoProfile,
        Integer videoBitDepth,
        String hdrFormat,
        String resolutionClass,
        List<Track> tracks) {

    public record Track(int index, MediaStream.Type type, String codec, String profile, String language, String title,
                        Integer channels, String channelLayout, Integer sampleRate, Long bitrate,
                        boolean isDefault, boolean forced, boolean hearingImpaired) {
    }

    private static final Set<String> TEXT_SUBTITLES =
            Set.of("subrip", "srt", "ass", "ssa", "webvtt", "mov_text", "text", "microdvd", "subviewer");

    public static boolean isTextSubtitle(String codec) {
        return codec != null && TEXT_SUBTITLES.contains(codec.toLowerCase(Locale.ROOT));
    }

    public static ProbeResult parse(JsonNode root, String extension) {
        JsonNode format = root.path("format");
        List<Track> tracks = new ArrayList<>();
        JsonNode video = null;
        for (JsonNode stream : root.path("streams")) {
            String codecType = stream.path("codec_type").asString("");
            MediaStream.Type type = switch (codecType) {
                case "video" -> MediaStream.Type.VIDEO;
                case "audio" -> MediaStream.Type.AUDIO;
                case "subtitle" -> MediaStream.Type.SUBTITLE;
                default -> null;
            };
            if (type == null || stream.path("codec_name").asString("").isEmpty()) {
                continue;
            }
            JsonNode disposition = stream.path("disposition");
            if (type == MediaStream.Type.VIDEO && disposition.path("attached_pic").asInt(0) == 1) {
                continue; // cover art embedded in the container, not a video track
            }
            JsonNode tags = stream.path("tags");
            tracks.add(new Track(
                    stream.path("index").asInt(),
                    type,
                    stream.path("codec_name").asString(),
                    text(stream.path("profile")),
                    normalizeLanguage(text(tags.path("language"))),
                    text(tags.path("title")),
                    integer(stream.path("channels")),
                    text(stream.path("channel_layout")),
                    integer(stream.path("sample_rate")),
                    longValue(stream.path("bit_rate")),
                    disposition.path("default").asInt(0) == 1,
                    disposition.path("forced").asInt(0) == 1,
                    disposition.path("hearing_impaired").asInt(0) == 1));
            if (type == MediaStream.Type.VIDEO && video == null) {
                video = stream;
            }
        }

        Integer width = video == null ? null : integer(video.path("width"));
        Integer height = video == null ? null : integer(video.path("height"));
        Double seconds = decimal(format.path("duration"));
        return new ProbeResult(
                normalizeContainer(extension, text(format.path("format_name"))),
                seconds == null ? null : Math.round(seconds * 1000),
                longValue(format.path("bit_rate")),
                width,
                height,
                video == null ? null : text(video.path("codec_name")),
                video == null ? null : text(video.path("profile")),
                video == null ? null : bitDepth(video),
                video == null ? null : hdrFormat(video),
                resolutionClass(width, height),
                List.copyOf(tracks));
    }

    static String resolutionClass(Integer width, Integer height) {
        if (width == null || height == null) {
            return null;
        }
        if (width >= 3200 || height >= 1600) return "2160p";
        if (width >= 1800 || height >= 900) return "1080p";
        if (width >= 1200 || height >= 650) return "720p";
        return "SD";
    }

    private static String normalizeContainer(String extension, String formatName) {
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "mkv", "mk3d" -> "matroska";
            case "webm" -> "webm";
            case "mp4", "m4v" -> "mp4";
            case "mov" -> "mov";
            case "avi" -> "avi";
            case "ts", "m2ts", "mts" -> "mpegts";
            default -> formatName == null ? ext : formatName.split(",")[0];
        };
    }

    private static Integer bitDepth(JsonNode video) {
        Integer raw = integer(video.path("bits_per_raw_sample"));
        if (raw != null && raw > 0) {
            return raw;
        }
        String pixFmt = video.path("pix_fmt").asString("");
        if (pixFmt.contains("12")) return 12;
        if (pixFmt.contains("10")) return 10;
        return pixFmt.isEmpty() ? null : 8;
    }

    private static String hdrFormat(JsonNode video) {
        for (JsonNode sideData : video.path("side_data_list")) {
            String type = sideData.path("side_data_type").asString("");
            if (type.contains("DOVI")) return "DOLBY_VISION";
            if (type.contains("HDR Dynamic Metadata")) return "HDR10+";
        }
        return switch (video.path("color_transfer").asString("")) {
            case "smpte2084" -> "HDR10";
            case "arib-std-b67" -> "HLG";
            default -> null;
        };
    }

    /** ISO 639-2 bibliographic codes (common in MKV tags) mapped to the terminology codes Java's Locale uses. */
    private static final java.util.Map<String, String> BIBLIOGRAPHIC_TO_TERMINOLOGY = java.util.Map.ofEntries(
            java.util.Map.entry("fre", "fra"), java.util.Map.entry("ger", "deu"), java.util.Map.entry("chi", "zho"),
            java.util.Map.entry("dut", "nld"), java.util.Map.entry("cze", "ces"), java.util.Map.entry("gre", "ell"),
            java.util.Map.entry("per", "fas"), java.util.Map.entry("rum", "ron"), java.util.Map.entry("slo", "slk"),
            java.util.Map.entry("alb", "sqi"), java.util.Map.entry("arm", "hye"), java.util.Map.entry("baq", "eus"),
            java.util.Map.entry("bur", "mya"), java.util.Map.entry("geo", "kat"), java.util.Map.entry("ice", "isl"),
            java.util.Map.entry("mac", "mkd"), java.util.Map.entry("may", "msa"), java.util.Map.entry("wel", "cym"));

    /** ISO 639-2/T (3-letter) where possible, so one language always has one code; "und" becomes null. */
    static String normalizeLanguage(String language) {
        if (language == null || language.isBlank() || language.equalsIgnoreCase("und")) {
            return null;
        }
        String lang = language.strip().toLowerCase(Locale.ROOT);
        if (lang.length() == 2) {
            try {
                return Locale.of(lang).getISO3Language();
            } catch (java.util.MissingResourceException e) {
                return lang;
            }
        }
        return BIBLIOGRAPHIC_TO_TERMINOLOGY.getOrDefault(lang, lang);
    }

    private static String text(JsonNode node) {
        String value = node.isMissingNode() || node.isNull() ? null : node.asString(null);
        return value == null || value.isBlank() ? null : value;
    }

    private static Integer integer(JsonNode node) {
        String value = text(node);
        try {
            return value == null ? null : Integer.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long longValue(JsonNode node) {
        String value = text(node);
        try {
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Double decimal(JsonNode node) {
        String value = text(node);
        try {
            return value == null ? null : Double.valueOf(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
