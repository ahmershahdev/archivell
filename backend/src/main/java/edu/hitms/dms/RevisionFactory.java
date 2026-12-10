package edu.hitms.dms;

import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
class RevisionFactory {
    record Revision(UUID id, int version, String filename, String format, long sizeBytes, String sha256,
                    String author, OffsetDateTime createdAt, Integer restoredFrom) {}

    Revision upload(int version, FileProcessor.FileData file, Accounts.Person actor, OffsetDateTime at) {
        return new Revision(UUID.randomUUID(), version, file.filename(), file.format(), file.bytes().length,
            file.sha256(), actor.username(), at, null);
    }

    Revision restore(int version, Revision source, Accounts.Person actor, OffsetDateTime at) {
        return new Revision(UUID.randomUUID(), version, source.filename(), source.format(), source.sizeBytes(),
            source.sha256(), actor.username(), at, source.version());
    }
}
