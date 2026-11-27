package br.com.capitulando.model;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "collection_revisions")
public class CollectionRevision {
    @Id
    @Column(length = 120)
    private String id;
    @Column(name = "profile_id", nullable = false)
    private UUID profileId;
    @Column(nullable = false, length = 10)
    private String section;
    @Column(nullable = false)
    private long revision;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    public UUID getProfileId() {
        return profileId;
    }

    public void setProfileId(UUID value) {
        profileId = value;
    }

    public String getSection() {
        return section;
    }

    public void setSection(String value) {
        section = value;
    }

    public long getRevision() {
        return revision;
    }

    public void setRevision(long value) {
        revision = value;
    }
}
