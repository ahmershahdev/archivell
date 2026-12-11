package edu.hitms.dms;

import java.time.OffsetDateTime;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "documents")
class Document {
    @Id UUID id;
    String title;
    String tags;
    String owner;
    boolean restricted;
    boolean requiresApproval;
    boolean deleted;
    int currentVersion;
    OffsetDateTime createdAt;
    OffsetDateTime updatedAt;
    String format;
    String extractedText;

    protected Document() {}
}
