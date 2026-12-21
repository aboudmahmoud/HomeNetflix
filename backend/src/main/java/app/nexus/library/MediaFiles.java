package app.nexus.library;

import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import app.nexus.library.internal.Library;
import app.nexus.library.internal.MediaFile;
import app.nexus.library.internal.MediaFileRepository;
import app.nexus.library.internal.MediaStream;
import app.nexus.library.internal.MediaStreamRepository;

/** Read access to the media-file inventory and the one write the catalog needs: linking a file to a title. */
@Service
public class MediaFiles {

    private final MediaFileRepository files;
    private final MediaStreamRepository streams;
    private final Subtitles subtitles;

    MediaFiles(MediaFileRepository files, MediaStreamRepository streams, Subtitles subtitles) {
        this.files = files;
        this.streams = streams;
        this.subtitles = subtitles;
    }

    /** A file as other modules see it. Never contains an absolute path. */
    public record FileView(long id, long libraryId, long libraryFolderId, ContentType contentType, Category libraryCategory,
                           String relativePath, long sizeBytes, String container, Long durationMs, Integer width,
                           Integer height, String videoCodec, Integer videoBitDepth, String hdrFormat,
                           String resolutionClass, String versionLabel, Long mediaItemId, Instant addedAt) {
    }

    public record StreamView(long id, String type, Integer index, String codec, String language, String title,
                             Integer channels, String channelLayout, boolean isDefault, boolean forced,
                             boolean hearingImpaired, Boolean textSubtitle, boolean external) {
    }

    @Transactional(readOnly = true)
    public List<FileView> unlinked(long libraryId) {
        return files.findUnlinked(libraryId).stream().map(MediaFiles::view).toList();
    }

    @Transactional(readOnly = true)
    public List<FileView> activeFilesForItems(Collection<Long> itemIds) {
        if (itemIds.isEmpty()) {
            return List.of();
        }
        return files.findActiveByItemIds(itemIds).stream().map(MediaFiles::view).toList();
    }

    @Transactional(readOnly = true)
    public Map<Long, List<StreamView>> streamsForFiles(Collection<Long> fileIds) {
        Map<Long, List<StreamView>> result = new LinkedHashMap<>();
        if (fileIds.isEmpty()) {
            return result;
        }
        for (MediaStream s : streams.findByMediaFileIdInOrderByMediaFileIdAscStreamIndexAsc(fileIds)) {
            result.computeIfAbsent(s.getMediaFileId(), id -> new java.util.ArrayList<>()).add(new StreamView(
                    s.getId(), s.getType().name(), s.getStreamIndex(), s.getCodec(), s.getLanguage(), s.getTitle(),
                    s.getChannels(), s.getChannelLayout(), s.isDefault(), s.isForced(), s.isHearingImpaired(),
                    s.getTextSubtitle(), s.getExternalRelativePath() != null));
        }
        // Subtitles added from a player come after the file's own tracks.
        subtitles.streams(fileIds).forEach((fileId, added) ->
                result.computeIfAbsent(fileId, id -> new java.util.ArrayList<>()).addAll(added));
        return result;
    }

    @Transactional
    public void link(long fileId, long mediaItemId, String versionLabel) {
        files.findById(fileId).ifPresent(file -> {
            file.linkTo(mediaItemId);
            file.setVersionLabel(versionLabel);
        });
    }


    /**
     * Unlinks every present file of a library from its title so the catalog can identify them again (after the
     * name rules improved). Returns file id → the title it was linked to, so watch progress can follow the file.
     */
    @Transactional
    public Map<Long, Long> unlinkForReidentification(long libraryId) {
        Map<Long, Long> previous = new LinkedHashMap<>();
        for (Object[] row : files.findActiveLinks(libraryId)) {
            previous.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
        }
        files.unlinkActive(libraryId);
        return previous;
    }

    /**
     * Like {@link #unlinkForReidentification(long)}, for the present files of one library folder at or below
     * {@code path} ("/"-separated, relative to the folder; "" is the whole folder): a folder or file moved to another tab.
     */
    @Transactional
    public Map<Long, Long> unlinkForReidentification(long libraryFolderId, String path) {
        Map<Long, Long> previous = new LinkedHashMap<>();
        for (Object[] row : files.findActiveLinksInFolder(libraryFolderId)) {
            String p = ((String) row[2]).replace('\\', '/');
            if (path.isEmpty() || p.equals(path) || p.startsWith(path + "/")) {
                previous.put(((Number) row[0]).longValue(), ((Number) row[1]).longValue());
            }
        }
        List<Long> ids = List.copyOf(previous.keySet());
        for (int i = 0; i < ids.size(); i += 500) {
            files.unlink(ids.subList(i, Math.min(ids.size(), i + 500)));
        }
        return previous;
    }

    @Transactional(readOnly = true)
    public Map<Long, Long> links(Collection<Long> fileIds) {
        Map<Long, Long> result = new LinkedHashMap<>();
        files.findAllById(fileIds).forEach(f -> {
            if (f.getMediaItemId() != null) {
                result.put(f.getId(), f.getMediaItemId());
            }
        });
        return result;
    }

    private static FileView view(MediaFile f) {
        Library library = f.getFolder().getLibrary();
        return new FileView(f.getId(), library.getId(), f.getFolder().getId(), library.getContentType(), library.effectiveCategory(),
                f.getRelativePath(), f.getSizeBytes(), f.getContainer(), f.getDurationMs(), f.getWidth(), f.getHeight(),
                f.getVideoCodec(), f.getVideoBitDepth(), f.getHdrFormat(), f.getResolutionClass(), f.getVersionLabel(),
                f.getMediaItemId(), f.getAddedAt());
    }
}
