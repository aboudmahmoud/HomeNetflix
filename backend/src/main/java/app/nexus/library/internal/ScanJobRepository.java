package app.nexus.library.internal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ScanJobRepository extends JpaRepository<ScanJob, Long> {
    List<ScanJob> findAllByOrderByIdDesc(Pageable pageable);

    List<ScanJob> findByStatusIn(Collection<ScanJob.Status> statuses);
}
