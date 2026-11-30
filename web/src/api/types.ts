import type { Schemas } from "./client";

// springdoc marks every record field optional; the server always sends them (null when absent).
// These aliases make the fields required so components don't need `?.` everywhere.
type Req<T> = T extends (infer U)[]
  ? Req<U>[]
  : T extends object
    ? { [K in keyof T]-?: Req<Exclude<T[K], undefined>> }
    : T;

export type ItemCard = Req<Schemas["ItemCard"]>;
export type Page = { items: ItemCard[]; nextCursor: string | null; total: number };
export type HomeRow = { id: string; title: string; items: ItemCard[] };
export type ItemDetail = Req<Schemas["ItemDetail"]>;
export type FileDetail = Req<Schemas["FileDetail"]>;
export type StreamView = Req<Schemas["StreamView"]>;
export type SeasonSummary = Req<Schemas["SeasonSummary"]>;
export type EpisodeSummary = Req<Schemas["EpisodeSummary"]>;
export type SystemInfo = Req<Schemas["SystemInfoResponse"]>;
export type Library = Req<Schemas["LibraryResponse"]> & { folders: Req<Schemas["FolderResponse"]>[] };
export type ScanJob = Req<Schemas["ScanJobResponse"]>;
export type ScanIssue = Req<Schemas["ScanIssueResponse"]>;
export type Drive = Req<Schemas["DriveResponse"]>;
export type BrowseResult = Req<Schemas["BrowseResponse"]> & { directories: Req<Schemas["DirectoryEntry"]>[] };

export type ContentType = "MOVIES" | "SHOWS" | "ANIME" | "MIXED";

export type SessionView = Req<Schemas["SessionView"]> & { nextEpisode: Req<Schemas["NextEpisode"]> | null };
export type AudioOption = Req<Schemas["AudioOption"]>;
export type SubtitleOption = Req<Schemas["SubtitleOption"]>;
export type UserProgress = Req<Schemas["UserProgress"]>;
export type EpisodeRef = Req<Schemas["EpisodeRef"]>;
export type FolderListing = Req<Schemas["FolderListing"]>;
export type FolderEntry = Req<Schemas["FolderEntry"]>;
export type FileEntry = Req<Schemas["FileEntry"]>;
export type FolderKind = "MOVIES" | "SHOWS" | "ANIME";
