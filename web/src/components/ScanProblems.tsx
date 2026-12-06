import { useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { fetchScanIssues } from "../api/queries";
import type { ScanIssue, ScanJob } from "../api/types";

/** Plain-language reason for a scan problem, with what to do about it. */
export function explainIssue(message: string): { reason: string; hint: string } {
  const m = message.toLowerCase();
  if (m.includes("ffprobe could not read") || m.includes("invalid data") || m.includes("ebml header"))
    return { reason: "The file is damaged or didn't finish downloading", hint: "Download it again, then click Scan now." };
  if (m.includes("not readable") || m.includes("access is denied") || m.includes("cannot read file"))
    return { reason: "Windows didn't let Nexus open the file", hint: "Check the file isn't open in another program and that it isn't blocked." };
  if (m.includes("ffprobe") && m.includes("not found"))
    return { reason: "FFmpeg is missing on the server", hint: "Install FFmpeg, restart the server, then click Scan now." };
  if (m.includes("timed out") || m.includes("timeout"))
    return { reason: "Reading the file took too long", hint: "The drive may be slow or asleep. Click Scan now to try again." };
  return { reason: "The file could not be analysed", hint: "Click Scan now to try again. If it keeps failing, the file may be damaged." };
}

function splitPath(path: string | null): { name: string; folder: string } {
  if (!path) return { name: "(library folder)", folder: "" };
  const parts = path.split(/[\\/]/);
  return { name: parts.pop() ?? path, folder: parts.join(" › ") };
}

/** "4 files had problems" — a message that expands to the files, grouped by reason, and collapses again. */
export function ScanProblems({ job }: { job: ScanJob }) {
  const [open, setOpen] = useState(false);
  const issues = useQuery({ queryKey: ["scan-issues", job.id], queryFn: () => fetchScanIssues(job.id), enabled: job.errorCount > 0 });
  if (job.errorCount === 0) return null;

  const groups = new Map<string, { hint: string; items: ScanIssue[] }>();
  for (const issue of issues.data ?? []) {
    const { reason, hint } = explainIssue(issue.message);
    const group = groups.get(reason) ?? { hint, items: [] };
    group.items.push(issue);
    groups.set(reason, group);
  }
  const count = job.errorCount;

  return (
    <div className="mt-3 overflow-hidden rounded-md border border-amber-500/40 bg-amber-500/10">
      <button
        className="flex w-full items-center gap-3 px-4 py-3 text-left hover:bg-amber-500/10"
        onClick={() => setOpen((o) => !o)}
        aria-expanded={open}
      >
        <span className="text-lg text-amber-400" aria-hidden>⚠</span>
        <span className="flex-1">
          <span className="font-semibold text-amber-300">{count} file{count === 1 ? "" : "s"} had problems in the last scan</span>
          <span className="block text-xs text-muted">They are skipped or shown without details. {open ? "Click to hide." : "Click to see which ones and why."}</span>
        </span>
        <span className={`text-muted transition-transform ${open ? "rotate-180" : ""}`} aria-hidden>▾</span>
      </button>
      {open && (
        <div className="max-h-96 space-y-4 overflow-auto border-t border-amber-500/30 px-4 py-3">
          {issues.isLoading && <p className="text-muted">Loading…</p>}
          {[...groups.entries()].map(([reason, group]) => (
            <div key={reason}>
              <div className="font-semibold">{reason} <span className="font-normal text-muted">· {group.items.length}</span></div>
              <div className="mb-2 text-xs text-muted">{group.hint}</div>
              <ul className="space-y-1.5">
                {group.items.map((i) => {
                  const { name, folder } = splitPath(i.relativePath);
                  return (
                    <li key={i.id} className="rounded bg-black/30 px-3 py-2" title={i.message}>
                      <div className="break-all" dir="auto">{name}</div>
                      {folder && <div className="break-all text-xs text-muted" dir="auto">{folder}</div>}
                    </li>
                  );
                })}
              </ul>
            </div>
          ))}
          {(issues.data?.length ?? 0) < count && !issues.isLoading && (
            <p className="text-xs text-muted">Showing the first {issues.data?.length} of {count}.</p>
          )}
        </div>
      )}
    </div>
  );
}
