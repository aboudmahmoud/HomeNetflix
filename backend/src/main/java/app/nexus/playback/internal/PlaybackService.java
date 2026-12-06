package app.nexus.playback.internal;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import tools.jackson.databind.json.JsonMapper;

import app.nexus.catalog.Titles;
import app.nexus.catalog.Titles.NextEpisode;
import app.nexus.catalog.Titles.TitleInfo;
import app.nexus.common.error.ApiException;
import app.nexus.common.error.ErrorCode;
import app.nexus.common.persistence.InstantAttributeConverter;
import app.nexus.identity.Viewer;
import app.nexus.library.MediaFiles;
import app.nexus.library.MediaFiles.FileView;
import app.nexus.library.MediaFiles.StreamView;
import app.nexus.library.MediaPathResolver;
import app.nexus.playback.internal.DecisionEngine.AudioTrack;
import app.nexus.playback.internal.DecisionEngine.Decision;
import app.nexus.playback.internal.DecisionEngine.DeviceProfile;
import app.nexus.playback.internal.DecisionEngine.MediaInfo;
import app.nexus.playback.internal.DecisionEngine.Method;
import app.nexus.playback.ActivePlayback;
import app.nexus.progress.ProgressService;

/**
 * Playback sessions: one per "press play". A session fixes the file, the decision (direct play / direct stream /
 * transcode), the selected audio track and quality, and records progress from the client's heartbeats.
 *
 * <p>HLS streams start at a position ({@code streamOffsetMs}); the client adds that offset to the player's clock.
 * Seeking outside what has been produced, or switching audio/quality, starts a new stream generation at the new
 * position. Sessions without any heartbeat or segment request for {@link #IDLE_TIMEOUT} are ended and their FFmpeg
 * process is stopped.
 */
@Service
public class PlaybackService implements ActivePlayback {

    private static final Logger log = LoggerFactory.getLogger(PlaybackService.class);
    static final Duration IDLE_TIMEOUT = Duration.ofSeconds(90);
    static final List<Quality> QUALITIES = List.of(
            new Quality("Original", 0L), new Quality("1080p · 8 Mbps", 8_000_000L),
            new Quality("720p · 4 Mbps", 4_000_000L), new Quality("480p · 1.5 Mbps", 1_500_000L));

    private final MediaFiles mediaFiles;
    private final MediaPathResolver paths;
    private final Titles titles;
    private final ProgressService progress;
    private final TranscodeManager transcoder;
    private final KeyframeLocator keyframes;
    private final StreamTokens tokens;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();

