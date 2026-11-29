import { useEffect, useState, type FormEvent } from "react";
import { useSearchParams } from "react-router";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, errorMessage } from "../api/client";
import { fetchDrives, fetchFolder, fetchScanIssues, keys, useLibraries, useScanJobs } from "../api/queries";
import type { ContentType, Library, ScanJob } from "../api/types";
import { ErrorBox, Field, Spinner, inputClass, primaryButton, secondaryButton } from "../components/ui";
import { formatBytes } from "../lib/format";

const CONTENT_TYPES: { value: ContentType; label: string; hint: string }[] = [
  { value: "MOVIES", label: "Movies", hint: "One film per file or folder, e.g. Inception (2010)" },
  { value: "SHOWS", label: "TV Shows", hint: "Show / Season 01 / Show.S01E01.mkv" },
  { value: "ANIME", label: "Anime", hint: "Fansub naming like [Group] Title - 01 works too" },
  { value: "MIXED", label: "Mixed", hint: "Movies and shows together; decided per file" },
];

function Shell({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <div className="mx-auto max-w-5xl px-4 pb-20 pt-28 md:pt-24">
      <h1 className="mb-8 text-3xl font-bold">{title}</h1>
      {children}
    </div>
  );
}

// ------------------------------------------------------------------ libraries

export function LibrariesPage() {
  const libraries = useLibraries();
  const jobs = useScanJobs();
  const [params] = useSearchParams();
  const [adding, setAdding] = useState(params.get("add") === "1");
  const queryClient = useQueryClient();

  // When a scan finishes, refresh libraries and every browse query so new titles appear immediately.
  const running = jobs.data?.some((j) => j.status === "QUEUED" || j.status === "RUNNING") ?? false;
  const [wasRunning, setWasRunning] = useState(false);
  useEffect(() => {
    if (wasRunning && !running) {
      queryClient.invalidateQueries({ queryKey: keys.libraries });
      queryClient.invalidateQueries({ queryKey: keys.home });
      queryClient.invalidateQueries({ queryKey: ["items"] });
    }
    setWasRunning(running);
  }, [running, wasRunning, queryClient]);

  return (
    <Shell title="Libraries">
      <p className="-mt-4 mb-6 text-muted">Pick the folders on this PC where your movies and series are. Nexus scans them and adds what it finds to Home.</p>
      {libraries.isLoading ? (
        <Spinner />
      ) : libraries.error ? (
        <ErrorBox message={errorMessage(libraries.error)} />
      ) : (
        <div className="space-y-4">
          {libraries.data?.map((lib) => (
            <LibraryCard key={lib.id} library={lib} job={jobs.data?.find((j) => j.libraryId === lib.id)} />
          ))}
          {(libraries.data?.length ?? 0) === 0 && !adding && (
            <p className="text-muted">No folders added yet.</p>
          )}
        </div>
      )}
      {!libraries.error && <div className="mt-6">
        {adding ? (
          <CreateLibrary onDone={() => setAdding(false)} />
        ) : (
          <button className={primaryButton} onClick={() => setAdding(true)}>
            + Add library
          </button>
        )}
      </div>}
    </Shell>
  );
}

