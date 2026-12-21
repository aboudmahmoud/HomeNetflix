package app.nexus.catalog.internal;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Browsing movies, shows and anime the way they sit on disk: each folder in a library shows as a folder, holding its files
 * and sub-folders in the order a file manager would sort them ("Episode 2" before "Episode 10"). The top level
 * merges the root folders of every matching library.
 */
@Service
public class FolderQueries {

    /** Which titles a folder view shows. */
    public enum Kind { MOVIES, SHOWS, ANIME }

    public record Crumb(long rootId, String path, String name) {
    }

    /**
     * @param fileCount    playable files in the folder and everything below it
     * @param watchedCount of those, how many are watched to the end
     */
    public record FolderEntry(long rootId, String path, String name, int fileCount, int watchedCount,
                              String thumbnailUrl, boolean moved) {
    }

    /**
     * @param name     the file name without its extension, as on disk
     * @param subtitle what the file was identified as ("S1 E2 · Episode 2", or the movie title and year)
     */
    public record FileEntry(long fileId, long itemId, String type, String name, String subtitle, Long durationMs,
                            String resolution, String thumbnailUrl, long positionMs, boolean played, boolean moved) {
    }

    /** One folder's contents. At the top level rootId is null, path is "" and breadcrumbs is empty. */
    public record FolderListing(Long rootId, String path, String name, List<Crumb> breadcrumbs,
                                List<FolderEntry> folders, List<FileEntry> files) {
    }

    private record Row(long fileId, long rootId, String path, Long durationMs, String resolution, long itemId,
                       String type, String title, Integer year, Integer season, Integer episode, long positionMs,
                       boolean played) {
    }

    private final JdbcClient jdbc;

    FolderQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public FolderListing list(Kind kind, Long rootId, String rawPath, long userId) {
        String path = rootId == null ? "" : normalize(rawPath);
        String prefix = path.isEmpty() ? "" : path + "/";
        List<Row> rows = rows(kind, rootId, prefix, userId);
        java.util.Set<String> moved = new java.util.HashSet<>(jdbc.sql("SELECT library_folder_id || ':' || path FROM category_overrides")
                .query(String.class).list());

        Map<String, List<Row>> folders = new LinkedHashMap<>();
        List<Row> files = new ArrayList<>();
        for (Row row : rows) {
            String rest = row.path().substring(prefix.length());
            int slash = rest.indexOf('/');
            if (slash < 0) {
                files.add(row);
            } else {
                folders.computeIfAbsent(row.rootId() + "\u0000" + rest.substring(0, slash), k -> new ArrayList<>()).add(row);
            }
        }

        List<FolderEntry> folderEntries = folders.values().stream().map(content -> {
            Row first = content.stream().min(Comparator.comparing(Row::path, NaturalOrder.INSTANCE)).orElseThrow();
            String name = first.path().substring(prefix.length()).split("/", 2)[0];
            int watched = (int) content.stream().filter(Row::played).count();
            return new FolderEntry(first.rootId(), prefix + name, name, content.size(), watched,
                    fileThumbnailUrl(first.fileId()), moved.contains(first.rootId() + ":" + prefix + name));
        }).sorted(Comparator.comparing(FolderEntry::name, NaturalOrder.INSTANCE)).toList();

        List<FileEntry> fileEntries = files.stream()
                .sorted(Comparator.comparing(Row::path, NaturalOrder.INSTANCE))
                .map(row -> file(row, moved.contains(row.rootId() + ":" + row.path()))).toList();

        return new FolderListing(rootId, path, path.isEmpty() ? null : last(path), crumbs(rootId, path),
                folderEntries, fileEntries);
    }

    /** Where a present file sits: its library folder and "/"-separated path inside it. */
    public record FileLocation(long rootId, String path) {
    }

    @Transactional(readOnly = true)
    public FileLocation location(long fileId) {
        return jdbc.sql("""
                        SELECT library_folder_id, replace(relative_path, '\\', '/') FROM media_files
                        WHERE id = ? AND status = 'ACTIVE'""")
                .param(fileId).query((rs, n) -> new FileLocation(rs.getLong(1), rs.getString(2))).optional()
                .orElseThrow(() -> new app.nexus.common.error.ApiException(app.nexus.common.error.ErrorCode.NOT_FOUND,
                        "File not found."));
    }

