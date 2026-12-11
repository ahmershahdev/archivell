package edu.hitms.dms;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

class DocumentDownloadTest {
    private final DocumentRepository documents = mock(DocumentRepository.class);
    private final AccessControl access = mock(AccessControl.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final UUID id = UUID.randomUUID();
    private final Accounts.Person viewer = new Accounts.Person("viewer", Accounts.Role.VIEWER);
    private final DocumentService service = new DocumentService(documents, access, new RevisionFactory(), audit, db);
    private final String hash = FileProcessor.sha256("intact".getBytes(UTF_8));

    @BeforeEach
    void readableDocument() {
        var document = new Document();
        document.id = id;
        when(documents.findByIdAndDeletedFalse(id)).thenReturn(Optional.of(document));
        when(access.permissions(document, viewer)).thenReturn(new AccessControl.Permissions(true, false, false));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "corrupt")
    void doesNotSendOrAuditMissingOrCorruptFileBytes(String content) throws SQLException {
        publishedRevision();
        when(db.queryForObject(anyString(), eq(byte[].class), eq(hash)))
            .thenReturn(content == null ? null : content.getBytes(UTF_8));

        var failure = assertThrows(ResponseStatusException.class, () -> service.download(viewer, id, 1));
        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, failure.getStatusCode());
        assertEquals("Stored file failed its integrity check", failure.getReason());
        verifyNoInteractions(audit);
    }

    @Test
    void returns404WhenTheRevisionDoesNotExist() {
        when(db.query(anyString(), any(RowMapper.class), eq(id), eq(1))).thenReturn(List.of());

        var failure = assertThrows(ResponseStatusException.class, () -> service.download(viewer, id, 1));
        assertEquals(HttpStatus.NOT_FOUND, failure.getStatusCode());
        verifyNoInteractions(audit);
    }

    private void publishedRevision() throws SQLException {
        var row = mock(ResultSet.class);
        when(row.getString("review_status")).thenReturn("PUBLISHED");
        when(row.getString("sha256")).thenReturn(hash);
        when(db.query(anyString(), any(RowMapper.class), eq(id), eq(1)))
            .thenAnswer(invocation -> List.of(invocation.<RowMapper<?>>getArgument(1).mapRow(row, 0)));
    }
}
