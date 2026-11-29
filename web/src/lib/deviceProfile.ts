import Hls from "hls.js";

/**
 * Reports what this browser can decode, so the server can pick direct play / direct stream / transcode
 * (docs/04-streaming-and-network.md §A3). Uses Media Source Extensions when available — that is what hls.js and
 * fragmented MP4 need — and falls back to <video>.canPlayType().
 */
export function detectDeviceProfile() {
  const video = document.createElement("video");
  const supports = (mime: string) => {
    try {
      if (typeof MediaSource !== "undefined" && MediaSource.isTypeSupported(mime)) return true;
    } catch {
      // ignore
    }
    return video.canPlayType(mime) === "probably";
  };

  const videoCodecs = (
    [
      ["h264", 'video/mp4; codecs="avc1.640028"'],
      ["hevc", 'video/mp4; codecs="hvc1.1.6.L120.90"'],
      ["av1", 'video/mp4; codecs="av01.0.08M.08"'],
      ["vp9", 'video/webm; codecs="vp9"'],
    ] as const
  )
    .filter(([, mime]) => supports(mime))
    .map(([codec]) => codec);

  const audioCodecs = (
    [
      ["aac", 'audio/mp4; codecs="mp4a.40.2"'],
      ["mp3", "audio/mpeg"],
      ["opus", 'audio/webm; codecs="opus"'],
      ["flac", 'audio/mp4; codecs="flac"'],
      ["ac3", 'audio/mp4; codecs="ac-3"'],
      ["eac3", 'audio/mp4; codecs="ec-3"'],
    ] as const
  )
    .filter(([, mime]) => supports(mime) || video.canPlayType(mime) !== "")
    .map(([codec]) => codec);

  const containers = ["mp4"];
  if (video.canPlayType("video/webm") !== "") containers.push("webm");

  const protocols = ["http"];
  if (Hls.isSupported() || video.canPlayType("application/vnd.apple.mpegurl") !== "") protocols.push("hls");

  return { containers, videoCodecs: [...videoCodecs], audioCodecs: [...audioCodecs], protocols };
}

export function canUseHlsJs(): boolean {
  return Hls.isSupported();
}
