export function formatDuration(ms: number | null | undefined): string {
  if (!ms) return "";
  const minutes = Math.round(ms / 60000);
  if (minutes < 1) return `${Math.max(1, Math.round(ms / 1000))}s`;
  const h = Math.floor(minutes / 60);
  const m = minutes % 60;
  return h > 0 ? `${h}h ${m}m` : `${m}m`;
}

export function formatBytes(bytes: number | null | undefined): string {
  if (bytes == null) return "";
  const units = ["B", "KB", "MB", "GB", "TB"];
  let value = bytes;
  let unit = 0;
  while (value >= 1024 && unit < units.length - 1) {
    value /= 1024;
    unit++;
  }
  return `${value.toFixed(value >= 100 || unit === 0 ? 0 : 1)} ${units[unit]}`;
}

const LANGUAGES: Record<string, string> = {
  eng: "English", fra: "French", deu: "German", spa: "Spanish", ita: "Italian", jpn: "Japanese", ara: "Arabic",
  por: "Portuguese", rus: "Russian", zho: "Chinese", kor: "Korean", nld: "Dutch", tur: "Turkish", hin: "Hindi",
  pol: "Polish", swe: "Swedish", nor: "Norwegian", dan: "Danish", fin: "Finnish", ell: "Greek", heb: "Hebrew",
};

export function languageName(code: string | null | undefined): string {
  if (!code) return "Unknown";
  return LANGUAGES[code] ?? code.toUpperCase();
}

const CODECS: Record<string, string> = {
  h264: "H.264", hevc: "HEVC", av1: "AV1", vp9: "VP9", mpeg4: "MPEG-4", aac: "AAC", ac3: "Dolby Digital",
  eac3: "Dolby Digital+", dts: "DTS", truehd: "TrueHD", opus: "Opus", mp3: "MP3", flac: "FLAC",
  subrip: "SRT", ass: "ASS", ssa: "SSA", webvtt: "WebVTT", mov_text: "Text", hdmv_pgs_subtitle: "PGS",
  dvd_subtitle: "VobSub",
};

export function codecName(codec: string | null | undefined): string {
  if (!codec) return "";
  return CODECS[codec] ?? codec.toUpperCase();
}

export function channelsLabel(channels: number | null | undefined): string {
  if (!channels) return "";
  return channels === 1 ? "Mono" : channels === 2 ? "Stereo" : channels === 6 ? "5.1" : channels === 8 ? "7.1" : `${channels} ch`;
}

export function episodeCode(season: number, episode: number | null, end?: number | null): string {
  if (episode == null) return season === 0 ? "Special" : `S${season}`;
  const e = `E${String(episode).padStart(2, "0")}${end ? `-E${String(end).padStart(2, "0")}` : ""}`;
  return season === 0 ? `Special ${e}` : `S${season} ${e}`;
}
