package edu.hitms.dms;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import static org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class DocumentService {
    record Summary(UUID id, String title, String tags, String owner, boolean restricted, int currentVersion,
                   String format, OffsetDateTime updatedAt, AccessControl.Permissions permissions) {}
    record Page(List<Summary> items, boolean hasMore) {}
    record Metadata(@NotBlank @Size(max = 160) String title, @Size(max = 400) String tags, boolean restricted) {}
    record Grant(String username, boolean canEdit) {}
    record Detail(Summary document, List<RevisionFactory.Revision> revisions, List<Grant> grants) {}
    record Download(String filename, byte[] bytes) {}
    private record StoredRevision(RevisionFactory.Revision metadata, String text) {}
    private static final int PAGE_SIZE = 25;

    private final DocumentRepository documents;
    private final AccessControl access;
    private final RevisionFactory revisions;
    private final AuditTrail audit;
    private final JdbcTemplate db;

    DocumentService(DocumentRepository documents, AccessControl access, RevisionFactory revisions, AuditTrail audit, JdbcTemplate db) {
        this.documents = documents;
        this.access = access;
        this.revisions = revisions;
        this.audit = audit;
        this.db = db;
    }

    Page search(Accounts.Person person, String query, String tag, String author, String format,
                LocalDate from, LocalDate to, int page) {
        if (page < 0 || page > 10_000 || (from != null && to != null && from.isAfter(to))) {
            throw new ResponseStatusException(BAD_REQUEST, "Invalid page or date range");
        }
        var sql = new StringBuilder("""
            SELECT d.id, d.title, d.tags, d.owner, d.restricted, d.current_version, d.format, d.updated_at,
                   a.username IS NOT NULL AS granted, COALESCE(a.can_edit, false) AS can_edit
            FROM documents d LEFT JOIN document_access a ON a.document_id = d.id AND a.username = ?
            WHERE NOT d.deleted AND (? OR d.owner = ? OR NOT d.restricted OR a.username IS NOT NULL)
            """);
        var params = new ArrayList<>(List.of((Object) person.username(), person.admin(), person.username()));
        filter(sql, params, "d.search_vector @@ websearch_to_tsquery('simple', ?)", query);
        filter(sql, params, "EXISTS (SELECT 1 FROM unnest(string_to_array(d.tags, ',')) AS t(tag) WHERE lower(trim(t.tag)) = lower(?))", tag);
        filter(sql, params, "lower(d.owner) = lower(?)", author);
        filter(sql, params, "lower(d.format) = lower(?)", format);
        if (from != null) {
            sql.append(" AND d.created_at >= ?");
            params.add(from.atStartOfDay().atOffset(ZoneOffset.UTC));
        }
        if (to != null) {
            sql.append(" AND d.created_at < ?");
            params.add(to.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC));
        }
        sql.append(" ORDER BY d.updated_at DESC, d.id LIMIT ? OFFSET ?");
        params.add(PAGE_SIZE + 1);
        params.add(page * PAGE_SIZE);
        var hits = db.query(sql.toString(), (row, index) -> {
            var owner = row.getString("owner");
            var restricted = row.getBoolean("restricted");
            var permissions = access.permissions(owner, restricted, person, row.getBoolean("granted"), row.getBoolean("can_edit"));
            return new Summary(row.getObject("id", UUID.class), row.getString("title"), row.getString("tags"),
                owner, restricted, row.getInt("current_version"), row.getString("format"),
                row.getObject("updated_at", OffsetDateTime.class), permissions);
        }, params.toArray());
        return new Page(hits.subList(0, Math.min(PAGE_SIZE, hits.size())), hits.size() > PAGE_SIZE);
    }

    @Transactional
    Summary create(Accounts.Person person, Metadata metadata, FileProcessor.FileData file) {
        var at = now();
        var doc = new Document();
        doc.id = UUID.randomUUID();
        doc.owner = person.username();
        doc.createdAt = at;
        doc.updatedAt = at;
        applyMetadata(doc, metadata);
        applyRevision(doc, 1, file.format(), file.text(), at);
        var saved = documents.saveAndFlush(doc);
        storeFile(file);
        addRevision(saved.id, revisions.upload(1, file, person, at), file.text());
        audit.record("UPLOAD", person, saved.id, file.filename());
        return summary(saved, access.permissions(saved, person));
    }

    @Transactional
    Detail detail(Accounts.Person person, UUID id) {
        var doc = find(id);
        var permissions = readable(doc, person);
        var versions = db.query("SELECT * FROM revisions WHERE document_id = ? ORDER BY version_number DESC",
            (row, index) -> readRevision(row), id);
        var grants = permissions.manage() ? db.query("""
            SELECT username, can_edit FROM document_access WHERE document_id = ? ORDER BY username
            """, (row, index) -> new Grant(row.getString("username"), row.getBoolean("can_edit")), id) : List.<Grant>of();
        audit.record("VIEW", person, id, "");
        return new Detail(summary(doc, permissions), versions, grants);
    }

    void checkEdit(Accounts.Person person, UUID id) {
        require(readable(find(id), person).edit());
    }

    @Transactional
    Summary newRevision(Accounts.Person person, UUID id, FileProcessor.FileData file) {
        var doc = lock(id);
        var permissions = readable(doc, person);
        require(permissions.edit());
        var at = now();
        var version = doc.currentVersion + 1;
        storeFile(file);
        addRevision(id, revisions.upload(version, file, person, at), file.text());
        applyRevision(doc, version, file.format(), file.text(), at);
        audit.record("ADD_VERSION", person, id, "Version " + version + " · " + file.filename());
        return summary(doc, permissions);
    }

    @Transactional
    Summary restore(Accounts.Person person, UUID id, int version) {
        var doc = lock(id);
        var permissions = readable(doc, person);
        require(permissions.edit());
        var source = revision(id, version);
        var at = now();
        var next = doc.currentVersion + 1;
        var restored = revisions.restore(next, source.metadata(), person, at);
        addRevision(id, restored, source.text());
        applyRevision(doc, next, restored.format(), source.text(), at);
        audit.record("RESTORE", person, id, "Version " + version + " restored as version " + next);
        return summary(doc, permissions);
    }

    @Transactional
    Download download(Accounts.Person person, UUID id, int version) {
        readable(find(id), person);
        var revision = revision(id, version).metadata();
        var bytes = db.queryForObject("SELECT content FROM file_objects WHERE sha256 = ?", byte[].class, revision.sha256());
        if (bytes == null || !revision.sha256().equals(FileProcessor.sha256(bytes))) {
            throw new ResponseStatusException(INTERNAL_SERVER_ERROR, "Stored file failed its integrity check");
        }
        audit.record("DOWNLOAD", person, id, "Version " + version);
        return new Download(revision.filename(), bytes);
    }

    @Transactional
    Summary update(Accounts.Person person, UUID id, Metadata metadata) {
        var doc = lock(id);
        var permissions = readable(doc, person);
        require(permissions.edit());
        if (doc.restricted != metadata.restricted()) require(permissions.manage());
        applyMetadata(doc, metadata);
        doc.updatedAt = now();
        audit.record("UPDATE_METADATA", person, id, doc.title);
        return summary(doc, permissions);
    }

    @Transactional
    void delete(Accounts.Person person, UUID id) {
        var doc = lock(id);
        require(readable(doc, person).manage());
        doc.deleted = true;
        audit.record("DELETE", person, id, doc.title);
    }

    @Transactional
    void changeGrant(Accounts.Person person, UUID id, String username, Boolean canEdit) {
        var doc = lock(id);
        require(readable(doc, person).manage());
        if (username.equals(doc.owner)) throw new ResponseStatusException(BAD_REQUEST, "The owner already has access");
        var roles = db.queryForList("SELECT role FROM accounts WHERE username = ?", String.class, username);
        if (roles.isEmpty()) throw new ResponseStatusException(NOT_FOUND, "Account not found");
        if (canEdit == null) {
            db.update("DELETE FROM document_access WHERE document_id = ? AND username = ?", id, username);
            audit.record("REVOKE_ACCESS", person, id, username);
        } else {
            if (canEdit && roles.getFirst().equals("VIEWER")) {
                throw new ResponseStatusException(BAD_REQUEST, "Viewer accounts can only be given read access");
            }
            db.update("""
                INSERT INTO document_access VALUES (?, ?, ?)
                ON CONFLICT (document_id, username) DO UPDATE SET can_edit = excluded.can_edit
                """, id, username, canEdit);
            audit.record("GRANT_ACCESS", person, id, username + (canEdit ? " (edit)" : " (read)"));
        }
    }

    private Document find(UUID id) {
        return documents.findByIdAndDeletedFalse(id).orElseThrow(DocumentService::missing);
    }

    private Document lock(UUID id) {
        return documents.findLockedByIdAndDeletedFalse(id).orElseThrow(DocumentService::missing);
    }

    private AccessControl.Permissions readable(Document doc, Accounts.Person person) {
        var permissions = access.permissions(doc, person);
        if (!permissions.read()) throw missing();
        return permissions;
    }

    private StoredRevision revision(UUID id, int number) {
        return db.query("SELECT * FROM revisions WHERE document_id = ? AND version_number = ?",
            (row, index) -> new StoredRevision(readRevision(row), row.getString("extracted_text")),
            id, number).stream().findFirst().orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Version not found"));
    }

    private void storeFile(FileProcessor.FileData file) {
        db.update("INSERT INTO file_objects VALUES (?, ?) ON CONFLICT (sha256) DO NOTHING", file.sha256(), file.bytes());
    }

    private void addRevision(UUID id, RevisionFactory.Revision revision, String text) {
        db.update("""
            INSERT INTO revisions (id, document_id, version_number, filename, format, size_bytes, sha256,
                extracted_text, author, created_at, restored_from) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, revision.id(), id, revision.version(), revision.filename(), revision.format(), revision.sizeBytes(),
            revision.sha256(), text, revision.author(), revision.createdAt(), revision.restoredFrom());
    }

    private static RevisionFactory.Revision readRevision(ResultSet row) throws SQLException {
        return new RevisionFactory.Revision(row.getObject("id", UUID.class), row.getInt("version_number"),
            row.getString("filename"), row.getString("format"), row.getLong("size_bytes"), row.getString("sha256"),
            row.getString("author"), row.getObject("created_at", OffsetDateTime.class),
            row.getObject("restored_from", Integer.class));
    }

    private static void filter(StringBuilder sql, List<Object> params, String clause, String value) {
        if (value != null && !value.isBlank()) {
            sql.append(" AND ").append(clause);
            params.add(value.trim());
        }
    }

    private static void applyMetadata(Document doc, Metadata metadata) {
        doc.title = metadata.title().trim();
        doc.tags = metadata.tags() == null ? "" : metadata.tags().trim();
        doc.restricted = metadata.restricted();
    }

    private static void applyRevision(Document doc, int version, String format, String text, OffsetDateTime at) {
        doc.currentVersion = version;
        doc.format = format;
        doc.extractedText = text;
        doc.updatedAt = at;
    }

    private static Summary summary(Document doc, AccessControl.Permissions permissions) {
        return new Summary(doc.id, doc.title, doc.tags, doc.owner, doc.restricted, doc.currentVersion,
            doc.format, doc.updatedAt, permissions);
    }

    private static void require(boolean allowed) {
        if (!allowed) throw new ResponseStatusException(FORBIDDEN);
    }

    private static ResponseStatusException missing() {
        return new ResponseStatusException(NOT_FOUND, "Document not found");
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
