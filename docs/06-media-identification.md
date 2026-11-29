# NEXUS — Media Identification and Organization

## 1. Pipeline

1. **Scan** (`library`): walk each folder with `Files.walkFileTree`; skip hidden/system files, `sample`/`trailer`/`extras` folders (extras are kept as linked extras later), and non-video extensions. Diff against the DB by `(relative_path, size, mtime)`; new files get a fingerprint (size + xxHash64 of first/last 1 MiB) to detect moves before being treated as new.
2. **Probe** (`probe`): `ffprobe -v error -print_format json -show_format -show_streams -show_chapters`, bounded pool (default 4 concurrent; lower for network shares), 30 s timeout. Populates `media_files` technical columns and `media_streams`. Sidecar subtitles (`<basename>[.lang][.forced|.sdh].srt|ass|vtt`) are attached here.
3. **Parse** (`metadata`): filename + folder structure → `ParsedMedia { kind, title, year, season, episode(s), absoluteEpisode, edition, releaseGroup }`.
4. **Match**: query providers with the parsed candidate; score results; accept above a confidence threshold, otherwise mark `UNMATCHED` (still browsable under its parsed title, and listed in the admin "Fix match" queue).
5. **Enrich**: details, cast, genres, artwork downloaded once into the content-addressed image cache and resized (342/500/780/1280/original) to WebP with FFmpeg.
6. **Categorize** (below).

Real-time updates: a Windows `WatchService` with the recursive `FILE_TREE` modifier per library root; events are debounced (files still being copied are ignored until size/mtime are stable for 30 s), then the affected directory is rescanned incrementally. Network shares fall back to scheduled scans because change notifications on SMB are unreliable.

## 2. Filename/folder parsing rules

Library `content_type` gives the strongest hint and decides which rule set runs first.

| Pattern | Example | Result |
|---|---|---|
| Movie folder | `Movies/Inception (2010)/Inception (2010) 2160p.mkv` | MOVIE "Inception", 2010 |
| Dotted release | `The.Matrix.1999.1080p.BluRay.x264-GRP.mkv` | MOVIE "The Matrix", 1999 (tokens after year stripped: resolution, source, codec, group) |
| Movie edition | `Blade Runner (1982) {edition-Final Cut}.mkv` / `- Director's Cut` | version label |
| SxxEyy | `Breaking Bad/Season 02/Breaking.Bad.S02E05.mkv` | EPISODE show from folder, S2 E5 |
| Multi-episode | `Show.S01E01-E02.mkv`, `S01E01E02` | episode 1, end 2 |
| NxNN | `Friends 3x14.avi` | S3 E14 |
| Date-based | `The.Daily.Show.2024.03.15.mkv` | episode by air date (TVmaze lookup) |
| Season folder only | `Show/Season 1/05 - Pilot.mp4` | S1 E5 |
| Specials | `Season 00`, `Specials/`, `S00E03` | season 0, `is_special` |
| Anime fansub | `[SubsPlease] Frieren - 12 (1080p) [ABCD1234].mkv` | ANIME, absolute episode 12; group, CRC stripped |
| Anime season marker | `Title S2 - 05`, `Title 2nd Season - 05` | season 2, episode 5 |
| Anime OVA/movie | `Title - OVA 01`, `Title - Movie` | special / movie |

The parser is a pure function with a large table-driven test suite (hundreds of real-world filename shapes). Admin corrections feed back as explicit assignments, never as heuristics.

## 3. Providers

| Provider | Use | Notes |
|---|---|---|
| **TMDB** | Movies, TV, anime, people, artwork | Requires a free API key (entered in desktop settings). Rate-limited client (token bucket, respects `429` + `Retry-After`), responses cached in DB. |
| **TVmaze** | TV episode lists, air-date episodes | No key needed. Used as fallback/complement for episode data. |
| **AniList** (optional, later) | Anime absolute numbering → season mapping | GraphQL; enables accurate mapping for long-running anime. |
| Local | `.nfo` files (Kodi format), `poster.jpg` / `folder.jpg` / `fanart.jpg` next to media | Preferred over online data when present; works fully offline. |

Providers implement one interface:

```java
public interface MetadataProvider {
    ProviderId id();
    Set<MediaKind> supports();
    List<MatchCandidate> search(MatchQuery query);
    Optional<ItemMetadata> fetch(ProviderRef ref, String language);
    Optional<EpisodeMetadata> fetchEpisode(ProviderRef show, EpisodeRef episode, String language);
}
```

## 4. Categorization

Category is decided in this order (first rule wins), and can always be overridden manually:

1. Manual category (locked field).
2. Library `default_category` if the library is not `MIXED` (e.g. an "Anime" library → ANIME).
3. Provider data:
   - Animation genre **and** origin country/original language Japan (`ja`) → **ANIME**
   - Documentary genre → **DOCUMENTARY**
   - Animation genre and TV kids/family genre or episodic runtime ≤ 15 min → **CARTOON**
   - Animation genre → **ANIMATION**
   - otherwise → **MOVIE** / **TV** by type
4. Folder name hints (`Anime`, `Cartoons`, `Documentaries`) for unmatched items.
5. **OTHER**.

## 5. Manual organization

Admin tools (desktop app and web admin screens): fix match (search providers, pick result), edit fields (locked afterwards), merge two items into one (two versions), split a file out of an item, assign file to show/season/episode, change category, choose artwork.
