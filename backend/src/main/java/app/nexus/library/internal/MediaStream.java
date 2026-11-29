package app.nexus.library.internal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A video/audio/subtitle track: embedded (stream_index set) or a sidecar subtitle file next to the video. */
@Entity
@Table(name = "media_streams")
public class MediaStream {

    public enum Type { VIDEO, AUDIO, SUBTITLE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "media_file_id", nullable = false, updatable = false)
    private Long mediaFileId;

    @Column(name = "stream_index")
    private Integer streamIndex;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Type type;

    @Column(nullable = false)
    private String codec;
    private String profile;
    private String language;
    private String title;
    private Integer channels;
    @Column(name = "channel_layout")
    private String channelLayout;
    @Column(name = "sample_rate")
    private Integer sampleRate;
    private Long bitrate;
    @Column(name = "is_default", nullable = false)
    private boolean isDefault;
    @Column(name = "is_forced", nullable = false)
    private boolean forced;
    @Column(name = "is_hearing_impaired", nullable = false)
    private boolean hearingImpaired;
    @Column(name = "is_text_subtitle")
    private Boolean textSubtitle;
    @Column(name = "external_relative_path")
    private String externalRelativePath;

    protected MediaStream() {
        // JPA
    }

    public static MediaStream embedded(long mediaFileId, ProbeResult.Track track) {
        MediaStream s = new MediaStream();
        s.mediaFileId = mediaFileId;
        s.streamIndex = track.index();
        s.type = track.type();
        s.codec = track.codec();
        s.profile = track.profile();
        s.language = track.language();
        s.title = track.title();
        s.channels = track.channels();
        s.channelLayout = track.channelLayout();
        s.sampleRate = track.sampleRate();
        s.bitrate = track.bitrate();
        s.isDefault = track.isDefault();
        s.forced = track.forced();
        s.hearingImpaired = track.hearingImpaired();
        s.textSubtitle = track.type() == Type.SUBTITLE ? ProbeResult.isTextSubtitle(track.codec()) : null;
        return s;
    }

    public static MediaStream sidecar(long mediaFileId, SidecarSubtitles.Sidecar sidecar) {
        MediaStream s = new MediaStream();
        s.mediaFileId = mediaFileId;
        s.type = Type.SUBTITLE;
        s.codec = sidecar.codec();
        s.language = sidecar.language();
        s.forced = sidecar.forced();
        s.hearingImpaired = sidecar.hearingImpaired();
        s.textSubtitle = true;
        s.externalRelativePath = sidecar.relativePath();
        return s;
    }

    public Long getId() { return id; }
    public Long getMediaFileId() { return mediaFileId; }
    public Integer getStreamIndex() { return streamIndex; }
    public Type getType() { return type; }
    public String getCodec() { return codec; }
    public String getProfile() { return profile; }
    public String getLanguage() { return language; }
    public String getTitle() { return title; }
    public Integer getChannels() { return channels; }
    public String getChannelLayout() { return channelLayout; }
    public Integer getSampleRate() { return sampleRate; }
    public boolean isDefault() { return isDefault; }
    public boolean isForced() { return forced; }
    public boolean isHearingImpaired() { return hearingImpaired; }
    public Boolean getTextSubtitle() { return textSubtitle; }
    public String getExternalRelativePath() { return externalRelativePath; }
}
