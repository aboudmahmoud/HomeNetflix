import { useEffect, useRef, useState } from "react";
import { api, errorMessage, ApiError } from "../api/client";
import type { Schemas } from "../api/client";
import type { SubtitleOption } from "../api/types";

type Candidate = Required<Schemas["Candidate"]>;

export const SUBTITLE_LANGUAGES = [
  { code: "", label: "Detect from the file name" },
  { code: "ara", label: "العربية (Arabic)" },
  { code: "eng", label: "English" },
  { code: "fra", label: "Français (French)" },
  { code: "spa", label: "Español (Spanish)" },
  { code: "deu", label: "Deutsch (German)" },
  { code: "tur", label: "Türkçe (Turkish)" },
  { code: "jpn", label: "日本語 (Japanese)" },
];

/**
 * Add subtitles to the video that is playing: pick a subtitle file found in the library folders (nearby ones are
 * listed at once, a search looks through the whole library folder), or upload one from this device.
 * {@link onChanged} receives the session's new subtitle list and the id of the subtitles just added.
 */
export function AddSubtitles({ sessionId, onChanged, onClose }: {
  sessionId: string;
  onChanged: (subtitles: SubtitleOption[], addedId: number | null) => void;
  onClose: () => void;
}) {
  const [query, setQuery] = useState("");
  const [debounced, setDebounced] = useState("");
  const [candidates, setCandidates] = useState<Candidate[] | null>(null);
  const [language, setLanguage] = useState("");
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const fileInput = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const t = setTimeout(() => setDebounced(query.trim()), 300);
    return () => clearTimeout(t);
  }, [query]);

  useEffect(() => {
    let cancelled = false;
    setCandidates(null);
    api
      .GET("/api/v1/playback/sessions/{id}/subtitles/candidates", { params: { path: { id: sessionId }, query: { q: debounced || undefined } } })
      .then(({ data }) => !cancelled && setCandidates((data ?? []) as Candidate[]))
      .catch((err) => {
        if (cancelled) return;
        setCandidates([]);
        setError(errorMessage(err));
      });
    return () => {
      cancelled = true;
    };
  }, [sessionId, debounced]);

  const added = (before: SubtitleOption[] | null, after: SubtitleOption[]) => {
    const known = new Set((before ?? []).map((s) => s.id));
    const fresh = after.filter((s) => s.added && !known.has(s.id));
    return fresh.length ? Math.min(...fresh.map((s) => s.id)) : null; // newest added has the lowest (negative) id
  };

  const attach = async (c: Candidate) => {
    setBusy(c.path);
    setError(null);
    try {
      const before = await currentList();
      const { data } = await api.POST("/api/v1/playback/sessions/{id}/subtitles", {
        params: { path: { id: sessionId } },
        body: { path: c.path, language: language || undefined },
      });
      const list = data as SubtitleOption[];
      onChanged(list, added(before, list));
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(null);
    }
  };

  const upload = async (file: File) => {
    setBusy("upload");
    setError(null);
    const before = await currentList().catch(() => null);
    const form = new FormData();
    form.append("file", file);
    const qs = language ? `?language=${encodeURIComponent(language)}` : "";
    try {
      const response = await fetch(`/api/v1/playback/sessions/${sessionId}/subtitles/upload${qs}`, { method: "POST", body: form });
      const body = await response.json().catch(() => null);
      if (!response.ok) throw new ApiError(response.status, body?.code ?? "ERROR", body?.detail ?? "The upload failed.");
      const list = body as SubtitleOption[];
      onChanged(list, added(before, list));
    } catch (err) {
      setError(response413(err) ?? errorMessage(err));
    } finally {
      setBusy(null);
      if (fileInput.current) fileInput.current.value = "";
    }
  };

  const currentList = async () =>
    ((await api.GET("/api/v1/playback/sessions/{id}/subtitles", { params: { path: { id: sessionId } } })).data ?? null) as SubtitleOption[] | null;

  return (
    <div className="space-y-4" dir="auto">
      <div className="flex items-center gap-3">
        <button onClick={onClose} className="text-muted hover:text-ink" aria-label="Back">←</button>
        <h3 className="text-lg font-semibold">Add subtitles</h3>
      </div>

      <div className="rounded-md bg-white/5 p-3">
        <div className="mb-2 text-sm font-semibold">From this device</div>
        <input ref={fileInput} type="file" accept=".srt,.ass,.ssa,.vtt" className="hidden" onChange={(e) => e.target.files?.[0] && upload(e.target.files[0])} />
        <button
          onClick={() => fileInput.current?.click()}
          disabled={busy !== null}
          className="rounded bg-white px-4 py-2 text-sm font-semibold text-black disabled:opacity-50"
        >
          {busy === "upload" ? "Uploading…" : "⬆ Choose a subtitle file…"}
        </button>
        <p className="mt-2 text-xs text-muted">.srt, .ass, .ssa or .vtt, up to 5 MB. Kept on the server for this video; your video files are not changed.</p>
      </div>

      <label className="block text-sm">
        <span className="mb-1 block text-muted">Language</span>
        <select value={language} onChange={(e) => setLanguage(e.target.value)} className="w-full rounded border border-line bg-surface-2 px-3 py-1.5">
          {SUBTITLE_LANGUAGES.map((l) => <option key={l.code} value={l.code}>{l.label}</option>)}
        </select>
      </label>

      <div>
        <div className="mb-2 text-sm font-semibold">{debounced ? "Found in your library" : "Subtitle files near this video"}</div>
        <input
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          placeholder="Search all your folders, e.g. naruto 12 arabic"
          className="mb-2 w-full rounded border border-line bg-surface-2 px-3 py-1.5 text-sm"
          dir="auto"
        />
        {candidates === null ? (
          <p className="text-sm text-muted">Looking…</p>
        ) : candidates.length === 0 ? (
          <p className="text-sm text-muted">{debounced ? "No subtitle files match that search." : "No subtitle files near this video. Search, or upload one."}</p>
        ) : (
          <ul className="max-h-64 space-y-1 overflow-auto">
            {candidates.map((c) => (
              <li key={c.path}>
                <button
                  disabled={busy !== null}
                  onClick={() => attach(c)}
                  className="w-full rounded px-2 py-1.5 text-left text-sm transition hover:bg-white/10 disabled:opacity-50"
                >
                  <span className="block break-all" dir="auto">{busy === c.path ? "Adding… " : "+ "}{c.name}</span>
                  <span className="block break-all text-xs text-muted" dir="auto">
                    {c.nearby ? "Same folder as the video" : c.folder || "Top of the library folder"}
                    {c.language ? ` · ${c.language}` : ""}
                  </span>
                </button>
              </li>
            ))}
          </ul>
        )}
      </div>
      {error && <p className="rounded bg-accent/20 px-3 py-2 text-sm">{error}</p>}
    </div>
  );
}

function response413(err: unknown): string | null {
  return err instanceof ApiError && err.status === 413 ? "That file is too large: subtitle files can be up to 5 MB." : null;
}
