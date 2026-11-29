/** Minimal WebVTT parser for rendering subtitles ourselves (cue times are absolute file times in milliseconds). */
export type Cue = { start: number; end: number; lines: string[] };

const TIME = /(?:(\d+):)?(\d{2}):(\d{2})[.,](\d{3})/;

function toMs(value: string): number {
  const m = TIME.exec(value);
  if (!m) return NaN;
  return ((Number(m[1] ?? 0) * 60 + Number(m[2])) * 60 + Number(m[3])) * 1000 + Number(m[4]);
}

export function parseVtt(text: string): Cue[] {
  const cues: Cue[] = [];
  for (const block of text.replace(/\r/g, "").split(/\n\n+/)) {
    const lines = block.split("\n");
    const timingIndex = lines.findIndex((l) => l.includes("-->"));
    if (timingIndex < 0) continue;
    const [from, to] = lines[timingIndex]!.split("-->");
    const start = toMs(from ?? "");
    const end = toMs((to ?? "").trim().split(/\s+/)[0] ?? "");
    if (Number.isNaN(start) || Number.isNaN(end)) continue;
    const textLines = lines
      .slice(timingIndex + 1)
      .map((l) => l.replace(/<[^>]+>/g, "").replace(/\{\\[^}]*\}/g, "").trim())
      .filter(Boolean);
    if (textLines.length) cues.push({ start, end, lines: textLines });
  }
  return cues.sort((a, b) => a.start - b.start);
}

export function activeCues(cues: Cue[], timeMs: number): Cue[] {
  return cues.filter((c) => c.start <= timeMs && timeMs < c.end);
}
