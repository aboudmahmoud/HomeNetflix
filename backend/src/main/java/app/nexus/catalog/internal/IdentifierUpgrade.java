package app.nexus.catalog.internal;

import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import app.nexus.system.SettingsService;

/**
 * When the file-name rules improve, files identified with the old rules are identified again once, at startup,
 * so existing libraries benefit without a rescan (the files themselves are not read again).
 */
@Component
class IdentifierUpgrade {

    /**
     * 2: a bracketed year in front of a folder name ("(2019) 7 Seeds"), names written fully in brackets, shows of the
     * same name told apart by year, episodes only merged as versions when they share a folder.
     * 3: the season named by the episodes' folder ("Solo Leveling_S2", also when that is the library folder itself).
     */
    static final int RULES_VERSION = 3;
    private static final String KEY = "catalog.identifierRulesVersion";
    private static final Logger log = LoggerFactory.getLogger(IdentifierUpgrade.class);

    private final CatalogIdentifier identifier;
    private final SettingsService settings;
    private final JdbcClient jdbc;

    IdentifierUpgrade(CatalogIdentifier identifier, SettingsService settings, JdbcClient jdbc) {
        this.identifier = identifier;
        this.settings = settings;
        this.jdbc = jdbc;
    }

    @EventListener(ApplicationReadyEvent.class)
    void upgrade() {
        int current = settings.get(KEY, Integer.class).orElse(1);
        if (current >= RULES_VERSION) {
            return;
        }
        List<Long> libraries = jdbc.sql("SELECT id FROM libraries ORDER BY id").query(Long.class).list();
        log.info("File-name rules changed (version {} → {}); identifying {} librar{} again",
                current, RULES_VERSION, libraries.size(), libraries.size() == 1 ? "y" : "ies");
        libraries.forEach(identifier::reidentify);
        settings.put(KEY, RULES_VERSION);
    }
}
