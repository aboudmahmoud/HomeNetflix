import { useRef, useState, type ReactNode } from "react";
import { Link } from "react-router";
import type { ItemCard } from "../api/types";
import { formatDuration } from "../lib/format";

/** Frame-grab thumbnail with a graceful fallback (title on a gradient) when no frame can be extracted. */
export function Thumb({ src, title, width = 640, className = "" }: { src: string; title: string; width?: number; className?: string }) {
  const [failed, setFailed] = useState(false);
  if (failed) {
    return (
      <div className={`flex items-center justify-center bg-gradient-to-br from-surface-2 to-black p-3 text-center ${className}`}>
        <span className="text-sm font-semibold text-muted">{title}</span>
      </div>
    );
  }
  return (
    <img
      src={`${src}?w=${width}`}
      alt=""
      loading="lazy"
      decoding="async"
      onError={() => setFailed(true)}
      className={`object-cover ${className}`}
    />
  );
}

export function Badge({ children }: { children: ReactNode }) {
  return (
    <span className="rounded border border-white/30 px-1.5 py-px text-[11px] font-semibold tracking-wide text-ink/90">
      {children}
    </span>
  );
}

function cardMeta(item: ItemCard): string {
  const parts: string[] = [];
  if (item.year) parts.push(String(item.year));
  if (item.type === "SHOW" && item.episodeCount) parts.push(`${item.episodeCount} episode${item.episodeCount === 1 ? "" : "s"}`);
  if (item.type === "MOVIE" && item.durationMs) parts.push(formatDuration(item.durationMs));
  return parts.join(" · ");
}

export function TitleCard({ item, className = "" }: { item: ItemCard; className?: string }) {
  // "Continue Watching" cards (they carry progress) start playback directly, like Netflix.
  const resumable = item.progress !== null || item.type === "EPISODE";
  return (
    <Link to={resumable ? `/watch/${item.id}` : `/title/${item.id}`} className={`group block ${className}`}>
      <div className="relative aspect-video overflow-hidden rounded-md bg-surface ring-1 ring-white/5 transition duration-200 group-hover:scale-[1.04] group-hover:ring-white/40">
        <Thumb src={item.thumbnailUrl} title={item.title} width={640} className="h-full w-full" />
        {item.resolution && item.resolution !== "SD" && (
          <span className="absolute right-1.5 top-1.5 rounded bg-black/70 px-1.5 py-px text-[10px] font-bold">{item.resolution}</span>
        )}
        {resumable && (
          <span className="absolute inset-0 flex items-center justify-center bg-black/30 text-3xl opacity-0 transition group-hover:opacity-100">▶</span>
        )}
        {item.progress !== null && <ProgressBar fraction={item.progress} className="absolute inset-x-2 bottom-2" />}
      </div>
      <div className="mt-2 px-0.5">
        <div className="truncate text-sm font-medium text-ink">{item.title}</div>
        <div className="truncate text-xs text-muted">{item.subtitle ?? cardMeta(item)}</div>
      </div>
    </Link>
  );
}

export function Row({ title, items, to }: { title: string; items: ItemCard[]; to?: string }) {
  const scroller = useRef<HTMLDivElement>(null);
  const scroll = (direction: 1 | -1) =>
    scroller.current?.scrollBy({ left: direction * scroller.current.clientWidth * 0.85, behavior: "smooth" });
  return (
    <section className="group/row relative mb-8">
      <div className="mb-2 flex items-baseline gap-3 px-4 md:px-12">
        <h2 className="text-lg font-semibold md:text-xl">{title}</h2>
        {to && (
          <Link to={to} className="text-xs font-medium text-muted opacity-0 transition group-hover/row:opacity-100 hover:text-ink">
            Explore all ›
          </Link>
        )}
      </div>
      <div className="relative">
        <button
          aria-label="Scroll left"
          onClick={() => scroll(-1)}
          className="absolute left-0 top-0 z-10 hidden h-[calc(100%-2.75rem)] w-10 items-center justify-center bg-black/50 text-3xl opacity-0 transition group-hover/row:opacity-100 md:flex"
        >
          ‹
        </button>
        <div ref={scroller} className="no-scrollbar flex gap-2 overflow-x-auto scroll-smooth px-4 pb-2 md:gap-3 md:px-12">
          {items.map((item) => (
            <TitleCard key={item.id} item={item} className="w-[44vw] shrink-0 sm:w-[30vw] md:w-[23vw] lg:w-[18vw] xl:w-[15.5vw]" />
          ))}
        </div>
        <button
          aria-label="Scroll right"
          onClick={() => scroll(1)}
          className="absolute right-0 top-0 z-10 hidden h-[calc(100%-2.75rem)] w-10 items-center justify-center bg-black/50 text-3xl opacity-0 transition group-hover/row:opacity-100 md:flex"
        >
          ›
        </button>
      </div>
    </section>
  );
}

