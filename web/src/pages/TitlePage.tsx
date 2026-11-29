import { useState } from "react";
import { Link, useParams } from "react-router";
import { useQueryClient } from "@tanstack/react-query";
import { useEpisodes, useItem, useSeasons } from "../api/queries";
import type { FileDetail, ItemDetail, StreamView } from "../api/types";
import { Badge, ErrorBox, PlayButton, ProgressBar, Spinner, Thumb } from "../components/ui";
import { channelsLabel, codecName, episodeCode, formatBytes, formatDuration, languageName } from "../lib/format";
import { api, errorMessage } from "../api/client";

export function TitlePage() {
  const id = Number(useParams().id);
  const item = useItem(id);
  if (item.isLoading) return <Spinner />;
  if (item.error || !item.data) return <div className="p-24"><ErrorBox message={errorMessage(item.error)} /></div>;
  const detail = item.data;
  const file = detail.files[0];

  return (
    <div className="pb-20">
      <section className="relative h-[48vw] max-h-[70vh] min-h-[300px] overflow-hidden">
        <Thumb src={detail.thumbnailUrl} title="" width={1280} className="absolute inset-0 h-full w-full" />
        <div className="absolute inset-0 bg-gradient-to-r from-bg via-bg/70 to-transparent" />
        <div className="absolute inset-0 bg-gradient-to-t from-bg via-transparent to-transparent" />
        <div className="absolute bottom-10 left-4 max-w-2xl md:left-12">
          {detail.type === "EPISODE" && detail.showId && (
            <Link to={`/title/${detail.showId}`} className="text-sm font-semibold text-muted hover:text-ink">
              ‹ {detail.showTitle}
            </Link>
          )}
          <h1 className="mt-1 text-4xl font-extrabold md:text-6xl">{detail.title}</h1>
          <Meta detail={detail} file={file} />
          <PlayActions detail={detail} />
          {detail.overview ? (
            <p className="mt-5 max-w-xl text-ink/85">{detail.overview}</p>
          ) : (
            <p className="mt-5 max-w-xl text-sm text-muted">
              Synopsis, cast and artwork appear once online metadata (TMDB) is connected — a later milestone.
            </p>
          )}
        </div>
      </section>

      <div className="px-4 md:px-12">
        {detail.type === "SHOW" && <Episodes showId={detail.id} />}
        {detail.files.length > 0 && <TechnicalDetails files={detail.files} />}
      </div>
    </div>
  );
}

function PlayActions({ detail }: { detail: ItemDetail }) {
  const queryClient = useQueryClient();
  const [busy, setBusy] = useState(false);
  const progress = detail.progress as ItemDetail["progress"] | null;
  const nextUp = detail.nextUp as ItemDetail["nextUp"] | null;

  const toggleWatched = async (watched: boolean) => {
    setBusy(true);
    try {
      if (watched) await api.POST("/api/v1/me/played/{itemId}", { params: { path: { itemId: detail.id } } });
      else await api.DELETE("/api/v1/me/played/{itemId}", { params: { path: { itemId: detail.id } } });
      await queryClient.invalidateQueries({ queryKey: ["item"] });
      await queryClient.invalidateQueries({ queryKey: ["episodes"] });
      await queryClient.invalidateQueries({ queryKey: ["home"] });
    } finally {
      setBusy(false);
    }
  };

  let play: React.ReactNode;
  if (detail.type === "SHOW" && nextUp) {
    const code = episodeCode(nextUp.seasonNumber, nextUp.episodeNumber);
    play = <PlayButton to={`/watch/${nextUp.id}`} label={nextUp.positionMs > 0 ? `Resume ${code}` : `Play ${code}`} />;
  } else if (progress && progress.positionMs > 0 && !progress.played) {
    play = (
      <>
        <PlayButton to={`/watch/${detail.id}`} label={`Resume from ${formatDuration(progress.positionMs)}`} />
        <Link to={`/watch/${detail.id}?t=0`} className="rounded-md bg-white/20 px-5 py-2.5 font-semibold backdrop-blur hover:bg-white/30">
          ↺ Start over
        </Link>
      </>
    );
  } else {
    play = <PlayButton to={`/watch/${detail.id}?t=0`} />;
  }
  const watched = Boolean(progress?.played);
  return (
    <div className="mt-6">
      <div className="flex flex-wrap items-center gap-3">
        {play}
        <button
          disabled={busy}
          onClick={() => toggleWatched(detail.type === "SHOW" ? true : !watched)}
          className="rounded-md bg-white/20 px-4 py-2.5 font-semibold backdrop-blur hover:bg-white/30 disabled:opacity-50"
          title={detail.type === "SHOW" ? "Mark every episode as watched" : undefined}
        >
          {watched ? "✓ Watched" : detail.type === "SHOW" ? "Mark all watched" : "Mark as watched"}
        </button>
      </div>
      {progress && progress.positionMs > 0 && !progress.played && progress.durationMs ? (
        <div className="mt-3 flex max-w-sm items-center gap-3 text-xs text-muted">
          <ProgressBar fraction={progress.positionMs / progress.durationMs} className="flex-1" />
          {formatDuration(progress.durationMs - progress.positionMs)} left
        </div>
      ) : null}
    </div>
  );
}

