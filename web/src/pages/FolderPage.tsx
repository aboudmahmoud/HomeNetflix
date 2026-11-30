import { Link, useSearchParams } from "react-router";
import { useFolder } from "../api/queries";
import type { FileEntry, FolderEntry, FolderKind } from "../api/types";
import { errorMessage } from "../api/client";
import { EmptyState, ErrorBox, ProgressBar, Spinner, Thumb } from "../components/ui";
import { formatDuration } from "../lib/format";

function folderLink(entry: { rootId: number; path: string }): string {
  return `?root=${entry.rootId}&path=${encodeURIComponent(entry.path)}`;
}

function FolderIcon() {
  return (
    <svg viewBox="0 0 24 24" className="h-3.5 w-3.5 fill-current" aria-hidden>
      <path d="M10 4H4a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-8l-2-2z" />
    </svg>
  );
}

function FolderCard({ folder }: { folder: FolderEntry }) {
  const done = folder.fileCount > 0 && folder.watchedCount === folder.fileCount;
  return (
    <Link to={folderLink(folder)} className="group block">
      <div className="relative aspect-video overflow-hidden rounded-md bg-surface ring-1 ring-white/5 transition duration-200 group-hover:scale-[1.04] group-hover:ring-white/40">
        <Thumb src={folder.thumbnailUrl} title={folder.name} width={640} className="h-full w-full opacity-70" />
        <span className="absolute inset-0 bg-gradient-to-t from-black/80 via-black/10 to-transparent" />
        <span className="absolute left-2 top-2 flex items-center gap-1 rounded bg-black/70 px-1.5 py-0.5 text-xs font-semibold">
          <FolderIcon /> {folder.fileCount}
        </span>
        {folder.watchedCount > 0 && (
          <ProgressBar fraction={folder.watchedCount / folder.fileCount} className="absolute inset-x-2 bottom-2" />
        )}
      </div>
      <div className="mt-2 px-0.5">
        <div className="truncate text-sm font-medium text-ink" dir="auto" title={folder.name}>{folder.name}</div>
        <div className="truncate text-xs text-muted">
          {folder.fileCount} file{folder.fileCount === 1 ? "" : "s"}
          {done ? " · watched" : folder.watchedCount > 0 ? ` · ${folder.watchedCount} watched` : ""}
        </div>
      </div>
    </Link>
  );
}

function FileRow({ file, index }: { file: FileEntry; index: number }) {
  const fraction = file.durationMs && file.positionMs > 0 ? file.positionMs / file.durationMs : null;
  return (
    <li>
      <Link to={`/watch/${file.itemId}?file=${file.fileId}`} className="group flex items-center gap-4 p-3 transition hover:bg-surface md:p-4">
        <span className="hidden w-8 shrink-0 text-center text-xl text-muted md:block">{index + 1}</span>
        <div className="relative aspect-video w-32 shrink-0 overflow-hidden rounded md:w-40">
          <Thumb src={file.thumbnailUrl} title="" width={320} className="h-full w-full" />
          <span className="absolute inset-0 flex items-center justify-center bg-black/30 text-2xl opacity-0 transition group-hover:opacity-100">▶</span>
          {fraction !== null && !file.played && <ProgressBar fraction={fraction} className="absolute inset-x-1.5 bottom-1.5" />}
        </div>
        <div className="min-w-0 flex-1">
          <div className="truncate font-medium" dir="auto" title={file.name}>{file.name}</div>
          <div className="truncate text-sm text-muted">
            {file.subtitle}
            {file.played && " · watched"}
          </div>
        </div>
        <span className="hidden shrink-0 text-sm text-muted sm:block">
          {file.resolution && file.resolution !== "SD" ? `${file.resolution} · ` : ""}
          {formatDuration(file.durationMs)}
        </span>
      </Link>
    </li>
  );
}

/** Movies / TV Shows / Anime: folders exactly as on disk, each holding its episodes and sub-folders in file-manager order. */
export function FolderPage({ title, kind }: { title: string; kind: FolderKind }) {
  const [params] = useSearchParams();
  const rootParam = params.get("root");
  const root = rootParam === null ? undefined : Number(rootParam);
  const path = root === undefined ? undefined : (params.get("path") ?? "");
  const listing = useFolder(kind, root, path);
  const data = listing.data;
  const crumbs = data?.breadcrumbs ?? [];

  return (
    <div className="px-4 pb-16 pt-28 md:px-12 md:pt-24">
      <nav className="mb-6 flex flex-wrap items-center gap-x-2 gap-y-1 text-3xl font-bold" aria-label="Folder">
        {crumbs.length === 0 ? (
          <h1>{title}</h1>
        ) : (
          <>
            <Link to="?" className="text-muted hover:text-ink">{title}</Link>
            {crumbs.map((c, i) => (
              <span key={c.path} className="flex items-center gap-2">
                <span className="text-muted">›</span>
                {i === crumbs.length - 1 ? (
                  <h1 dir="auto">{c.name}</h1>
                ) : (
                  <Link to={folderLink(c)} className="text-muted hover:text-ink" dir="auto">{c.name}</Link>
                )}
              </span>
            ))}
          </>
        )}
      </nav>
      {listing.isLoading ? (
        <Spinner />
      ) : listing.error ? (
        <ErrorBox message={errorMessage(listing.error)} />
      ) : !data || (data.folders.length === 0 && data.files.length === 0) ? (
        <EmptyState title={root === undefined ? `No ${title.toLowerCase()} yet` : "This folder is empty"}>
          {root === undefined && (
            <>
              Add your {title.toLowerCase()} folder as a library and Nexus will show it here, folder by folder.
              <div className="mt-6">
                <Link to="/libraries?add=1" className="rounded-md bg-accent px-5 py-2.5 font-semibold text-white">
                  Add media folders
                </Link>
              </div>
            </>
          )}
        </EmptyState>
      ) : (
        <>
          {data.folders.length > 0 && (
            <div className="mb-10 grid grid-cols-2 gap-x-3 gap-y-6 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5 xl:grid-cols-6">
              {data.folders.map((f) => (
                <FolderCard key={`${f.rootId}:${f.path}`} folder={f} />
              ))}
            </div>
          )}
          {data.files.length > 0 && (
            <ol className="divide-y divide-line overflow-hidden rounded-md border border-line">
              {data.files.map((f, i) => (
                <FileRow key={f.fileId} file={f} index={i} />
              ))}
            </ol>
          )}
        </>
      )}
    </div>
  );
}