    private List<Row> rows(Kind kind, Long rootId, String prefix, long userId) {
        // Every file shows in exactly one tab (see CategoryOverrides.TAB_SQL).
        String filter = CategoryOverrides.TAB_SQL + " = '" + kind.name() + "'";
        StringBuilder sql = new StringBuilder("""
                SELECT f.id AS file_id, f.library_folder_id AS root_id, replace(f.relative_path, '\\', '/') AS path,
                       f.duration_ms, f.resolution_class, i.id AS item_id, i.type, i.title, i.year,
                       i.season_number, i.episode_number,
                       COALESCE(p.position_ms, 0) AS position_ms, COALESCE(p.played, 0) AS played
                FROM media_files f
                JOIN media_items i ON i.id = f.media_item_id
                JOIN library_folders d ON d.id = f.library_folder_id
                JOIN libraries l ON l.id = d.library_id
                LEFT JOIN playback_progress p ON p.media_item_id = i.id AND p.user_id = :user
                WHERE f.status = 'ACTIVE' AND\s""").append(filter);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("user", userId);
        if (rootId != null) {
            sql.append(" AND f.library_folder_id = :root");
            params.put("root", rootId);
            if (!prefix.isEmpty()) {
                sql.append(" AND substr(replace(f.relative_path, '\\', '/'), 1, :len) = :prefix");
                params.put("len", prefix.length());
                params.put("prefix", prefix);
            }
        }
        return jdbc.sql(sql.toString()).params(params).query((rs, n) -> new Row(
                rs.getLong("file_id"), rs.getLong("root_id"), rs.getString("path"),
                rs.getObject("duration_ms") == null ? null : rs.getLong("duration_ms"),
                rs.getString("resolution_class"), rs.getLong("item_id"), rs.getString("type"), rs.getString("title"),
                rs.getObject("year") == null ? null : rs.getInt("year"),
                rs.getObject("season_number") == null ? null : rs.getInt("season_number"),
                rs.getObject("episode_number") == null ? null : rs.getInt("episode_number"),
                rs.getLong("position_ms"), rs.getInt("played") != 0)).list();
    }

    private static FileEntry file(Row row, boolean moved) {
        String fileName = last(row.path());
        int dot = fileName.lastIndexOf('.');
        String name = dot > 0 ? fileName.substring(0, dot) : fileName;
        String subtitle;
        if ("EPISODE".equals(row.type())) {
            String code = row.season() == null || row.season() == 0 ? "Special"
                    : "S" + row.season() + (row.episode() == null ? "" : " E" + row.episode());
            subtitle = code + " · " + row.title();
        } else {
            subtitle = row.title() + (row.year() == null ? "" : " (" + row.year() + ")");
        }
        return new FileEntry(row.fileId(), row.itemId(), row.type(), name, subtitle, row.durationMs(),
                row.resolution(), fileThumbnailUrl(row.fileId()), row.positionMs(), row.played(), moved);
    }

    private static List<Crumb> crumbs(Long rootId, String path) {
        List<Crumb> crumbs = new ArrayList<>();
        if (rootId == null || path.isEmpty()) {
            return crumbs;
        }
        StringBuilder sofar = new StringBuilder();
        for (String segment : path.split("/")) {
            if (!sofar.isEmpty()) {
                sofar.append('/');
            }
            sofar.append(segment);
            crumbs.add(new Crumb(rootId, sofar.toString(), segment));
        }
        return crumbs;
    }

    static String normalize(String path) {
        if (path == null) {
            return "";
        }
        String p = path.replace('\\', '/').trim();
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        while (p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    static String fileThumbnailUrl(long fileId) {
        return "/api/v1/files/" + fileId + "/thumbnail";
    }

    private static String last(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    /** Case-insensitive order where runs of digits compare as numbers: "Ep 2" before "Ep 10", like Explorer. */
    static final class NaturalOrder implements Comparator<String> {
        static final NaturalOrder INSTANCE = new NaturalOrder();

        @Override
        public int compare(String a, String b) {
            int i = 0;
            int j = 0;
            while (i < a.length() && j < b.length()) {
                char ca = a.charAt(i);
                char cb = b.charAt(j);
                if (Character.isDigit(ca) && Character.isDigit(cb)) {
                    int si = i;
                    int sj = j;
                    while (i < a.length() && Character.isDigit(a.charAt(i))) {
                        i++;
                    }
                    while (j < b.length() && Character.isDigit(b.charAt(j))) {
                        j++;
                    }
                    String na = stripZeros(a.substring(si, i));
                    String nb = stripZeros(b.substring(sj, j));
                    int cmp = na.length() != nb.length() ? Integer.compare(na.length(), nb.length()) : na.compareTo(nb);
                    if (cmp != 0) {
                        return cmp;
                    }
                } else {
                    int cmp = Character.compare(Character.toLowerCase(Character.toUpperCase(ca)),
                            Character.toLowerCase(Character.toUpperCase(cb)));
                    if (cmp != 0) {
                        return cmp;
                    }
                    i++;
                    j++;
                }
            }
            int cmp = Integer.compare(a.length() - i, b.length() - j);
            return cmp != 0 ? cmp : a.compareTo(b);
        }

        private static String stripZeros(String digits) {
            int k = 0;
            while (k < digits.length() - 1 && digits.charAt(k) == '0') {
                k++;
            }
            return digits.substring(k);
        }
    }
}
