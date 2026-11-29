package app.nexus.system.internal;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ServerSettingRepository extends JpaRepository<ServerSetting, String> {
}