function Meta({ detail, file }: { detail: ItemDetail; file?: FileDetail }) {
  return (
    <div className="mt-3 flex flex-wrap items-center gap-2 text-sm text-ink/80">
      {detail.year && <span>{detail.year}</span>}
      {detail.type === "EPISODE" && detail.seasonNumber != null && <span>{episodeCode(detail.seasonNumber, detail.episodeNumber)}</span>}
      {file?.durationMs ? <span>{formatDuration(file.durationMs)}</span> : null}
      {file?.video.resolution && <Badge>{file.video.resolution}</Badge>}
      {file?.video.hdr && <Badge>{file.video.hdr}</Badge>}
      {detail.type === "SHOW" && <span>{detail.seasons.length} season{detail.seasons.length === 1 ? "" : "s"}</span>}
      <span className="rounded bg-white/10 px-2 py-px text-xs uppercase tracking-wider">{detail.category.toLowerCase()}</span>
    </div>
  );
}

function Episodes({ showId }: { showId: number }) {
  const seasons = useSeasons(showId, true);
  const [selected, setSelected] = useState<number | null>(null);
  const seasonNumber = selected ?? seasons.data?.[0]?.seasonNumber;
  const episodes = useEpisodes(showId, seasonNumber, seasonNumber !== undefined);

  if (seasons.isLoading) return <Spinner />;
  return (
    <section className="mt-4">
      <div className="mb-4 flex items-center gap-4">
        <h2 className="text-2xl font-semibold">Episodes</h2>
        {(seasons.data?.length ?? 0) > 1 && (
          <select
            value={seasonNumber}
            onChange={(e) => setSelected(Number(e.target.value))}
            className="rounded-md border border-line bg-surface-2 px-3 py-1.5 text-sm"
            aria-label="Season"
          >
            {seasons.data?.map((s) => (
              <option key={s.id} value={s.seasonNumber}>
                {s.title} ({s.episodeCount})
              </option>
            ))}
          </select>
        )}
      </div>
      {episodes.isLoading ? (
        <Spinner />
      ) : (
        <ol className="divide-y divide-line overflow-hidden rounded-lg border border-line">
          {episodes.data?.map((e) => (
            <li key={e.id}>
              <Link to={`/watch/${e.id}`} className="group flex items-center gap-4 p-3 transition hover:bg-surface md:p-4">
                <span className="hidden w-8 text-center text-xl text-muted sm:block">{e.episodeNumber ?? "•"}</span>
                <div className="relative aspect-video w-36 shrink-0 overflow-hidden rounded bg-surface md:w-44">
                  <Thumb src={e.thumbnailUrl} title={e.title} width={320} className="h-full w-full" />
                  <span className="absolute inset-0 flex items-center justify-center bg-black/40 text-2xl opacity-0 transition group-hover:opacity-100">▶</span>
                  {e.positionMs > 0 && !e.played && e.durationMs ? (
                    <ProgressBar fraction={e.positionMs / e.durationMs} className="absolute inset-x-1.5 bottom-1.5" />
                  ) : null}
                </div>
                <div className="min-w-0 flex-1">
                  <div className="flex items-baseline justify-between gap-3">
                    <span className="truncate font-medium">
                      {e.title}
                      {e.played && <span className="ml-2 text-xs font-semibold text-emerald-400">✓ Watched</span>}
                    </span>
                    <span className="shrink-0 text-sm text-muted">{formatDuration(e.durationMs)}</span>
                  </div>
                  <div className="mt-1 text-xs text-muted">
                    {episodeCode(e.seasonNumber, e.episodeNumber, e.episodeNumberEnd)}
                    {e.airDate && ` · ${e.airDate}`}
                    {e.resolution && ` · ${e.resolution}`}
                  </div>
                </div>
              </Link>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}

function TechnicalDetails({ files }: { files: FileDetail[] }) {
  return (
    <section className="mt-10">
      <h2 className="mb-4 text-2xl font-semibold">Audio, subtitles and file</h2>
      <div className="space-y-4">
        {files.map((f) => (
          <div key={f.id} className="grid gap-6 rounded-lg border border-line bg-surface p-5 md:grid-cols-3">
            <div>
              <h3 className="mb-2 text-xs font-semibold uppercase tracking-wider text-muted">Video</h3>
              <p>
                {codecName(f.video.codec)} {f.video.width && `· ${f.video.width}×${f.video.height}`}
                {f.video.bitDepth && f.video.bitDepth > 8 ? ` · ${f.video.bitDepth}-bit` : ""}
              </p>
              <p className="mt-1 text-sm text-muted">
                {f.container?.toUpperCase()} · {formatBytes(f.sizeBytes)}
                {f.versionLabel && ` · ${f.versionLabel}`}
              </p>
              <p className="mt-1 break-all text-xs text-muted/70">{f.fileName}</p>
            </div>
            <TrackList title="Audio" tracks={f.audio} render={(a) => `${languageName(a.language)} · ${codecName(a.codec)} ${channelsLabel(a.channels)}`} />
            <TrackList
              title="Subtitles"
              tracks={f.subtitles}
              render={(s) => `${languageName(s.language)} · ${codecName(s.codec)}${s.forced ? " · Forced" : ""}${s.hearingImpaired ? " · SDH" : ""}${s.external ? " · External file" : ""}`}
            />
          </div>
        ))}
      </div>
    </section>
  );
}

function TrackList({ title, tracks, render }: { title: string; tracks: StreamView[]; render: (t: StreamView) => string }) {
  return (
    <div>
      <h3 className="mb-2 text-xs font-semibold uppercase tracking-wider text-muted">{title}</h3>
      {tracks.length === 0 ? (
        <p className="text-sm text-muted">None</p>
      ) : (
        <ul className="space-y-1 text-sm">
          {tracks.map((t) => (
            <li key={t.id}>
              {render(t)}
              {t.title && <span className="text-muted"> — {t.title}</span>}
              {t.isDefault && <span className="ml-1 text-xs text-muted">(default)</span>}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
