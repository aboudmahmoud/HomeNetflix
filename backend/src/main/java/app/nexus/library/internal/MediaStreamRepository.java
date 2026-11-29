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

public interface MediaStreamRepository extends JpaRepository<MediaStream, Long> {
    List<MediaStream> findByMediaFileIdInOrderByMediaFileIdAscStreamIndexAsc(Collection<Long> fileIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from MediaStream s where s.mediaFileId = :fileId")
    void deleteByFileId(@Param("fileId") long fileId);
}
