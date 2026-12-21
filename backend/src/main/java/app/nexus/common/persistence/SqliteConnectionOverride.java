package app.nexus.common.persistence;

import java.sql.SQLException;

import com.zaxxer.hikari.SQLExceptionOverride;

/**
 * Tells the connection pool to throw a connection away after a lock or transaction-state error. When SQLite answers
 * BEGIN with SQLITE_BUSY (another connection held the write lock past the busy timeout), the driver can be left
 * believing a transaction is open while SQLite has none: every later commit or rollback on that connection fails
 * ("cannot rollback - no transaction is active"). SQLite reports no SQLState, so the pool would keep such a
 * connection forever and the whole server would answer 500 until restarted. A fresh connection is cheap.
 */
public final class SqliteConnectionOverride implements SQLExceptionOverride {

    @java.lang.Override
    public SQLExceptionOverride.Override adjudicate(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (isBroken(t.getMessage())) {
                return SQLExceptionOverride.Override.MUST_EVICT;
            }
        }
        return SQLExceptionOverride.Override.CONTINUE_EVICT;
    }

    static boolean isBroken(String message) {
        if (message == null) {
            return false;
        }
        String m = message.toLowerCase(java.util.Locale.ROOT);
        return m.contains("sqlite_busy") || m.contains("sqlite_locked") || m.contains("database is locked")
                || m.contains("no transaction is active") || m.contains("cannot commit")
                || m.contains("cannot rollback") || m.contains("within a transaction");
    }
}
