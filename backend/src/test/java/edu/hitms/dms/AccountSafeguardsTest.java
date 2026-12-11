package edu.hitms.dms;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.server.ResponseStatusException;

class AccountSafeguardsTest {
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final AuditTrail audit = mock(AuditTrail.class);
    private final UUID session = UUID.randomUUID();
    private final Jwt jwt = Jwt.withTokenValue("session").header("alg", "HS256").subject("admin")
        .jti(session.toString()).build();
    private final SecurityConfiguration security = new SecurityConfiguration();
    private final Accounts accounts = new Accounts(db, passwords,
        security.jwtEncoder(security.signingKey("", true, "dms-local")), audit);

    @Test
    void provisionsAnAdminOnFirstProductionBoot() throws Exception {
        when(db.queryForObject(anyString(), eq(Integer.class))).thenReturn(0);
        when(passwords.encode("Workspace123!")).thenReturn("hash");
        when(db.update(anyString(), eq("admin"), eq("admin"), eq("hash"), eq("ADMIN"), isNull())).thenReturn(1);

        accounts.bootstrap(false, "Workspace123!").run(null);

        verify(db).update(contains("INSERT INTO accounts"), eq("admin"), eq("admin"), eq("hash"), eq("ADMIN"), isNull());
    }

    @Test
    void rejectsProductionBootstrapWithoutAnAdminOrAUsableInitialPassword() {
        when(db.queryForObject(anyString(), eq(Integer.class))).thenReturn(0);
        assertThrows(IllegalStateException.class, () -> accounts.bootstrap(false, "").run(null));
        assertThrows(IllegalStateException.class, () -> accounts.bootstrap(false, "Workspace123!").run(null));
    }

    @Test
    void upgradesAnOutdatedPasswordHashWhenSigningIn() throws SQLException {
        loadAdmin();
        when(passwords.upgradeEncoding("stored-hash")).thenReturn(true);
        when(passwords.encode("Workspace123!")).thenReturn("upgraded-hash");

        assertEquals("admin", accounts.login(new Accounts.Login("Admin", "Workspace123!")).account().username());
        verify(db).update(contains("SET password_hash"), eq("upgraded-hash"), eq("admin"));
    }

    @Test
    void rejectsNoOpChangesAndInvalidUsernames() throws SQLException {
        loadAdmin();
        activeSession(true);
        assertStatus(HttpStatus.BAD_REQUEST, () -> accounts.updateCredentials(jwt,
            new Accounts.CredentialChange("Workspace123!", null, null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> accounts.updateCredentials(jwt,
            new Accounts.CredentialChange("Workspace123!", "two words", null)));
        assertStatus(HttpStatus.BAD_REQUEST, () -> accounts.updateCredentials(jwt,
            new Accounts.CredentialChange("Workspace123!", null, "too short")));
    }

    @Test
    void treatsARenameCollisionAsAConflict() throws SQLException {
        loadAdmin();
        activeSession(true);
        when(db.update(contains("SET login_name"), eq("new-name"), eq("stored-hash"), eq("admin")))
            .thenThrow(new DuplicateKeyException("Login name already exists"));
        assertStatus(HttpStatus.CONFLICT, () -> accounts.updateCredentials(jwt,
            new Accounts.CredentialChange("Workspace123!", "new-name", null)));
    }

    @Test
    void preventsWritesAfterSessionRevocationAndRequiresThePersonalDeactivationPath() throws SQLException {
        loadAdmin();
        activeSession(false);
        assertStatus(HttpStatus.UNAUTHORIZED, () -> accounts.updateCredentials(jwt,
            new Accounts.CredentialChange("Workspace123!", "new-name", null)));
        activeSession(true);
        assertStatus(HttpStatus.BAD_REQUEST, () -> accounts.deactivateOther(jwt, "admin",
            new Accounts.Reauthenticate("Workspace123!")));
    }

    private void loadAdmin() throws SQLException {
        var row = mock(ResultSet.class);
        when(row.getString("username")).thenReturn("admin");
        when(row.getString("login_name")).thenReturn("admin");
        when(row.getString("role")).thenReturn("ADMIN");
        when(row.getString("password_hash")).thenReturn("stored-hash");
        when(db.query(anyString(), any(RowMapper.class), eq("admin")))
            .thenAnswer(invocation -> List.of(invocation.<RowMapper<?>>getArgument(1).mapRow(row, 0)));
        when(passwords.matches("Workspace123!", "stored-hash")).thenReturn(true);
    }

    private void activeSession(boolean active) {
        when(db.queryForObject(anyString(), eq(Boolean.class), eq(session), eq("admin"))).thenReturn(active);
    }

    private static void assertStatus(HttpStatus expected, Runnable call) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, call::run).getStatusCode());
    }
}
