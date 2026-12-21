package app.nexus.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;

import com.zaxxer.hikari.SQLExceptionOverride.Override;
import org.junit.jupiter.api.Test;

class SqliteConnectionOverrideTests {

    private final SqliteConnectionOverride override = new SqliteConnectionOverride();

    @Test
    void connectionsLeftInABrokenTransactionStateAreThrownAway() {
        assertThat(override.adjudicate(new SQLException("[SQLITE_BUSY] The database file is locked (database is locked)")))
                .isEqualTo(Override.MUST_EVICT);
        assertThat(override.adjudicate(new SQLException(
                "[SQLITE_ERROR] SQL error or missing database (cannot rollback - no transaction is active)")))
                .isEqualTo(Override.MUST_EVICT);
        assertThat(override.adjudicate(new SQLException("Unable to commit", new SQLException("[SQLITE_BUSY] x"))))
                .isEqualTo(Override.MUST_EVICT);
    }

    @Test
    void ordinaryErrorsKeepThePoolsUsualRules() {
        assertThat(override.adjudicate(new SQLException("[SQLITE_CONSTRAINT_UNIQUE] UNIQUE constraint failed")))
                .isEqualTo(Override.CONTINUE_EVICT);
        assertThat(override.adjudicate(new SQLException((String) null))).isEqualTo(Override.CONTINUE_EVICT);
    }
}
