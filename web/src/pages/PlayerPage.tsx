import { AddSubtitles } from "../components/AddSubtitles";
import { useCallback, useEffect, useRef, useState } from "react";
import { useNavigate, useParams, useSearchParams } from "react-router";
import { useQueryClient } from "@tanstack/react-query";
import Hls from "hls.js";
import { api, errorMessage } from "../api/client";
import type { SessionView } from "../api/types";
import { detectDeviceProfile } from "../lib/deviceProfile";
import { activeCues, parseVtt, type Cue } from "../lib/vtt";
import { channelsLabel, codecName, languageName } from "../lib/format";

const HEARTBEAT_MS = 10_000;
const NEXT_EPISODE_COUNTDOWN = 8;

function clock(ms: number): string {
  const total = Math.max(0, Math.floor(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = total % 60;
  return h > 0 ? `${h}:${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}` : `${m}:${String(s).padStart(2, "0")}`;
}

const METHOD_LABEL: Record<string, string> = {
  DIRECT_PLAY: "Direct play — original file",
  DIRECT_STREAM: "Direct stream — repackaged, original quality",
  TRANSCODE: "Transcoding — converted by the server",
};

/**
 * Netflix-style player. The server decides how the file is delivered: the original file (direct play) or HLS that
 * starts at `streamOffsetMs`. The timeline always shows the whole title; seeking outside the part the server has
 * produced asks it to restart the stream at that position. Subtitles are rendered here from WebVTT (absolute times).
 */
export function PlayerPage() {
  const itemId = Number(useParams().id);
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const containerRef = useRef<HTMLDivElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  const hlsRef = useRef<Hls | null>(null);
  const sessionRef = useRef<SessionView | null>(null);
  const timeRef = useRef(0);

  const [session, setSession] = useState<SessionView | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [waiting, setWaiting] = useState(true);
  const [playing, setPlaying] = useState(false);
  const [time, setTime] = useState(0);
  const [scrub, setScrub] = useState<number | null>(null);
  const [bufferedEnd, setBufferedEnd] = useState(0);
  const [volume, setVolume] = useState(() => Number(localStorageGet("nexus.volume") ?? 1));
  const [muted, setMuted] = useState(false);
  const [controls, setControls] = useState(true);
  const [panel, setPanel] = useState<null | "tracks" | "addSubs" | "quality" | "speed" | "info">(null);
  // Playback speed; kept when the next episode starts (same player).
  const [speed, setSpeed] = useState(1);
  const speedRef = useRef(1);
  const [subtitleId, setSubtitleId] = useState<number | null>(null);
  const [cues, setCues] = useState<Cue[]>([]);
  const [fullscreen, setFullscreen] = useState(false);
  const [countdown, setCountdown] = useState<number | null>(null);

  const absoluteTime = useCallback(() => {
    const s = sessionRef.current;
    const v = videoRef.current;
    if (!s || !v) return timeRef.current;
    return s.streamOffsetMs + v.currentTime * 1000;
  }, []);

  // ------------------------------------------------------------------ attach a stream to the <video>
  const attach = useCallback((s: SessionView) => {
    const video = videoRef.current!;
    sessionRef.current = s;
    setSession(s);
    setWaiting(true);
    hlsRef.current?.destroy();
    hlsRef.current = null;
    timeRef.current = s.startPositionMs;
    setTime(s.startPositionMs);

    if (s.protocol === "HLS" && Hls.isSupported()) {
      const hls = new Hls({ startPosition: 0, maxBufferLength: 60, backBufferLength: 120 });
      hls.on(Hls.Events.ERROR, (_event, data) => {
        if (!data.fatal) return;
        if (data.type === Hls.ErrorTypes.NETWORK_ERROR) hls.startLoad();
        else if (data.type === Hls.ErrorTypes.MEDIA_ERROR) hls.recoverMediaError();
        else setError("Playback failed. The stream could not be decoded.");
      });
      hls.loadSource(s.streamUrl);
      hls.attachMedia(video);
      hlsRef.current = hls;
    } else {
      video.src = s.streamUrl;
      if (s.protocol === "HTTP" && s.startPositionMs > 0) {
        video.addEventListener("loadedmetadata", () => (video.currentTime = s.startPositionMs / 1000), { once: true });
      }
    }
    // A new source resets the rate; keep the chosen speed.
    video.defaultPlaybackRate = speedRef.current;
    video.playbackRate = speedRef.current;
    video.play().catch(() => setPlaying(false));
  }, []);

  const stopSession = useCallback(() => {
    const s = sessionRef.current;
    if (!s) return;
    sessionRef.current = null;
    // keepalive lets the request finish even while the page is being closed.
    fetch(`/api/v1/playback/sessions/${s.sessionId}/stop`, {
      method: "POST",
      keepalive: true,
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ positionMs: Math.round(timeRef.current) }),
    }).finally(() => {
      queryClient.invalidateQueries({ queryKey: ["home"] });
      queryClient.invalidateQueries({ queryKey: ["item"] });
      queryClient.invalidateQueries({ queryKey: ["episodes"] });
      queryClient.invalidateQueries({ queryKey: ["folders"] });
    });
  }, [queryClient]);

  // ------------------------------------------------------------------ start / stop the session
  useEffect(() => {
    let cancelled = false;
    setError(null);
    setCountdown(null);
    setCues([]);
    setSubtitleId(null);
    const t = params.get("t");
    const file = params.get("file");
    api
      .POST("/api/v1/playback/sessions", {
        body: {
          mediaItemId: itemId,
          mediaFileId: file === null ? undefined : Number(file),
          startPositionMs: t === null ? undefined : Number(t),
          deviceProfile: detectDeviceProfile(),
        },
      })
      .then(({ data }) => {
        const s = data as SessionView;
        if (cancelled) {
          // The page was left (or React re-ran the effect) before the session arrived: release it at once.
          api.POST("/api/v1/playback/sessions/{id}/stop", { params: { path: { id: s.sessionId } }, body: { positionMs: 0 } });
          return;
        }
        attach(s);
        const forced = s.subtitles.find((sub) => sub.forced && sub.supported);
        if (forced) setSubtitleId(forced.id);
      })
      .catch((e) => !cancelled && setError(errorMessage(e)));
    const onPageHide = () => stopSession();
    window.addEventListener("pagehide", onPageHide);
    return () => {
      cancelled = true;
      window.removeEventListener("pagehide", onPageHide);
      stopSession();
      hlsRef.current?.destroy();
      hlsRef.current = null;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [itemId]);

  // ------------------------------------------------------------------ progress heartbeats
  useEffect(() => {
    const beat = () => {
      const s = sessionRef.current;
      const v = videoRef.current;
      if (!s || !v) return;
      api
        .POST("/api/v1/playback/sessions/{id}/heartbeat", {
          params: { path: { id: s.sessionId } },
          body: { positionMs: Math.round(timeRef.current), paused: v.paused },
        })
        .catch(() => {});
    };
    const timer = setInterval(beat, HEARTBEAT_MS);
    const video = videoRef.current;
    video?.addEventListener("pause", beat);
    return () => {
      clearInterval(timer);
      video?.removeEventListener("pause", beat);
    };
  }, []);

  // ------------------------------------------------------------------ video element events
  useEffect(() => {
    const video = videoRef.current!;
    const onTime = () => {
      const abs = absoluteTime();
      timeRef.current = abs;
      setTime(abs);
      const s = sessionRef.current;
      if (s && video.buffered.length) setBufferedEnd(s.streamOffsetMs + video.buffered.end(video.buffered.length - 1) * 1000);
    };
    const onPlay = () => setPlaying(true);
    const onPause = () => setPlaying(false);
    const onWaiting = () => setWaiting(true);
    const onPlaying = () => setWaiting(false);
    const onEnded = () => {
      setPlaying(false);
      if (sessionRef.current?.nextEpisode) setCountdown(NEXT_EPISODE_COUNTDOWN);
    };
    const onError = () => {
      if (!hlsRef.current && video.error) setError("This browser could not play the stream.");
    };
    video.addEventListener("timeupdate", onTime);
    video.addEventListener("play", onPlay);
    video.addEventListener("pause", onPause);
    video.addEventListener("waiting", onWaiting);
    video.addEventListener("playing", onPlaying);
    video.addEventListener("canplay", onPlaying);
    video.addEventListener("ended", onEnded);
    video.addEventListener("error", onError);
    return () => {
      video.removeEventListener("timeupdate", onTime);
      video.removeEventListener("play", onPlay);
      video.removeEventListener("pause", onPause);
      video.removeEventListener("waiting", onWaiting);
      video.removeEventListener("playing", onPlaying);
      video.removeEventListener("canplay", onPlaying);
      video.removeEventListener("ended", onEnded);
      video.removeEventListener("error", onError);
    };
  }, [absoluteTime]);

  useEffect(() => {
    const video = videoRef.current!;
    video.volume = volume;
    video.muted = muted;
    localStorageSet("nexus.volume", String(volume));
  }, [volume, muted]);

  // ------------------------------------------------------------------ subtitles
  useEffect(() => {
    const url = session?.subtitles.find((s) => s.id === subtitleId)?.url;
    if (!url) {
      setCues([]);
      return;
    }
    let cancelled = false;
    fetch(url)
      .then((r) => (r.ok ? r.text() : Promise.reject(new Error("Subtitles unavailable"))))
      .then((text) => !cancelled && setCues(parseVtt(text)))
      .catch(() => !cancelled && setCues([]));
    return () => {
      cancelled = true;
    };
  }, [subtitleId, session]);

  // ------------------------------------------------------------------ next episode countdown
  const goNext = useCallback(() => {
    const next = sessionRef.current?.nextEpisode;
    if (next) navigate(`/watch/${next.id}`, { replace: true });
  }, [navigate]);

  useEffect(() => {
    if (countdown === null) return;
    if (countdown <= 0) {
      goNext();
      return;
    }
    const t = setTimeout(() => setCountdown((c) => (c === null ? null : c - 1)), 1000);
    return () => clearTimeout(t);
  }, [countdown, goNext]);

  // ------------------------------------------------------------------ actions
  const restart = useCallback(
    async (positionMs: number, change: { audioStreamIndex?: number; maxBitrate?: number } = {}) => {
      const s = sessionRef.current;
      if (!s) return;
      setWaiting(true);
      try {
        const { data } = await api.PATCH("/api/v1/playback/sessions/{id}", {
          params: { path: { id: s.sessionId } },
          body: { positionMs: Math.round(positionMs), ...change },
        });
        attach(data as SessionView);
      } catch (e) {
        setError(errorMessage(e));
      }
    },
    [attach],
  );

  const seek = useCallback(
    (targetMs: number) => {
      const s = sessionRef.current;
      const video = videoRef.current;
      if (!s || !video) return;
      const duration = s.durationMs ?? Number.MAX_SAFE_INTEGER;
      const abs = Math.min(Math.max(0, targetMs), Math.max(0, duration - 1000));
      setCountdown(null);
      timeRef.current = abs;
      setTime(abs);
      if (s.protocol === "HTTP") {
        video.currentTime = abs / 1000;
        return;
      }
      const relative = (abs - s.streamOffsetMs) / 1000;
      const producedEnd = video.seekable.length ? video.seekable.end(video.seekable.length - 1) : 0;
      if (relative >= 0 && relative <= producedEnd - 0.5) {
        video.currentTime = relative;
      } else {
        void restart(abs);
      }
    },
    [restart],
  );

  // Subtitles added or removed from the player: keep the session (and its ref) in step.
  const replaceSubtitles = useCallback((subtitles: SessionView["subtitles"]) => {
    const s = sessionRef.current;
    if (!s) return;
    const next = { ...s, subtitles };
    sessionRef.current = next;
    setSession(next);
  }, []);

  const removeSubtitles = useCallback(
    async (id: number) => {
      const s = sessionRef.current;
      if (!s) return;
      try {
        const { data } = await api.DELETE("/api/v1/playback/sessions/{id}/subtitles/{streamId}", {
          params: { path: { id: s.sessionId, streamId: id } },
        });
        if (subtitleId === id) setSubtitleId(null);
        replaceSubtitles(data as SessionView["subtitles"]);
      } catch (err) {
        window.alert(errorMessage(err)); // playback goes on
      }
    },
    [replaceSubtitles, subtitleId],
  );

  const togglePlay = useCallback(() => {
    const video = videoRef.current;
    if (!video) return;
    if (video.paused) void video.play();
    else video.pause();
  }, []);

  const toggleFullscreen = useCallback(() => {
    if (document.fullscreenElement) void document.exitFullscreen();
    else void containerRef.current?.requestFullscreen();
  }, []);

  useEffect(() => {
    const onChange = () => setFullscreen(Boolean(document.fullscreenElement));
    document.addEventListener("fullscreenchange", onChange);
    return () => document.removeEventListener("fullscreenchange", onChange);
  }, []);

  useEffect(() => {
    speedRef.current = speed;
    const video = videoRef.current;
    if (!video) return;
    video.defaultPlaybackRate = speed;
    video.playbackRate = speed;
  }, [speed]);

  // Keyboard: space/k play, ←/→ 10 s, ↑/↓ volume, f fullscreen, m mute, i stream info, < / > speed, Esc closes panels.
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      if ((e.target as HTMLElement)?.tagName === "INPUT" && (e.target as HTMLInputElement).type !== "range") return;
      switch (e.key) {
        case " ":
        case "k":
          e.preventDefault();
          togglePlay();
          break;
        case "ArrowLeft":
          e.preventDefault();
          seek(timeRef.current - 10_000);
          break;
        case "ArrowRight":
          e.preventDefault();
          seek(timeRef.current + 10_000);
          break;
        case "ArrowUp":
          e.preventDefault();
          setVolume((v) => Math.min(1, v + 0.1));
          break;
        case "ArrowDown":
          e.preventDefault();
          setVolume((v) => Math.max(0, v - 0.1));
          break;
        case "f":
          toggleFullscreen();
          break;
        case "m":
          setMuted((m) => !m);
          break;
        case "i":
          setPanel((p) => (p === "info" ? null : "info"));
          break;
        case ">":
          setSpeed((s) => SPEEDS[Math.min(SPEEDS.length - 1, SPEEDS.indexOf(s) + 1)] ?? s);
          break;
        case "<":
          setSpeed((s) => SPEEDS[Math.max(0, SPEEDS.indexOf(s) - 1)] ?? s);
          break;
        case "Escape":
          setPanel(null);
          break;
      }
      showControls();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [seek, togglePlay, toggleFullscreen]);

  // Auto-hide controls while playing.
  const hideTimer = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const showControls = useCallback(() => {
    setControls(true);
    clearTimeout(hideTimer.current);
    hideTimer.current = setTimeout(() => setControls(false), 3000);
  }, []);
  const controlsVisible = controls || !playing || panel !== null || countdown !== null;

  // ------------------------------------------------------------------ render
  const duration = session?.durationMs ?? 0;
  const shown = Math.min(scrub ?? time, duration || Number.MAX_SAFE_INTEGER);
  const nearEnd = session?.nextEpisode && duration > 0 && time > duration - Math.min(30_000, duration * 0.1);
  const exit = () => navigate(-1);

  return (
    <div
      ref={containerRef}
      className={`fixed inset-0 z-50 bg-black select-none ${controlsVisible ? "" : "cursor-none"}`}
      onMouseMove={showControls}
      onClick={(e) => {
        if (e.target === e.currentTarget || e.target === videoRef.current) {
          if (panel) setPanel(null);
          else togglePlay();
        }
      }}
      onDoubleClick={(e) => e.target === videoRef.current && toggleFullscreen()}
    >
      <video ref={videoRef} className="h-full w-full" playsInline />

      {/* Subtitles */}
      {cues.length > 0 && (
        <div className={`pointer-events-none absolute inset-x-0 flex flex-col items-center px-8 text-center transition-all ${controlsVisible ? "bottom-32" : "bottom-14"}`}>
          {activeCues(cues, shown).map((cue, i) => (
            <div key={i} className="mb-1 space-y-0.5">
              {cue.lines.map((line, j) => (
                <div key={j} className="inline-block rounded bg-black/70 px-3 py-0.5 text-[clamp(16px,2.4vw,34px)] font-medium leading-snug [text-shadow:0_1px_2px_#000]">
                  {line}
                </div>
              ))}
            </div>
          ))}
        </div>
      )}

      {waiting && !error && (
        <div className="pointer-events-none absolute inset-0 flex items-center justify-center">
          <span className="h-14 w-14 animate-spin rounded-full border-4 border-white/25 border-t-accent" />
        </div>
      )}

      {error && (
        <div className="absolute inset-0 flex flex-col items-center justify-center gap-5 bg-black/80 p-6 text-center">
          <p className="max-w-lg text-lg">{error}</p>
          <button onClick={exit} className="rounded-md bg-white px-6 py-2.5 font-semibold text-black">Go back</button>
        </div>
      )}

      {countdown !== null && session?.nextEpisode && (
        <div className="absolute bottom-28 right-8 w-80 rounded-lg bg-surface/95 p-5 shadow-2xl ring-1 ring-white/10">
          <div className="text-xs uppercase tracking-widest text-muted">Next episode in {countdown}</div>
          <div className="mt-1 font-semibold">{session.nextEpisode.title}</div>
          <div className="mt-4 flex gap-2">
            <button onClick={goNext} className="flex-1 rounded bg-white py-2 font-semibold text-black">Play now</button>
            <button onClick={() => setCountdown(null)} className="rounded bg-white/15 px-4 py-2">Cancel</button>
          </div>
        </div>
      )}

      {/* Top bar */}
      <div className={`absolute inset-x-0 top-0 flex items-center gap-4 bg-gradient-to-b from-black/80 to-transparent px-6 pb-12 pt-5 transition-opacity duration-300 ${controlsVisible ? "opacity-100" : "pointer-events-none opacity-0"}`}>
        <button onClick={exit} aria-label="Back" className="text-3xl leading-none hover:text-white/80">←</button>
        <div className="min-w-0 truncate text-lg font-semibold">{session?.displayTitle}</div>
      </div>

      {/* Bottom controls */}
      <div
        className={`absolute inset-x-0 bottom-0 bg-gradient-to-t from-black/90 via-black/60 to-transparent px-6 pb-5 pt-16 transition-opacity duration-300 ${controlsVisible ? "opacity-100" : "pointer-events-none opacity-0"}`}
      >
        <div className="relative flex items-center gap-4">
          <div className="relative h-5 flex-1">
            <div className="absolute top-1/2 h-1 w-full -translate-y-1/2 rounded bg-white/25" />
            {duration > 0 && (
              <div className="absolute top-1/2 h-1 -translate-y-1/2 rounded bg-white/40" style={{ left: `${((session?.streamOffsetMs ?? 0) / duration) * 100}%`, width: `${Math.max(0, (bufferedEnd - (session?.streamOffsetMs ?? 0)) / duration) * 100}%` }} />
            )}
            <div className="absolute top-1/2 h-1 -translate-y-1/2 rounded bg-accent" style={{ width: `${duration ? (shown / duration) * 100 : 0}%` }} />
            <input
              type="range"
              aria-label="Seek"
              min={0}
              max={duration || 1}
              step={1000}
              value={shown}
              onChange={(e) => setScrub(Number(e.target.value))}
              onPointerUp={() => {
                if (scrub !== null) seek(scrub);
                setScrub(null);
              }}
              onKeyUp={() => {
                if (scrub !== null) seek(scrub);
                setScrub(null);
              }}
              className="absolute inset-0 h-5 w-full cursor-pointer appearance-none bg-transparent [&::-webkit-slider-thumb]:h-4 [&::-webkit-slider-thumb]:w-4 [&::-webkit-slider-thumb]:appearance-none [&::-webkit-slider-thumb]:rounded-full [&::-webkit-slider-thumb]:bg-accent"
            />
          </div>
          <span className="w-24 text-right text-sm tabular-nums text-white/85">-{clock(duration - shown)}</span>
        </div>

        <div className="mt-3 flex items-center gap-5 text-2xl">
          <button onClick={togglePlay} aria-label={playing ? "Pause" : "Play"} className="w-8 hover:scale-110">{playing ? "❚❚" : "▶"}</button>
          <button onClick={() => seek(timeRef.current - 10_000)} aria-label="Back 10 seconds" className="text-base font-semibold hover:scale-110">↺10</button>
          <button onClick={() => seek(timeRef.current + 10_000)} aria-label="Forward 10 seconds" className="text-base font-semibold hover:scale-110">10↻</button>
          <div className="group flex items-center gap-2">
            <button onClick={() => setMuted((m) => !m)} aria-label={muted ? "Unmute" : "Mute"} className="text-xl">{muted || volume === 0 ? "🔇" : "🔊"}</button>
            <input type="range" aria-label="Volume" min={0} max={1} step={0.05} value={muted ? 0 : volume} onChange={(e) => { setVolume(Number(e.target.value)); setMuted(false); }} className="w-0 accent-white transition-all group-hover:w-24" />
          </div>
          <span className="text-sm tabular-nums text-white/80">{clock(shown)} / {clock(duration)}</span>

          <div className="ml-auto flex items-center gap-5 text-base">
            {nearEnd && countdown === null && (
              <button onClick={goNext} className="rounded bg-white px-4 py-1.5 text-sm font-semibold text-black">Next episode ›</button>
            )}
            <button onClick={() => setPanel(panel === "tracks" ? null : "tracks")} className="hover:text-white/80" aria-label="Audio and subtitles">💬 Audio & Subtitles</button>
            <button onClick={() => setPanel(panel === "speed" ? null : "speed")} className={`hover:text-white/80 ${speed !== 1 ? "font-semibold text-accent" : ""}`} aria-label="Playback speed">⏩ {speed === 1 ? "Speed" : speedLabel(speed)}</button>
            <button onClick={() => setPanel(panel === "quality" ? null : "quality")} className="hover:text-white/80" aria-label="Quality">⚙ Quality</button>
            {session?.nextEpisode && <button onClick={goNext} className="hover:text-white/80" aria-label="Next episode">⏭</button>}
            <button onClick={toggleFullscreen} className="text-xl hover:scale-110" aria-label="Fullscreen">{fullscreen ? "🗗" : "⛶"}</button>
          </div>
        </div>
      </div>

      {/* Panels */}
      {session && panel === "tracks" && (
        <Panel onClose={() => setPanel(null)}>
          <div className="grid gap-8 sm:grid-cols-2">
            <div>
              <h3 className="mb-3 text-lg font-semibold">Audio</h3>
              {session.audioTracks.length === 0 && <p className="text-muted">No audio</p>}
              {session.audioTracks.map((a) => (
                <Choice key={a.index} selected={a.selected} onClick={() => !a.selected && restart(timeRef.current, { audioStreamIndex: a.index })}>
                  {languageName(a.language)} <span className="text-muted">· {codecName(a.codec)} {channelsLabel(a.channels)}{a.title ? ` · ${a.title}` : ""}</span>
                </Choice>
              ))}
            </div>
            <div>
              <h3 className="mb-3 text-lg font-semibold">Subtitles</h3>
              <Choice selected={subtitleId === null} onClick={() => setSubtitleId(null)}>Off</Choice>
              {session.subtitles.map((s) => (
                <div key={s.id} className="flex items-center">
                  <div className="min-w-0 flex-1">
                    <Choice selected={subtitleId === s.id} disabled={!s.supported} onClick={() => setSubtitleId(s.id)}>
                      {s.language ? languageName(s.language) : s.added ? "Added subtitles" : languageName(s.language)}
                      <span className="text-muted">
                        {s.forced ? " · Forced" : ""}{s.hearingImpaired ? " · SDH" : ""}{s.title ? ` · ${s.title}` : ""}
                        {!s.supported ? " · picture subtitles (not supported yet)" : ""}
                      </span>
                    </Choice>
                  </div>
                  {s.added && (
                    <button onClick={() => removeSubtitles(s.id)} className="px-2 text-muted hover:text-ink" aria-label="Remove these subtitles" title="Remove">✕</button>
                  )}
                </div>
              ))}
              <button onClick={() => setPanel("addSubs")} className="mt-2 w-full rounded px-2 py-1.5 text-left text-sm font-semibold text-accent hover:bg-white/10">
                + Add subtitles…
              </button>
            </div>
          </div>
        </Panel>
      )}
      {session && panel === "addSubs" && (
        <Panel onClose={() => setPanel(null)}>
          <AddSubtitles
            sessionId={session.sessionId}
            onClose={() => setPanel("tracks")}
            onChanged={(subtitles, addedId) => {
              replaceSubtitles(subtitles);
              if (addedId !== null) setSubtitleId(addedId);
              setPanel(null);
            }}
          />
        </Panel>
      )}
      {session && panel === "quality" && (
        <Panel onClose={() => setPanel(null)}>
          <h3 className="mb-3 text-lg font-semibold">Quality</h3>
          {session.qualities.map((q) => (
            <Choice key={q.label} selected={q.selected} onClick={() => !q.selected && restart(timeRef.current, { maxBitrate: q.maxBitrate })}>
              {q.label}
            </Choice>
          ))}
          <p className="mt-3 text-xs text-muted">Lower quality makes the server convert the video, which uses more of its processor.</p>
        </Panel>
      )}
      {panel === "speed" && (
        <Panel onClose={() => setPanel(null)}>
          <h3 className="mb-3 text-lg font-semibold">Playback speed</h3>
          {SPEEDS.map((s) => (
            <Choice key={s} selected={speed === s} onClick={() => setSpeed(s)}>
              {s === 1 ? "1x (Normal)" : speedLabel(s)}
            </Choice>
          ))}
          <p className="mt-3 text-xs text-muted">Keyboard: &lt; slower, &gt; faster.</p>
        </Panel>
      )}
      {session && panel === "info" && (
        <Panel onClose={() => setPanel(null)}>
          <h3 className="mb-3 text-lg font-semibold">Stream info</h3>
          <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-1.5 text-sm">
            <dt className="text-muted">Delivery</dt><dd>{METHOD_LABEL[session.method] ?? session.method}</dd>
            <dt className="text-muted">Why</dt><dd>{session.reasons.length ? session.reasons.join(", ") : "This device plays the original file"}</dd>
            <dt className="text-muted">Source video</dt><dd>{codecName(session.video.codec)} {session.video.width}×{session.video.height}</dd>
            <dt className="text-muted">Output</dt><dd>{session.video.transcoded ? `H.264 ${session.video.outputHeight}p` : "Original video"}</dd>
            <dt className="text-muted">Protocol</dt><dd>{session.protocol}</dd>
          </dl>
        </Panel>
      )}
    </div>
  );
}

const SPEEDS = [1, 1.25, 1.5, 2];

function speedLabel(s: number): string {
  return `${s}x`;
}

function Panel({ children, onClose }: { children: React.ReactNode; onClose: () => void }) {
  return (
    <div className="absolute bottom-28 right-6 max-h-[60vh] w-[min(640px,calc(100vw-3rem))] overflow-auto rounded-lg bg-surface/95 p-6 shadow-2xl ring-1 ring-white/10 backdrop-blur" onClick={(e) => e.stopPropagation()}>
      <button onClick={onClose} aria-label="Close" className="float-right text-muted hover:text-ink">✕</button>
      {children}
    </div>
  );
}

function Choice({ selected, disabled, onClick, children }: { selected: boolean; disabled?: boolean; onClick: () => void; children: React.ReactNode }) {
  return (
    <button
      disabled={disabled}
      onClick={onClick}
      className={`flex w-full items-center gap-3 rounded px-2 py-1.5 text-left text-sm transition hover:bg-white/10 disabled:cursor-not-allowed disabled:opacity-40 ${selected ? "font-semibold text-ink" : "text-ink/75"}`}
    >
      <span className="w-4 text-accent">{selected ? "✓" : ""}</span>
      <span>{children}</span>
    </button>
  );
}

function localStorageGet(key: string): string | null {
  try {
    return localStorage.getItem(key);
  } catch {
    return null;
  }
}

function localStorageSet(key: string, value: string) {
  try {
    localStorage.setItem(key, value);
  } catch {
    // storage unavailable
  }
}