function LibraryCard({ library, job }: { library: Library; job?: ScanJob }) {
  const queryClient = useQueryClient();
  const [picking, setPicking] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const refresh = () => {
    queryClient.invalidateQueries({ queryKey: keys.libraries });
    queryClient.invalidateQueries({ queryKey: keys.scanJobs });
  };
  const scan = useMutation({
    mutationFn: () => api.POST("/api/v1/admin/libraries/{id}/scan", { params: { path: { id: library.id } } }),
    onSuccess: refresh,
    onError: (e) => setError(errorMessage(e)),
  });
  const remove = useMutation({
    mutationFn: () => api.DELETE("/api/v1/admin/libraries/{id}", { params: { path: { id: library.id } } }),
    onSuccess: () => {
      refresh();
      queryClient.invalidateQueries({ queryKey: keys.home });
      queryClient.invalidateQueries({ queryKey: ["items"] });
    },
    onError: (e) => setError(errorMessage(e)),
  });
  const addFolder = async (path: string) => {
    setError(null);
    try {
      await api.POST("/api/v1/admin/libraries/{id}/folders", { params: { path: { id: library.id } }, body: { path } });
      setPicking(false);
      await api.POST("/api/v1/admin/libraries/{id}/scan", { params: { path: { id: library.id } } });
      refresh();
    } catch (e) {
      setError(errorMessage(e));
    }
  };
  const removeFolder = async (folderId: number) => {
    setError(null);
    try {
      await api.DELETE("/api/v1/admin/libraries/{id}/folders/{folderId}", { params: { path: { id: library.id, folderId } } });
      refresh();
    } catch (e) {
      setError(errorMessage(e));
    }
  };
  const active = job && (job.status === "QUEUED" || job.status === "RUNNING");

  return (
    <div className="rounded-lg border border-line bg-surface p-5">
      <div className="flex flex-wrap items-center gap-3">
        <h2 className="text-xl font-semibold">{library.name}</h2>
        <span className="rounded bg-white/10 px-2 py-0.5 text-xs uppercase tracking-wider text-muted">
          {CONTENT_TYPES.find((c) => c.value === library.contentType)?.label}
        </span>
        <div className="ml-auto flex gap-2">
          <button className={secondaryButton} disabled={!!active || scan.isPending} onClick={() => scan.mutate()}>
            {active ? "Scanning…" : "Scan now"}
          </button>
          <button
            className={secondaryButton}
            onClick={() => {
              if (confirm(`Remove “${library.name}” from Nexus? Your files on disk are not touched.`)) remove.mutate();
            }}
          >
            Remove
          </button>
        </div>
      </div>
      <ul className="mt-4 space-y-2">
        {library.folders.map((f) => (
          <li key={f.id} className="flex items-center gap-3 rounded-md bg-surface-2 px-3 py-2 text-sm">
            <span className={`h-2 w-2 shrink-0 rounded-full ${f.available ? "bg-emerald-500" : "bg-amber-500"}`} title={f.available ? "Reachable" : "Not reachable at last scan"} />
            <span className="min-w-0 flex-1 truncate font-mono text-xs">{f.path}</span>
            {!f.available && <span className="text-xs text-amber-400">offline — nothing removed</span>}
            <button
              className="text-xs text-muted hover:text-ink"
              onClick={() => confirm(`Stop using ${f.path}? Files on disk are not touched.`) && removeFolder(f.id)}
            >
              Remove
            </button>
          </li>
        ))}
      </ul>
      {picking ? (
        <div className="mt-3">
          <FolderPicker onPick={addFolder} onCancel={() => setPicking(false)} />
        </div>
      ) : (
        <button className="mt-3 text-sm text-muted hover:text-ink" onClick={() => setPicking(true)}>
          + Add folder
        </button>
      )}
      {job && <ScanStatus job={job} />}
      {error && <div className="mt-3"><ErrorBox message={error} /></div>}
    </div>
  );
}

