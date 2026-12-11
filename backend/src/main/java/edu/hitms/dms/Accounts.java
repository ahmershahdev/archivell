package edu.hitms.dms;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Tag(name = "Accounts and sessions")
class Accounts {
    private static final class LastAdminException extends ResponseStatusException {
        LastAdminException() {
            super(HttpStatus.CONFLICT,
                "The workspace must keep an active admin. Create another admin account before deactivating this one.");
        }
    }

    enum Role { ADMIN, EDITOR, VIEWER }
    record Person(String username, Role role) {
        boolean admin() { return role == Role.ADMIN; }
    }
    record Profile(String username, Role role, OffsetDateTime expiresAt) {}
    record Credential(Person person, String loginName, String hash, OffsetDateTime expiresAt) {
        Profile profile() { return new Profile(loginName, person.role(), expiresAt); }
    }
    record Login(@NotBlank @Size(max = 80) String username, @NotBlank @Size(max = 72) String password) {}
    record NewAccount(@NotBlank @Size(max = 80) String username, @NotBlank @Size(max = 72) String password,
                      @NotNull Role role, OffsetDateTime expiresAt) {}
    record Availability(boolean available) {}
    record CredentialChange(@NotBlank @Size(max = 72) String currentPassword,
                            @Size(max = 80) String username, @Size(max = 72) String newPassword) {}
    record Reauthenticate(@NotBlank @Size(max = 72) String currentPassword) {}
    record Token(String token, Profile account) {}

    private final JdbcTemplate db;
    private final PasswordEncoder passwords;
    private final JwtEncoder tokens;
    private final AuditTrail audit;
    private final String missingAccountHash;

    Accounts(JdbcTemplate db, PasswordEncoder passwords, JwtEncoder tokens, AuditTrail audit) {
        this.db = db;
        this.passwords = passwords;
        this.tokens = tokens;
        this.audit = audit;
        missingAccountHash = passwords.encode(UUID.randomUUID().toString());
    }

    @GetMapping("/api/health")
    @Operation(tags = "System")
    Object health() {
        db.queryForObject("SELECT 1", Integer.class);
        return java.util.Map.of("status", "ok");
    }

    @PostMapping("/api/auth/login")
    @Transactional
    Token login(@RequestBody @Valid Login form) {
        if (form.password().getBytes(StandardCharsets.UTF_8).length > 72) throw invalidLogin();
        var credential = findByLogin(normalize(form.username()), true);
        if (!passwords.matches(form.password(), credential == null ? missingAccountHash : credential.hash())
                || credential == null) {
            throw invalidLogin();
        }
        var user = credential.person();
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var expires = now.plusHours(4);
        if (credential.expiresAt() != null && credential.expiresAt().isBefore(expires)) expires = credential.expiresAt();
        if (!expires.isAfter(now)) throw invalidLogin();
        if (passwords.upgradeEncoding(credential.hash())) {
            db.update("UPDATE accounts SET password_hash = ? WHERE username = ?", passwords.encode(form.password()), user.username());
        }
        var session = UUID.randomUUID();
        db.update("""
            DELETE FROM login_sessions WHERE id IN (
                SELECT id FROM login_sessions WHERE expires_at <= ? ORDER BY expires_at LIMIT 100 FOR UPDATE SKIP LOCKED
            )
            """, now);
        db.update("INSERT INTO login_sessions VALUES (?, ?, ?)", session, user.username(), expires);
        var claims = JwtClaimsSet.builder().issuer(SecurityConfiguration.ISSUER).subject(user.username())
            .id(session.toString()).issuedAt(now.toInstant()).expiresAt(expires.toInstant()).build();
        var token = tokens.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
        audit.record("SIGN_IN", user, null, "");
        return new Token(token.getTokenValue(), credential.profile());
    }