export function Hero({ item }: { item: ItemCard }) {
  return (
    <section className="relative h-[56vw] max-h-[78vh] min-h-[320px] w-full overflow-hidden">
      <Thumb src={item.thumbnailUrl} title="" width={1280} className="absolute inset-0 h-full w-full" />
      <div className="absolute inset-0 bg-gradient-to-r from-bg via-bg/60 to-transparent" />
      <div className="absolute inset-0 bg-gradient-to-t from-bg via-transparent to-bg/40" />
      {/* Kept above the rows below, which are pulled up over the picture by 8vw (see HomePage). */}
      <div className="absolute bottom-[max(18%,calc(8vw+2.5rem))] left-4 right-4 max-w-xl md:left-12">
        <div className="mb-2 text-xs font-semibold uppercase tracking-[0.3em] text-accent">
          {item.type === "SHOW" ? "Series" : "Film"} · Recently added
        </div>
        <h1 className="text-4xl font-extrabold leading-tight drop-shadow md:text-6xl">{item.title}</h1>
        <div className="mt-3 flex items-center gap-2 text-sm text-ink/80">
          {item.year && <span>{item.year}</span>}
          {item.resolution && <Badge>{item.resolution}</Badge>}
          {item.type === "SHOW" && item.seasonCount ? (
            <span>
              {item.seasonCount} season{item.seasonCount === 1 ? "" : "s"}
            </span>
          ) : null}
          {item.type === "MOVIE" && item.durationMs ? <span>{formatDuration(item.durationMs)}</span> : null}
        </div>
        <div className="mt-6 flex gap-3">
          <PlayButton to={`/watch/${item.id}`} />
          <Link
            to={`/title/${item.id}`}
            className="rounded-md bg-white/20 px-6 py-2.5 font-semibold backdrop-blur transition hover:bg-white/30"
          >
            ⓘ More info
          </Link>
        </div>
      </div>
    </section>
  );
}

export function PlayButton({ to, label = "Play" }: { to: string; label?: string }) {
  return (
    <Link to={to} className="flex items-center gap-2 rounded-md bg-white px-6 py-2.5 font-semibold text-black transition hover:bg-white/80">
      ▶ {label}
    </Link>
  );
}

export function ProgressBar({ fraction, className = "" }: { fraction: number; className?: string }) {
  return (
    <div className={`h-1 overflow-hidden rounded bg-white/25 ${className}`}>
      <div className="h-full bg-accent" style={{ width: `${Math.min(100, Math.max(2, fraction * 100))}%` }} />
    </div>
  );
}

export function Spinner({ label = "Loading" }: { label?: string }) {
  return (
    <div className="flex items-center justify-center py-24 text-muted" role="status">
      <span className="mr-3 inline-block h-5 w-5 animate-spin rounded-full border-2 border-muted border-t-transparent" />
      {label}…
    </div>
  );
}

export function EmptyState({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className="mx-auto max-w-lg px-6 py-24 text-center">
      <h2 className="text-2xl font-bold">{title}</h2>
      <div className="mt-3 text-muted">{children}</div>
    </div>
  );
}

export function ErrorBox({ message }: { message: string }) {
  return <div className="rounded-md border border-accent/40 bg-accent/10 px-4 py-3 text-sm text-ink">{message}</div>;
}

export function Field({ label, children }: { label: string; children: ReactNode }) {
  return (
    <label className="block">
      <span className="mb-1.5 block text-sm text-muted">{label}</span>
      {children}
    </label>
  );
}

export const inputClass =
  "w-full rounded-md border border-line bg-surface-2 px-3.5 py-2.5 text-ink placeholder:text-muted/60 outline-none transition focus:border-white/60";

export const primaryButton =
  "rounded-md bg-accent px-5 py-2.5 font-semibold text-white transition hover:bg-accent-hover disabled:cursor-not-allowed disabled:opacity-50";

export const secondaryButton =
  "rounded-md border border-line bg-surface-2 px-4 py-2 text-sm font-medium transition hover:border-white/50 disabled:opacity-50";