function ScanStatus({ job }: { job: ScanJob }) {
  const [showIssues, setShowIssues] = useState(false);
  const issues = useQuery({ queryKey: ["scan-issues", job.id], queryFn: () => fetchScanIssues(job.id), enabled: showIssues });
  const active = job.status === "QUEUED" || job.status === "RUNNING";
  const percent = job.filesTotal > 0 ? Math.round((job.filesDone / job.filesTotal) * 100) : null;
  const phase = { WALKING: "Finding files", PROBING: "Analysing files", IDENTIFYING: "Identifying titles" }[job.phase ?? ""] ?? "Queued";

  return (
    <div className="mt-4 border-t border-line pt-4 text-sm">
      {active ? (
        <>
          <div className="flex justify-between text-muted">
            <span>{phase}…</span>
            <span>{job.filesTotal > 0 ? `${job.filesDone} / ${job.filesTotal}` : job.filesDone > 0 ? `${job.filesDone} found` : ""}</span>
          </div>
          <div className="mt-2 h-1.5 overflow-hidden rounded bg-surface-2">
            <div
              className={`h-full bg-accent transition-all ${percent === null ? "w-1/3 animate-pulse" : ""}`}
              style={percent === null ? undefined : { width: `${percent}%` }}
            />
          </div>
        </>
      ) : (
        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-muted">
          <span className={job.status === "COMPLETED" ? "text-emerald-400" : "text-amber-400"}>
            Last scan {job.status.toLowerCase()}
          </span>
          <span>{job.filesAdded} added</span>
          <span>{job.filesUpdated} updated</span>
          <span>{job.filesRemoved} missing</span>
          {job.finishedAt && <span>{new Date(job.finishedAt).toLocaleString()}</span>}
          {job.errorCount > 0 && (
            <button className="text-amber-400 underline" onClick={() => setShowIssues((s) => !s)}>
              {job.errorCount} problem{job.errorCount === 1 ? "" : "s"}
            </button>
          )}
        </div>
      )}
      {showIssues && (
        <ul className="mt-3 max-h-60 space-y-1 overflow-auto rounded bg-black/40 p-3 font-mono text-xs">
          {issues.data?.map((i) => (
            <li key={i.id}>
              <span className={i.severity === "ERROR" ? "text-accent" : "text-amber-400"}>{i.severity}</span> {i.relativePath && <span className="text-muted">{i.relativePath}: </span>}
              {i.message}
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}

function CreateLibrary({ onDone }: { onDone: () => void }) {
  const queryClient = useQueryClient();
  const [name, setName] = useState("");
  const [contentType, setContentType] = useState<ContentType>("MOVIES");
  const [folders, setFolders] = useState<string[]>([]);
  const [picking, setPicking] = useState(true);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    if (folders.length === 0) {
      setError("Choose at least one folder.");
      return;
    }
    setBusy(true);
    setError(null);
    try {
      await api.POST("/api/v1/admin/libraries", {
        body: { name: name || CONTENT_TYPES.find((c) => c.value === contentType)!.label, contentType, folders },
      });
      queryClient.invalidateQueries({ queryKey: keys.libraries });
      queryClient.invalidateQueries({ queryKey: keys.scanJobs });
      onDone();
    } catch (err) {
      setError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={submit} className="space-y-5 rounded-lg border border-line bg-surface p-5">
      <h2 className="text-xl font-semibold">New library</h2>
      <div>
        <span className="mb-1.5 block text-sm text-muted">What's in it?</span>
        <div className="grid gap-2 sm:grid-cols-2">
          {CONTENT_TYPES.map((c) => (
            <button
              type="button"
              key={c.value}
              onClick={() => setContentType(c.value)}
              className={`rounded-md border p-3 text-left transition ${contentType === c.value ? "border-accent bg-accent/10" : "border-line bg-surface-2 hover:border-white/40"}`}
            >
              <div className="font-semibold">{c.label}</div>
              <div className="text-xs text-muted">{c.hint}</div>
            </button>
          ))}
        </div>
      </div>
      <Field label="Name">
        <input className={inputClass} value={name} onChange={(e) => setName(e.target.value)} placeholder={CONTENT_TYPES.find((c) => c.value === contentType)?.label} maxLength={64} />
      </Field>
      <div>
        <span className="mb-1.5 block text-sm text-muted">Folders</span>
        {folders.length > 0 && (
          <ul className="mb-2 space-y-1">
            {folders.map((f) => (
              <li key={f} className="flex items-center justify-between rounded-md bg-surface-2 px-3 py-2 font-mono text-xs">
                {f}
                <button type="button" className="text-muted hover:text-ink" onClick={() => setFolders(folders.filter((x) => x !== f))}>
                  ✕
                </button>
              </li>
            ))}
          </ul>
        )}
        {picking ? (
          <FolderPicker
            onPick={(p) => {
              setFolders((current) => (current.includes(p) ? current : [...current, p]));
              setPicking(false);
            }}
            onCancel={() => setPicking(false)}
          />
        ) : (
          <button type="button" className="text-sm text-muted hover:text-ink" onClick={() => setPicking(true)}>
            + Add another folder
          </button>
        )}
      </div>
      {error && <ErrorBox message={error} />}
      <div className="flex gap-3">
        <button className={primaryButton} disabled={busy || folders.length === 0}>
          {busy ? "Creating…" : "Create and scan"}
        </button>
        <button type="button" className={secondaryButton} onClick={onDone}>
          Cancel
        </button>
      </div>
    </form>
  );
}

/** Browses the server PC's drives and folders (directories only). */
function FolderPicker({ onPick, onCancel }: { onPick: (path: string) => void; onCancel: () => void }) {
  const [path, setPath] = useState<string | null>(null);
  const [typed, setTyped] = useState("");
  const drives = useQuery({ queryKey: ["drives"], queryFn: fetchDrives });
  const folder = useQuery({ queryKey: ["folder", path], queryFn: () => fetchFolder(path!), enabled: path !== null });

  return (
    <div className="rounded-md border border-line bg-black/30">
      <div className="flex items-center gap-2 border-b border-line p-2">
        <button type="button" className="px-2 text-sm text-muted hover:text-ink disabled:opacity-30" disabled={path === null} onClick={() => setPath(folder.data?.parent ?? null)}>
          ‹ Up
        </button>
        <input
          className="flex-1 rounded bg-surface-2 px-2 py-1 font-mono text-xs outline-none"
          value={typed || path || ""}
          placeholder="This PC"
          onChange={(e) => setTyped(e.target.value)}
          onKeyDown={(e) => {
            if (e.key === "Enter") {
              e.preventDefault();
              setPath(typed);
              setTyped("");
            }
          }}
          aria-label="Folder path"
        />
      </div>
      <div className="max-h-72 overflow-auto p-1">
        {path === null ? (
          drives.data?.map((d) => (
            <button type="button" key={d.path} onClick={() => setPath(d.path)} className="flex w-full items-center gap-3 rounded px-3 py-2 text-left text-sm hover:bg-surface-2">
              <span>💽</span>
              <span className="font-medium">{d.path}</span>
              {d.totalBytes ? <span className="ml-auto text-xs text-muted">{formatBytes(d.freeBytes)} free of {formatBytes(d.totalBytes)}</span> : null}
            </button>
          ))
        ) : folder.isLoading ? (
          <Spinner />
        ) : folder.error ? (
          <div className="p-3"><ErrorBox message={errorMessage(folder.error)} /></div>
        ) : folder.data?.directories.length === 0 ? (
          <p className="p-3 text-sm text-muted">No sub-folders.</p>
        ) : (
          folder.data?.directories.map((d) => (
            <button type="button" key={d.path} onClick={() => setPath(d.path)} className="flex w-full items-center gap-3 rounded px-3 py-1.5 text-left text-sm hover:bg-surface-2">
              <span>📁</span> {d.name}
            </button>
          ))
        )}
      </div>
      <div className="flex items-center gap-3 border-t border-line p-2">
        <span className="min-w-0 flex-1 truncate text-xs text-muted">{path ? `Selected: ${path}` : "Pick a drive, then the folder that holds your media"}</span>
        <button type="button" className={secondaryButton} onClick={onCancel}>Cancel</button>
        <button type="button" className={primaryButton} disabled={!path || path.length <= 3} onClick={() => path && onPick(path)}>
          Use this folder
        </button>
      </div>
    </div>
  );
}

