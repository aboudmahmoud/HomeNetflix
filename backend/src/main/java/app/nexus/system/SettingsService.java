package app.nexus.system;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import app.nexus.system.internal.ServerSetting;
import app.nexus.system.internal.ServerSettingRepository;

/**
 * Typed access to persisted server settings. Values are stored as JSON so a setting can be a scalar or an object.
 */
@Service
public class SettingsService {

    private final ServerSettingRepository repository;
    private final JsonMapper jsonMapper;
    private final Clock clock;

    SettingsService(ServerSettingRepository repository, JsonMapper jsonMapper) {
        this.repository = repository;
        this.jsonMapper = jsonMapper;
        this.clock = Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public <T> Optional<T> get(String key, Class<T> type) {
        return repository.findById(key).map(setting -> jsonMapper.readValue(setting.getValueJson(), type));
    }

    @Transactional
    public void put(String key, Object value) {
        String json = jsonMapper.writeValueAsString(value);
        Instant now = clock.instant();
        repository.findById(key).ifPresentOrElse(
                existing -> existing.update(json, now),
                () -> repository.save(new ServerSetting(key, json, now)));
    }

    /** Returns the stored value, or stores and returns {@code defaultValue} if the key is absent. */
    @Transactional
    public <T> T getOrInitialize(String key, Class<T> type, T defaultValue) {
        Optional<T> existing = get(key, type);
        if (existing.isPresent()) {
            return existing.get();
        }
        put(key, defaultValue);
        return defaultValue;
    }
}
