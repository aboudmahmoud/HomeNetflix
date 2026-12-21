package app.nexus.library.internal;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MediaFileRepository extends JpaRepository<MediaFile, Long> {

    List<MediaFile> findByFolder(LibraryFolder folder);

    @Query("""
            select f from MediaFile f join f.folder d
            where d.library.id = :libraryId and f.status = app.nexus.library.internal.MediaFile.Status.MISSING
              and f.fingerprint = :fingerprint and f.sizeBytes = :size""")
    List<MediaFile> findMissingByFingerprint(@Param("libraryId") long libraryId,
                                             @Param("fingerprint") String fingerprint, @Param("size") long size);

    @Query("""
            select f.id from MediaFile f join f.folder d
            where d.library.id = :libraryId and f.status = app.nexus.library.internal.MediaFile.Status.ACTIVE
              and (f.probeVersion < :version or f.container is null)""")
    List<Long> findIdsNeedingProbe(@Param("libraryId") long libraryId, @Param("version") int version);

    @Query("""
            select f from MediaFile f join fetch f.folder d
            where d.library.id = :libraryId and f.mediaItemId is null
              and f.status = app.nexus.library.internal.MediaFile.Status.ACTIVE
            order by f.relativePath""")
    List<MediaFile> findUnlinked(@Param("libraryId") long libraryId);

    @Query("""
            select f from MediaFile f join fetch f.folder
            where f.mediaItemId in :itemIds and f.status = app.nexus.library.internal.MediaFile.Status.ACTIVE
            order by f.id""")
    List<MediaFile> findActiveByItemIds(@Param("itemIds") Collection<Long> itemIds);

    @Query("select f from MediaFile f join fetch f.folder where f.id = :id")
    Optional<MediaFile> findWithFolder(@Param("id") long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            delete from MediaFile f
            where f.status = app.nexus.library.internal.MediaFile.Status.MISSING and f.missingSince < :cutoff
              and f.folder.id in (select d.id from LibraryFolder d where d.library.id = :libraryId)""")
    int deleteMissingBefore(@Param("libraryId") long libraryId, @Param("cutoff") Instant cutoff);

    @Query("""
            select f.id, f.mediaItemId from MediaFile f
            where f.folder.library.id = :libraryId and f.mediaItemId is not null
              and f.status = app.nexus.library.internal.MediaFile.Status.ACTIVE""")
    List<Object[]> findActiveLinks(@Param("libraryId") long libraryId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update MediaFile f set f.mediaItemId = null
            where f.status = app.nexus.library.internal.MediaFile.Status.ACTIVE
              and f.folder.id in (select d.id from LibraryFolder d where d.library.id = :libraryId)""")
    int unlinkActive(@Param("libraryId") long libraryId);

    @Query("""
            select f.id, f.mediaItemId, f.relativePath from MediaFile f
            where f.folder.id = :folderId and f.mediaItemId is not null
              and f.status = app.nexus.library.internal.MediaFile.Status.ACTIVE""")
    List<Object[]> findActiveLinksInFolder(@Param("folderId") long folderId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update MediaFile f set f.mediaItemId = null where f.id in :ids")
    int unlink(@Param("ids") Collection<Long> ids);
}
