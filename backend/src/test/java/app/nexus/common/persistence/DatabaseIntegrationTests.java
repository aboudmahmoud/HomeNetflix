package app.nexus.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import app.nexus.IntegrationTestSupport;

class DatabaseIntegrationTests extends IntegrationTestSupport {

    @Autowired
    JdbcTemplate jdbc;

    /**
     * Another connection holding the write lock past the busy timeout makes requests fail, but once it lets go the
     * server must answer again without a restart (a connection the driver left in a broken state is replaced).
     */
    @Test
    void serverRecoversAfterTheDatabaseWasLockedTooLong() throws Exception {
        assertThat(http.get("/api/v1/admin/libraries").status()).isEqualTo(200);
        try (var blocker = java.sql.DriverManager.getConnection("jdbc:sqlite:" + DATA_DIR.resolve("nexus.db"));
             var st = blocker.createStatement()) {
            st.execute("BEGIN EXCLUSIVE");
            // Several requests time out while the lock is held, poisoning pooled connections if nothing evicts them.
            var waiting = new java.util.ArrayList<java.util.concurrent.CompletableFuture<Integer>>();
            for (int i = 0; i < 4; i++) {
                waiting.add(java.util.concurrent.CompletableFuture.supplyAsync(
                        () -> http.get("/api/v1/admin/libraries").status()));
            }
            for (var w : waiting) {
                assertThat(w.get(60, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(500);
            }
            st.execute("ROLLBACK");
        }
        for (int i = 0; i < 20; i++) {
            assertThat(http.get("/api/v1/admin/libraries").status()).as("request %d after the lock", i).isEqualTo(200);
        }
    }

    @Test
    void databaseFileIsCreatedInDataDirectory() {
        assertThat(Files.isRegularFile(DATA_DIR.resolve("nexus.db"))).isTrue();
    }

    @Test
    void connectionPragmasAreApplied() {
        assertThat(jdbc.queryForObject("PRAGMA journal_mode", String.class)).isEqualToIgnoringCase("wal");
        assertThat(jdbc.queryForObject("PRAGMA foreign_keys", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("PRAGMA busy_timeout", Integer.class)).isEqualTo(15000);
    }

    @Test
    void flywayAppliedInitialSchema() {
        Integer applied = jdbc.queryForObject(
                "SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = 1", Integer.class);
        assertThat(applied).isEqualTo(1);

        List<String> tables = jdbc.queryForList(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%'", String.class);
        assertThat(tables).contains(
                "users", "libraries", "library_folders", "scan_jobs", "scan_issues",
                "media_items", "genres", "media_item_genres", "people", "media_item_people", "media_external_ids",
                "media_images", "media_files", "media_streams", "playback_sessions", "playback_progress",
                "watch_history", "server_settings", "media_search", "added_subtitles", "category_overrides");
    }

    @Test
    void foreignKeysAreEnforced() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO library_folders (library_id, path) VALUES (999999, 'X:\\nowhere')"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void checkConstraintsRejectEpisodeWithoutParent() {
        jdbc.update("INSERT INTO libraries (name, content_type, created_at) VALUES ('ck-lib', 'SHOWS', '2026-01-01T00:00:00.000Z')");
        Long libraryId = jdbc.queryForObject("SELECT id FROM libraries WHERE name = 'ck-lib'", Long.class);

        assertThatThrownBy(() -> jdbc.update("""
                INSERT INTO media_items (type, category, library_id, title, sort_title, added_at, updated_at)
                VALUES ('EPISODE', 'TV', ?, 'Pilot', 'pilot', '2026-01-01T00:00:00.000Z', '2026-01-01T00:00:00.000Z')
                """, libraryId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void fullTextSearchSupportsSubstringDiacriticsAndDelete() {
        jdbc.update("INSERT INTO media_search (rowid, title, original_title, people, genres, overview) VALUES (?, ?, ?, ?, ?, ?)",
                900001L, "Amélie", "Le Fabuleux Destin d'Amélie Poulain", "Audrey Tautou", "Comedy Romance", "");
        jdbc.update("INSERT INTO media_search (rowid, title, original_title, people, genres, overview) VALUES (?, ?, ?, ?, ?, ?)",
                900002L, "The Matrix", "", "Keanu Reeves", "Action Science Fiction", "");

        assertThat(search("atri")).containsExactly(900002L);          // substring inside a word
        assertThat(search("amelie")).containsExactly(900001L);        // accent-insensitive
        assertThat(search("keanu")).containsExactly(900002L);         // people column

        jdbc.update("DELETE FROM media_search WHERE rowid = ?", 900002L);
        assertThat(search("atri")).isEmpty();
    }

    private List<Long> search(String term) {
        return jdbc.queryForList("SELECT rowid FROM media_search WHERE media_search MATCH ? ORDER BY rank",
                Long.class, "\"" + term + "\"");
    }
}
