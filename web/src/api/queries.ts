import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { api, data } from "./client";
import type {
  BrowseResult,
  Drive,
  EpisodeSummary,
  FolderKind,
  FolderListing,
  HomeRow,
  ItemCard,
  ItemDetail,
  Library,
  Page,
  ScanIssue,
  ScanJob,
  SeasonSummary,
  SystemInfo,
} from "./types";

export const keys = {
  info: ["system-info"] as const,
  home: ["home"] as const,
  items: (type?: string, category?: string, sort?: string) => ["items", type, category, sort] as const,
  item: (id: number) => ["item", id] as const,
  seasons: (id: number) => ["seasons", id] as const,
  episodes: (id: number, season?: number) => ["episodes", id, season] as const,
  search: (q: string) => ["search", q] as const,
  folders: (kind: string, root?: number, path?: string) => ["folders", kind, root, path] as const,
  libraries: ["admin", "libraries"] as const,
  scanJobs: ["admin", "scan-jobs"] as const,
};

export const useSystemInfo = () =>
  useQuery({ queryKey: keys.info, queryFn: () => data(api.GET("/api/v1/system/info")) as Promise<SystemInfo> });

export const useHome = () =>
  useQuery({ queryKey: keys.home, queryFn: () => data(api.GET("/api/v1/home")) as Promise<HomeRow[]> });

export const useBrowse = (type?: "MOVIE" | "SHOW", category?: string, sort = "title") =>
  useInfiniteQuery({
    queryKey: keys.items(type, category, sort),
    initialPageParam: undefined as string | undefined,
    queryFn: ({ pageParam }) =>
      data(
        api.GET("/api/v1/items", {
          params: { query: { type, category, sort, cursor: pageParam, limit: 60 } },
        }),
      ) as Promise<Page>,
    getNextPageParam: (last) => last.nextCursor ?? undefined,
  });

export const useItem = (id: number) =>
  useQuery({
    queryKey: keys.item(id),
    queryFn: () => data(api.GET("/api/v1/items/{id}", { params: { path: { id } } })) as Promise<ItemDetail>,
  });

export const useSeasons = (id: number, enabled: boolean) =>
  useQuery({
    queryKey: keys.seasons(id),
    enabled,
    queryFn: () =>
      data(api.GET("/api/v1/items/{id}/seasons", { params: { path: { id } } })) as Promise<SeasonSummary[]>,
  });

export const useEpisodes = (id: number, season: number | undefined, enabled: boolean) =>
  useQuery({
    queryKey: keys.episodes(id, season),
    enabled,
    queryFn: () =>
      data(
        api.GET("/api/v1/items/{id}/episodes", { params: { path: { id }, query: { season } } }),
      ) as Promise<EpisodeSummary[]>,
  });

export const useSearch = (q: string) =>
  useQuery({
    queryKey: keys.search(q),
    enabled: q.trim().length > 0,
    placeholderData: (previous) => previous,
    queryFn: () =>
      data(api.GET("/api/v1/search", { params: { query: { q, limit: 40 } } })) as Promise<ItemCard[]>,
  });

export const useLibraries = () =>
  useQuery({ queryKey: keys.libraries, queryFn: () => data(api.GET("/api/v1/admin/libraries")) as Promise<Library[]> });

/** Polls quickly while any scan is queued or running, slowly otherwise. */
export const useScanJobs = () =>
  useQuery({
    queryKey: keys.scanJobs,
    queryFn: () =>
      data(api.GET("/api/v1/admin/scan-jobs", { params: { query: { limit: 20 } } })) as Promise<ScanJob[]>,
    refetchInterval: (query) =>
      query.state.data?.some((j) => j.status === "QUEUED" || j.status === "RUNNING") ? 1000 : 10000,
  });

export const fetchScanIssues = (id: number) =>
  data(api.GET("/api/v1/admin/scan-jobs/{id}/issues", { params: { path: { id }, query: { limit: 200 } } })) as Promise<
    ScanIssue[]
  >;

export const fetchDrives = () => data(api.GET("/api/v1/admin/filesystem/roots")) as Promise<Drive[]>;

export const fetchFolder = (path: string) =>
  data(api.GET("/api/v1/admin/filesystem/browse", { params: { query: { path } } })) as Promise<BrowseResult>;


/** Anime or shows as laid out on disk: one folder's sub-folders and files (top level when root is undefined). */
export const useFolder = (kind: FolderKind, root: number | undefined, path: string | undefined) =>
  useQuery({
    queryKey: keys.folders(kind, root, path),
    queryFn: () =>
      data(api.GET("/api/v1/folders", { params: { query: { kind, root, path } } })) as Promise<FolderListing>,
  });
