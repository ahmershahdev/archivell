package edu.hitms.dms;

import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpStatus;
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
class Accounts {
    enum Role { ADMIN, EDITOR, VIEWER }
    record Person(String username, Role role) {
        boolean admin() { return role == Role.ADMIN; }
    }
    record Credential(Person person, String hash) {}
    record Login(@NotBlank String username, @NotBlank String password) {}
    record NewAccount(@NotBlank String username, @NotBlank String password, @NotNull Role role) {}
    record Token(String token, Person account) {}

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
    Object health() {
        db.queryForObject("SELECT 1", Integer.class);
        return java.util.Map.of("status", "ok");
    }

    @PostMapping("/api/auth/login")
    @Transactional
    Token login(@RequestBody @Valid Login form) {
        if (form.password().getBytes(StandardCharsets.UTF_8).length > 72) throw invalidLogin();
        var credential = credential(normalize(form.username()));
        if (!passwords.matches(form.password(), credential == null ? missingAccountHash : credential.hash())
                || credential == null) {
            throw invalidLogin();
        }
        var user = credential.person();
        var now = OffsetDateTime.now(ZoneOffset.UTC);
        var expires = now.plusHours(4);
        var session = UUID.randomUUID();
        db.update("DELETE FROM login_sessions WHERE expires_at <= ?", now);
        db.update("INSERT INTO login_sessions VALUES (?, ?, ?)", session, user.username(), expires);
        var claims = JwtClaimsSet.builder().issuer(SecurityConfiguration.ISSUER).subject(user.username())
            .id(session.toString()).issuedAt(now.toInstant()).expiresAt(expires.toInstant()).build();
        var token = tokens.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
        audit.record("SIGN_IN", user, null, "");
        return new Token(token.getTokenValue(), user);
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
    List<Person> list(@AuthenticationPrincipal Jwt jwt) {
        var actor = person(jwt);
        if (actor.role() == Role.VIEWER) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return db.query("SELECT username, role FROM accounts ORDER BY username",
            (row, index) -> new Person(row.getString("username"), Role.valueOf(row.getString("role"))));
    }

    @PostMapping("/api/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    @SecurityRequirement(name = "bearerAuth")
    @Transactional
    Person create(@AuthenticationPrincipal Jwt jwt, @RequestBody @Valid NewAccount form) {
        var actor = person(jwt);
        requireAdmin(actor);
        var name = normalize(form.username());
        if (!name.matches("[a-z0-9][a-z0-9_.-]{2,79}")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use 3–80 letters, numbers, dots, dashes or underscores");
        }
        if (insert(name, form.password(), form.role()) == 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        audit.record("CREATE_ACCOUNT", actor, null, name + " (" + form.role() + ")");
        return new Person(name, form.role());
    }

    @Bean
    ApplicationRunner bootstrap(@Value("${dms.demo}") boolean demo, @Value("${dms.admin-password}") String admin) {
        return args -> {
            if (demo) {
                insert("admin", "AdminDemo123!", Role.ADMIN);
                insert("editor", "EditorDemo123!", Role.EDITOR);
                insert("viewer", "ViewerDemo123!", Role.VIEWER);
            } else if (!admin.isBlank()) {
                insert("admin", admin, Role.ADMIN);
            } else if (!Boolean.TRUE.equals(db.queryForObject(
                    "SELECT EXISTS (SELECT 1 FROM accounts WHERE role = 'ADMIN')", Boolean.class))) {
                throw new IllegalStateException("Set DMS_ADMIN_PASSWORD to create the initial admin account");
            }
        };
    }

    Person person(Jwt jwt) {
        var found = credential(jwt.getSubject());
        if (found == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return found.person();
    }

    static void requireAdmin(Person actor) {
        if (!actor.admin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }

    private Credential credential(String username) {
        return db.query("SELECT username, role, password_hash FROM accounts WHERE username = ?",
            (row, index) -> new Credential(new Person(row.getString("username"),
                Role.valueOf(row.getString("role"))), row.getString("password_hash")), username)
            .stream().findFirst().orElse(null);
    }

    private int insert(String username, String password, Role role) {
        if (password.length() < 10 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use at least 10 characters and at most 72 UTF-8 bytes");
        }
        return db.update("INSERT INTO accounts VALUES (?, ?, ?) ON CONFLICT (username) DO NOTHING",
            username, passwords.encode(password), role.name());
    }

    private static String normalize(String name) {
        return name.trim().toLowerCase(Locale.ROOT);
    }

    private static ResponseStatusException invalidLogin() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
    }
}