    PlaybackService(MediaFiles mediaFiles, MediaPathResolver paths, Titles titles, ProgressService progress,
                    TranscodeManager transcoder, KeyframeLocator keyframes, StreamTokens tokens, JdbcClient jdbc,
                    JsonMapper json, Clock clock) {
        this.mediaFiles = mediaFiles;
        this.paths = paths;
        this.titles = titles;
        this.progress = progress;
        this.transcoder = transcoder;
        this.keyframes = keyframes;
        this.tokens = tokens;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ API models

    public record Quality(String label, Long maxBitrate) {
    }

    public record AudioOption(int index, String language, String codec, Integer channels, String title,
                              boolean selected) {
    }

    /** @param added subtitles added from a player (they can be removed again); their id is negative */
    public record SubtitleOption(long id, String language, String codec, String title, boolean forced,
                                 boolean hearingImpaired, boolean external, boolean supported, String url,
                                 boolean added) {
    }

    public record QualityOption(String label, long maxBitrate, boolean selected) {
    }

    public record VideoInfo(String codec, Integer width, Integer height, boolean transcoded, Integer outputHeight) {
    }

    public record SessionView(String sessionId, String method, List<String> reasons, String protocol,
                              String streamUrl, long streamOffsetMs, long startPositionMs, Long durationMs,
                              long itemId, String type, String title, String displayTitle, Long showId,
                              VideoInfo video, List<AudioOption> audioTracks, List<SubtitleOption> subtitles,
                              List<QualityOption> qualities, NextEpisode nextEpisode) {
    }

    // ------------------------------------------------------------------ session state

    static final class Session {
        final String id;
        final long userId;
        final TitleInfo title;
        final FileView file;
        volatile List<StreamView> streams; // refreshed when subtitles are added or removed
        final MediaInfo media;
        final DeviceProfile profile;
        final String token;
        final long historyId;
        volatile Decision decision;
        volatile Integer audioIndex;
        volatile Long maxBitrate;
        volatile int generation;
        volatile long offsetMs;
        volatile long positionMs;
        volatile long startPositionMs;
        volatile Instant lastActivity;
        volatile boolean paused;
        volatile String client = "Unknown device";
        volatile Instant startedAt;

        Session(String id, long userId, TitleInfo title, FileView file, List<StreamView> streams,
                MediaInfo media, DeviceProfile profile, String token, long historyId) {
            this.id = id;
            this.userId = userId;
            this.title = title;
            this.file = file;
            this.streams = streams;
            this.media = media;
            this.profile = profile;
            this.token = token;
            this.historyId = historyId;
        }
    }

    // ------------------------------------------------------------------ operations

    public SessionView start(Viewer principal, long itemId, Long fileId, Long startPositionMs,
                             Integer audioIndex, Long maxBitrate, DeviceProfile profile) {
        TitleInfo info = titles.info(itemId).orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "Title not found."));
        if (info.type().equals("SHOW")) {
            NextEpisode next = titles.nextUp(principal.userId(), itemId)
                    .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "This show has no playable episodes."));
            return start(principal, next.id(), null, startPositionMs, audioIndex, maxBitrate, profile);
        }
        if (!info.type().equals("MOVIE") && !info.type().equals("EPISODE")) {
            throw new ApiException(ErrorCode.BAD_REQUEST, "Only movies and episodes can be played.");
        }
        List<FileView> files = mediaFiles.activeFilesForItems(List.of(itemId));
        FileView file = (fileId == null
                ? files.stream().max(Comparator.comparing(f -> f.height() == null ? 0 : f.height()))
                : files.stream().filter(f -> f.id() == fileId).findFirst())
                .orElseThrow(() -> new ApiException(ErrorCode.MEDIA_UNAVAILABLE,
                        "The file for this title is not available (drive disconnected or file removed)."));
        List<StreamView> streams = mediaFiles.streamsForFiles(List.of(file.id())).getOrDefault(file.id(), List.of());
        MediaInfo media = mediaInfo(file, streams);

        long start = startPositionMs != null ? startPositionMs : progress.resumePosition(principal.userId(), itemId);
        if (file.durationMs() != null && start >= file.durationMs() - 5_000) {
            start = 0;
        }
        String id = UUID.randomUUID().toString();
        long historyId = progress.historyStart(principal.userId(), itemId);
        Session session = new Session(id, principal.userId(), info, file, streams, media, profile,
                tokens.issue(id), historyId);
        session.audioIndex = audioIndex;
        session.maxBitrate = maxBitrate == null || maxBitrate <= 0 ? null : maxBitrate;
        session.lastActivity = clock.instant();
        session.startedAt = session.lastActivity;
        session.startPositionMs = start;
        session.positionMs = start;
        sessions.put(id, session);
        try {
            launch(session, start);
        } catch (RuntimeException e) {
            sessions.remove(id);
            progress.historyEnd(historyId, start, false);
            throw e;
        }
        insertRow(session);
        log.info("Playback {} started: {} via {} {}", id, info.displayTitle(), session.decision.method(),
                session.decision.reasons());
        return view(session);
    }

    /** Seek outside the produced range, switch audio track or quality: restarts the stream at {@code positionMs}. */
    public SessionView update(Viewer principal, String sessionId, long positionMs, Integer audioIndex,
                              Long maxBitrate) {
        Session s = owned(principal, sessionId);
        if (audioIndex != null) {
            s.audioIndex = audioIndex;
        }
        if (maxBitrate != null) {
            s.maxBitrate = maxBitrate <= 0 ? null : maxBitrate;
        }
        s.lastActivity = clock.instant();
        s.positionMs = positionMs;
        s.startPositionMs = positionMs;
        launch(s, positionMs);
        updateRow(s, "ACTIVE");
        return view(s);
    }

    public void heartbeat(Viewer principal, String sessionId, long positionMs, boolean paused) {
        Session s = owned(principal, sessionId);
        s.lastActivity = clock.instant();
        s.positionMs = Math.max(0, positionMs);
        s.paused = paused;
        progress.recordPosition(s.userId, s.title.id(), s.positionMs, s.file.durationMs());
        updateRow(s, paused ? "PAUSED" : "ACTIVE");
    }

    public void stop(Viewer principal, String sessionId, long positionMs) {
        Session s = owned(principal, sessionId);
        s.positionMs = Math.max(0, positionMs);
        end(s, true);
    }

    /** The video file a session plays (for adding subtitles to it). */
    public long fileOf(Viewer principal, String sessionId) {
        return owned(principal, sessionId).file.id();
    }

    /** Reloads the subtitle list after subtitles were added or removed, and returns it. */
    public List<SubtitleOption> refreshSubtitles(Viewer principal, String sessionId) {
        Session s = owned(principal, sessionId);
        s.streams = mediaFiles.streamsForFiles(List.of(s.file.id())).getOrDefault(s.file.id(), List.of());
        s.lastActivity = clock.instant();
        return view(s).subtitles();
    }

    /** Labels the device that started a session (shown on the server dashboard). */
    public void describeClient(String sessionId, String client) {
        Session s = sessions.get(sessionId);
        if (s != null && client != null && !client.isBlank()) {
            s.client = client;
        }
    }

    @Override
    public List<ActiveStream> activeStreams() {
        return sessions.values().stream()
                .sorted(Comparator.comparing((Session s) -> s.startedAt))
                .map(s -> new ActiveStream(s.id, s.title.displayTitle(), s.title.type(), s.decision.method().name(),
                        !s.decision.copyVideo(), s.paused, s.positionMs, s.file.durationMs(), s.client,
                        s.startedAt, s.lastActivity))
                .toList();
    }

    // ------------------------------------------------------------------ stream access (token-authenticated)

    Session forStream(String sessionId, String token) {
        Session s = sessions.get(sessionId);
        if (s == null || !tokens.verify(sessionId, token)) {
            throw new ApiException(ErrorCode.STREAM_TOKEN_INVALID, "This stream link is not valid (it may have ended).");
        }
        s.lastActivity = clock.instant();
        return s;
    }

    Path sourcePath(Session s) {
        return paths.resolve(s.file.id());
    }

    Path sidecarPath(Session s, long streamId) {
        return paths.resolveSidecar(s.file.id(), streamId);
    }

    int activeSessions() {
        return sessions.size();
    }

    // ------------------------------------------------------------------ internals

    private void launch(Session s, long positionMs) {
        Decision decision = DecisionEngine.decide(s.media, s.profile, s.audioIndex, s.maxBitrate);
        s.decision = decision;
        s.generation++;
        if (decision.method() == Method.DIRECT_PLAY) {
            transcoder.stop(s.id);
            s.offsetMs = 0;
        } else {
            Path source = sourcePath(s);
            double start = positionMs / 1000.0;
            if (decision.copyVideo() && start > 0) {
                // Copied video starts on a keyframe: start exactly there and tell the client the real offset.
                double keyframe = keyframes.keyframeAtOrBefore(source, start);
                transcoder.start(s.id, s.generation, source, decision, keyframe > 0 ? keyframe + 0.001 : 0);
                s.offsetMs = Math.round(keyframe * 1000);
            } else {
                transcoder.start(s.id, s.generation, source, decision, start);
                s.offsetMs = positionMs;
            }
        }
    }

    @Scheduled(fixedDelay = 15_000, initialDelay = 15_000)
    void reapIdleSessions() {
        Instant cutoff = clock.instant().minus(IDLE_TIMEOUT);
        for (Session s : List.copyOf(sessions.values())) {
            if (s.lastActivity.isBefore(cutoff)) {
                log.info("Playback {} idle for {}s; ending it", s.id, IDLE_TIMEOUT.toSeconds());
                end(s, false);
            }
        }
    }

    private void end(Session s, boolean recordPosition) {
        if (sessions.remove(s.id) == null) {
            return;
        }
        transcoder.stop(s.id);
        boolean completed = false;
        if (recordPosition) {
            completed = progress.recordPosition(s.userId, s.title.id(), s.positionMs, s.file.durationMs());
        }
        Long duration = s.file.durationMs();
        completed |= duration != null && duration > 0 && s.positionMs * 100 >= duration * 90;
        progress.historyEnd(s.historyId, s.positionMs, completed);
        updateRow(s, "ENDED");
    }

    private Session owned(Viewer principal, String sessionId) {
        Session s = sessions.get(sessionId);
        if (s == null || s.userId != principal.userId()) {
            throw new ApiException(ErrorCode.NOT_FOUND, "Playback session not found (it may have timed out).");
        }
        return s;
    }

    private SessionView view(Session s) {
        Decision d = s.decision;
        String base = "/api/v1/stream/" + s.id + "/" + s.token;
        boolean hls = d.method() != Method.DIRECT_PLAY;
        List<AudioOption> audio = new ArrayList<>();
        for (StreamView st : s.streams) {
            if (st.type().equals("AUDIO") && st.index() != null) {
                audio.add(new AudioOption(st.index(), st.language(), st.codec(), st.channels(), st.title(),
                        d.audio() != null && d.audio().index() == st.index()));
            }
        }
        List<SubtitleOption> subtitles = new ArrayList<>();
        for (StreamView st : s.streams) {
            if (st.type().equals("SUBTITLE")) {
                boolean text = Boolean.TRUE.equals(st.textSubtitle());
                subtitles.add(new SubtitleOption(st.id(), st.language(), st.codec(), st.title(), st.forced(),
                        st.hearingImpaired(), st.external(), text, text ? base + "/subtitles/" + st.id() + ".vtt" : null,
                        st.id() < 0));
            }
        }
        long selectedBitrate = s.maxBitrate == null ? 0 : s.maxBitrate;
        List<QualityOption> qualities = QUALITIES.stream()
                .map(q -> new QualityOption(q.label(), q.maxBitrate(), q.maxBitrate() == selectedBitrate)).toList();
        NextEpisode next = s.title.type().equals("EPISODE") ? titles.episodeAfter(s.title.id(), s.userId).orElse(null) : null;
        return new SessionView(s.id, d.method().name(), d.reasons(), hls ? "HLS" : "HTTP",
                hls ? base + "/g" + s.generation + "/index.m3u8" : base + "/file",
                s.offsetMs, s.startPositionMs, s.file.durationMs(), s.title.id(), s.title.type(), s.title.title(),
                s.title.displayTitle(), s.title.showId(),
                new VideoInfo(s.file.videoCodec(), s.file.width(), s.file.height(), !d.copyVideo(),
                        d.copyVideo() ? s.file.height() : d.targetHeight()),
                audio, subtitles, qualities, next);
    }

    private static MediaInfo mediaInfo(FileView file, List<StreamView> streams) {
        List<AudioTrack> audio = streams.stream()
                .filter(st -> st.type().equals("AUDIO") && st.index() != null)
                .map(st -> new AudioTrack(st.index(), st.codec(), st.channels(), st.isDefault()))
                .toList();
        Long bitrate = null;
        if (file.durationMs() != null && file.durationMs() > 0) {
            bitrate = file.sizeBytes() * 8_000 / file.durationMs(); // average bits/s from size and duration
        }
        return new MediaInfo(file.container(), file.videoCodec(), file.height(), file.videoBitDepth(), bitrate, audio);
    }

    private void insertRow(Session s) {
        String now = InstantAttributeConverter.format(clock.instant());
        jdbc.sql("""
                        INSERT INTO playback_sessions (id, user_id, media_item_id, media_file_id, method,
                          decision_json, state, position_ms, started_at, last_heartbeat_at)
                        VALUES (?, ?, ?, ?, ?, ?, 'ACTIVE', ?, ?, ?)""")
                .params(s.id, s.userId, s.title.id(), s.file.id(), s.decision.method().name(),
                        json.writeValueAsString(s.decision), s.positionMs, now, now)
                .update();
    }

    private void updateRow(Session s, String state) {
        String now = InstantAttributeConverter.format(clock.instant());
        jdbc.sql("""
                        UPDATE playback_sessions SET method = ?, decision_json = ?, state = ?, position_ms = ?,
                          last_heartbeat_at = ?, ended_at = CASE WHEN ? = 'ENDED' THEN ? ELSE ended_at END
                        WHERE id = ?""")
                .params(s.decision.method().name(), json.writeValueAsString(s.decision), state, s.positionMs, now,
                        state, now, s.id)
                .update();
    }
}
