import { useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { api, data, errorMessage } from "../api/client";
import type { FolderKind } from "../api/types";

export const KIND_LABELS: Record<FolderKind, string> = { MOVIES: "Movies", SHOWS: "TV Shows", ANIME: "Anime" };
export const KIND_PATHS: Record<FolderKind, string> = { MOVIES: "/movies", SHOWS: "/shows", ANIME: "/anime" };

/** What to move: a folder (library folder id + path) or a single file. */
export type MoveTarget = { root: number; path: string } | { fileId: number };

export type Moved = { name: string; kind: FolderKind | null };

/**
 * "⋯" button that moves a folder (with everything in it) or one file to another tab, or undoes a move. Clicks
 * inside never reach the card's link.
 */
export function MoveMenu({
  target,
  name,
  current,
  moved,
  onMoved,
  className = "",
}: {
  target: MoveTarget;
  name: string;
  current: FolderKind;
  moved: boolean;
  onMoved: (result: Moved) => void;
  className?: string;
}) {
  const [open, setOpen] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const box = useRef<HTMLDivElement>(null);
  const queryClient = useQueryClient();

  useEffect(() => {
    if (!open) return;
    const close = (e: MouseEvent) => {
      if (box.current && !box.current.contains(e.target as Node)) setOpen(false);
    };
    const esc = (e: KeyboardEvent) => e.key === "Escape" && setOpen(false);
    document.addEventListener("mousedown", close);
    document.addEventListener("keydown", esc);
    return () => {
      document.removeEventListener("mousedown", close);
      document.removeEventListener("keydown", esc);
    };
  }, [open]);

  async function move(kind: FolderKind | null) {
    setBusy(true);
    setError(null);
    try {
      await data(api.PUT("/api/v1/folders/category", { body: { ...target, kind: kind ?? undefined } }));
      setOpen(false);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["folders"] }),
        queryClient.invalidateQueries({ queryKey: ["home"] }),
        queryClient.invalidateQueries({ queryKey: ["items"] }),
        queryClient.invalidateQueries({ queryKey: ["item"] }),
      ]);
      onMoved({ name, kind });
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  }

  const stop = (e: React.SyntheticEvent) => {
    e.preventDefault();
    e.stopPropagation();
  };

  return (
    <div ref={box} className={`${className.includes("absolute") ? "" : "relative "}${className}`} onClick={stop}>
      <button
        type="button"
        aria-label={`Move “${name}” to another section`}
        title="Move to another section"
        aria-haspopup="menu"
        aria-expanded={open}
        onClick={() => setOpen((o) => !o)}
        className="flex h-8 w-8 items-center justify-center rounded-full bg-black/70 text-lg leading-none text-white ring-1 ring-white/20 hover:bg-black"
      >
        ⋯
      </button>
      {open && (
        <div role="menu" className="absolute right-0 z-30 mt-1 w-56 rounded-md border border-line bg-[#141418] py-1 text-sm shadow-xl">
          <div className="px-3 py-1.5 text-xs text-muted">Move to</div>
          {(Object.keys(KIND_LABELS) as FolderKind[])
            .filter((k) => k !== current)
            .map((k) => (
              <button
                key={k}
                type="button"
                role="menuitem"
                disabled={busy}
                onClick={() => move(k)}
                className="block w-full px-3 py-2 text-left hover:bg-white/10 disabled:opacity-50"
              >
                {KIND_LABELS[k]}
              </button>
            ))}
          {moved && (
            <button
              type="button"
              role="menuitem"
              disabled={busy}
              onClick={() => move(null)}
              className="block w-full border-t border-line px-3 py-2 text-left hover:bg-white/10 disabled:opacity-50"
            >
              Undo move (back to its library's section)
            </button>
          )}
          {busy && <div className="px-3 py-1.5 text-xs text-muted">Moving…</div>}
          {error && <div className="px-3 py-1.5 text-xs text-red-300">{error}</div>}
        </div>
      )}
    </div>
  );
}