    @PostMapping("/api/auth/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirement(name = "bearerAuth")
    @Transactional
    void logout(@AuthenticationPrincipal Jwt jwt) {
        var actor = person(jwt);
        db.update("DELETE FROM login_sessions WHERE id = ?", UUID.fromString(jwt.getId()));
        audit.record("SIGN_OUT", actor, null, "");
    }

    @GetMapping("/api/accounts")
    @SecurityRequirement(name = "bearerAuth")
    List<Profile> list(@AuthenticationPrincipal Jwt jwt) {
        var actor = person(jwt);
        if (actor.role() == Role.VIEWER) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return db.query("""
            SELECT login_name, role, expires_at FROM accounts
            WHERE disabled_at IS NULL AND (expires_at IS NULL OR expires_at > statement_timestamp()) ORDER BY login_name
            """, (row, index) -> new Profile(row.getString("login_name"), Role.valueOf(row.getString("role")),
                row.getObject("expires_at", OffsetDateTime.class)));
    }

    @GetMapping("/api/accounts/availability")
    @SecurityRequirement(name = "bearerAuth")
    Availability availability(@AuthenticationPrincipal Jwt jwt, @RequestParam String username) {
        requireAdmin(person(jwt));
        var name = validName(username);
        var occupied = db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM accounts WHERE login_name = ?
                           UNION ALL SELECT 1 FROM retired_login_names WHERE login_name = ?)
            """, Boolean.class, name, name);
        return new Availability(!Boolean.TRUE.equals(occupied));
    }

    @PostMapping("/api/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearerAuth")
    @Transactional
    Profile create(@AuthenticationPrincipal Jwt jwt, @RequestBody @Valid NewAccount form) {
        var actor = lockedActor(jwt).person();
        requireAdmin(actor);
        var name = validName(form.username());
        if (form.expiresAt() != null && (form.role() == Role.ADMIN || !form.expiresAt().isAfter(OffsetDateTime.now()))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Set a future expiry for an editor or viewer only");
        }
        if (insert(UUID.randomUUID().toString(), name, form.password(), form.role(), form.expiresAt()) == 0) throw duplicateName();
        rejectRetiredName(name);
        audit.record("CREATE_ACCOUNT", actor, null, name + " (" + form.role() + ")");
        return new Profile(name, form.role(), form.expiresAt());
    }

    @PatchMapping("/api/account/credentials")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirement(name = "bearerAuth")
    @Transactional
    void updateCredentials(@AuthenticationPrincipal Jwt jwt, @RequestBody @Valid CredentialChange form) {
        var account = lockedRequester(jwt, form.currentPassword());
        var name = form.username() == null ? account.loginName() : validName(form.username());
        var renaming = !name.equals(account.loginName());
        if (!renaming && form.newPassword() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a new username or password");
        }
        if (renaming && findByLogin(name, false) != null) throw duplicateName();
        var hash = form.newPassword() == null ? account.hash() : encodePassword(form.newPassword());
        try {
            db.update("UPDATE accounts SET login_name = ?, password_hash = ? WHERE username = ?",
                name, hash, account.person().username());
        } catch (DuplicateKeyException conflict) {
            throw duplicateName();
        }
        if (renaming) {
            rejectRetiredName(name);
            db.update("INSERT INTO retired_login_names VALUES (?)", account.loginName());
        }
        revokeSessions(account.person().username());
        audit.record("CHANGE_CREDENTIALS", account.person(), null,
            name.equals(account.loginName()) ? "" : account.loginName() + " → " + name);
    }

    @PostMapping("/api/account/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirement(name = "bearerAuth")
    @Transactional
    void deactivateSelf(@AuthenticationPrincipal Jwt jwt, @RequestBody @Valid Reauthenticate form) {
        lockDeactivations();
        var actor = lockedRequester(jwt, form.currentPassword());
        deactivate(actor.person(), actor);
    }

    @PostMapping("/api/accounts/{username}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @SecurityRequirement(name = "bearerAuth")
    @Transactional
    void deactivateOther(@AuthenticationPrincipal Jwt jwt, @PathVariable String username,
                         @RequestBody @Valid Reauthenticate form) {
        requireAdmin(person(jwt));
        lockDeactivations();
        var actor = lockedRequester(jwt, form.currentPassword());
        requireAdmin(actor.person());
        var target = findByLogin(normalize(username), true);
        if (target == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Account not found");
        if (target.person().username().equals(actor.person().username())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use your personal account settings");
        }
        deactivate(actor.person(), target);
    }

    @ExceptionHandler(LastAdminException.class)
    ProblemDetail lastAdminConflict(LastAdminException failure) {
        return failure.getBody();
    }

    @Bean
    ApplicationRunner bootstrap(@Value("${dms.demo}") boolean demo, @Value("${dms.admin-password}") String admin) {
        return args -> {
            if (demo) {
                insert("admin", "admin", "AdminDemo123!", Role.ADMIN, null);
                insert("editor", "editor", "EditorDemo123!", Role.EDITOR, null);
                insert("viewer", "viewer", "ViewerDemo123!", Role.VIEWER, null);
            } else if (activeAdmins() == 0) {
                if (admin.isBlank() || insert("admin", "admin", admin, Role.ADMIN, null) == 0) {
                    throw new IllegalStateException("Set DMS_ADMIN_PASSWORD to create the initial admin account");
                }
            }
        };
    }

    Person person(Jwt jwt) {
        var found = findById(jwt.getSubject(), false);
        if (found == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return found.person();
    }

    static void requireAdmin(Person actor) {
        if (!actor.admin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private Credential lockedRequester(Jwt jwt, String password) {
        var actor = lockedActor(jwt);
        if (password.getBytes(StandardCharsets.UTF_8).length > 72 || !passwords.matches(password, actor.hash())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Current password is incorrect");
        }
        return actor;
    }

    private Credential lockedActor(Jwt jwt) {
        var actor = findById(jwt.getSubject(), true);
        var active = db.queryForObject("""
            SELECT EXISTS (SELECT 1 FROM login_sessions WHERE id = ? AND username = ? AND expires_at > now())
            """, Boolean.class, UUID.fromString(jwt.getId()), jwt.getSubject());
        if (actor == null || !Boolean.TRUE.equals(active)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Session expired");
        }
        return actor;
    }

    private void lockDeactivations() {
        // Serialize the last-admin check across concurrent removals, including across API instances.
        db.query("SELECT pg_advisory_xact_lock(246540103)", result -> {});
    }

    private int activeAdmins() {
        return db.queryForObject("SELECT count(*) FROM accounts WHERE role = 'ADMIN' AND disabled_at IS NULL", Integer.class);
    }

    private void deactivate(Person actor, Credential target) {
        if (target.person().admin() && activeAdmins() <= 1) {
            throw new LastAdminException();
        }
        var id = target.person().username();
        db.update("UPDATE accounts SET disabled_at = now(), password_hash = '' WHERE username = ?", id);
        revokeSessions(id);
        db.update("DELETE FROM document_access WHERE username = ?", id);
        audit.record("DEACTIVATE_ACCOUNT", actor, null, target.loginName());
    }

    private void revokeSessions(String id) {
        db.update("DELETE FROM login_sessions WHERE username = ?", id);
    }

    private void rejectRetiredName(String name) {
        if (Boolean.TRUE.equals(db.queryForObject(
            "SELECT EXISTS (SELECT 1 FROM retired_login_names WHERE login_name = ?)", Boolean.class, name))) {
            throw duplicateName();
        }
    }

    private Credential findById(String id, boolean lock) {
        return readCredential("username = ?", id, lock);
    }

    private Credential findByLogin(String name, boolean lock) {
        return readCredential("login_name = ?", name, lock);
    }

    private Credential readCredential(String predicate, String value, boolean lock) {
        var sql = """
            SELECT username, login_name, role, password_hash, expires_at FROM accounts
            WHERE disabled_at IS NULL AND (expires_at IS NULL OR expires_at > statement_timestamp()) AND
            """
            + predicate + (lock ? " FOR UPDATE" : "");
        return db.query(sql, (row, index) -> new Credential(new Person(row.getString("username"),
            Role.valueOf(row.getString("role"))), row.getString("login_name"), row.getString("password_hash"),
            row.getObject("expires_at", OffsetDateTime.class)), value)
            .stream().findFirst().orElse(null);
    }

    private String encodePassword(String password) {
        if (password.length() < 10 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use at least 10 characters and at most 72 UTF-8 bytes");
        }
        return passwords.encode(password);
    }

    private int insert(String id, String loginName, String password, Role role, OffsetDateTime expiresAt) {
        return db.update("""
            INSERT INTO accounts (username, login_name, password_hash, role, expires_at) VALUES (?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            """, id, loginName, encodePassword(password), role.name(), expiresAt);
    }

    private static String validName(String value) {
        var name = normalize(value);
        if (!name.matches("[a-z0-9][a-z0-9_.-]{2,79}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use 3–80 letters, numbers, dots, dashes or underscores");
        }
        return name;
    }

    private static ResponseStatusException duplicateName() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
    }

    private static String normalize(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private static ResponseStatusException invalidLogin() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
    }
}
