package app.nexus.common.persistence;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import app.nexus.common.config.NexusProperties;

/**
 * SQLite in WAL mode: many concurrent readers (browsing, streaming lookups) alongside one writer (scanner).
 * Pragmas are applied by the driver to every new connection.
 */
@Configuration(proxyBeanMethods = false)
class SqliteDataSourceConfig {

    private static final Logger log = LoggerFactory.getLogger(SqliteDataSourceConfig.class);
    /** How long a transaction waits for the write lock (a scan batch or re-identification) before failing. */
    static final int BUSY_TIMEOUT_MS = 15_000;
    static final int MAX_POOL_SIZE = 8;

    @Bean(destroyMethod = "close")
    DataSource dataSource(NexusProperties properties) {
        Path dataDir = properties.resolvedDataDir();
        try {
            Files.createDirectories(dataDir);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create data directory " + dataDir, e);
        }
        Path dbFile = dataDir.resolve("nexus.db");
        log.info("Using SQLite database {}", dbFile);

        SQLiteConfig sqlite = new SQLiteConfig();
        sqlite.setJournalMode(SQLiteConfig.JournalMode.WAL);
        sqlite.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        sqlite.enforceForeignKeys(true);
        sqlite.setBusyTimeout(BUSY_TIMEOUT_MS);
        // Write transactions take the write lock up front (BEGIN IMMEDIATE). A deferred transaction that reads and
        // then writes cannot wait for the lock when another connection (e.g. the scanner) has written meanwhile;
        // SQLite fails it at once with SQLITE_BUSY. BEGIN IMMEDIATE waits up to the busy timeout instead.
        // This also applies to read-only transactions; they are short, so they wait at most milliseconds behind a
        // scanner batch. (sqlite-jdbc's explicitReadOnly mode would keep them deferred, but it breaks Hibernate's
        // connection handling.) Plain queries outside a transaction are unaffected and never wait in WAL mode.
        sqlite.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);

        SQLiteDataSource sqliteDataSource = new SQLiteDataSource(sqlite);
        sqliteDataSource.setUrl("jdbc:sqlite:" + dbFile);

        HikariConfig hikari = new HikariConfig();
        hikari.setPoolName("nexus-sqlite");
        hikari.setDataSource(sqliteDataSource);
        hikari.setMaximumPoolSize(MAX_POOL_SIZE);
        hikari.setMinimumIdle(1);
        // A connection left in a broken transaction state by SQLITE_BUSY is replaced instead of reused.
        hikari.setExceptionOverrideClassName(SqliteConnectionOverride.class.getName());
        return new HikariDataSource(hikari);
    }
}
