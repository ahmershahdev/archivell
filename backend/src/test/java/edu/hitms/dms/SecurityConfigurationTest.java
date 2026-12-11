package edu.hitms.dms;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;

class SecurityConfigurationTest {
    private final SecurityConfiguration config = new SecurityConfiguration();
    private final JdbcTemplate db = mock(JdbcTemplate.class);
    private final UUID session = UUID.randomUUID();

    @Test
    void demoGeneratesIndependentSigningKeys() {
        var first = config.signingKey("", true, "dms-local");
        var second = config.signingKey("", true, "dms-local");
        assertEquals("HmacSHA256", first.getAlgorithm());
        assertEquals(32, first.getEncoded().length);
        assertFalse(java.util.Arrays.equals(first.getEncoded(), second.getEncoded()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "dms-local"})
    void productionRejectsTheDemoDatabasePassword(String password) {
        assertThrows(IllegalArgumentException.class, () -> config.signingKey("x".repeat(32), false, password));
    }

    @ParameterizedTest
    @ValueSource(strings = {"too-short", "local-dms-demo-signing-key-change-before-deployment"})
    void rejectsInvalidProductionSigningKeys(String secret) {
        assertThrows(IllegalArgumentException.class, () -> config.signingKey(secret, false, "configured-database"));
    }

    @Test
    void acceptsAValidTokenOnlyWhileItsSessionIsActive() {
        when(db.queryForObject(anyString(), eq(Boolean.class), eq(session), eq("account"),
            any(OffsetDateTime.class))).thenReturn(true, false, null);
        var key = config.signingKey("configured-signing-key-for-a-test-" + UUID.randomUUID(), false, "configured-database");
        var encoded = token(config.jwtEncoder(key), SecurityConfiguration.ISSUER, session.toString());
        var decoder = config.jwtDecoder(key, db);

        assertEquals("account", decoder.decode(encoded).getSubject());
        assertThrows(JwtValidationException.class, () -> decoder.decode(encoded));
        assertThrows(JwtValidationException.class, () -> decoder.decode(encoded));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "malformed-session-id")
    void rejectsAMissingOrMalformedSessionIdBeforeQuerying(String id) {
        var key = config.signingKey("", true, "dms-local");
        var encoded = token(config.jwtEncoder(key), SecurityConfiguration.ISSUER, id);

        assertThrows(JwtValidationException.class, () -> config.jwtDecoder(key, db).decode(encoded));
        verifyNoInteractions(db);
    }

    @Test
    void rejectsInvalidIssuerBeforeLookingUpTheSession() {
        var key = config.signingKey("", true, "dms-local");
        var encoded = token(config.jwtEncoder(key), "other-service", session.toString());

        assertThrows(JwtValidationException.class, () -> config.jwtDecoder(key, db).decode(encoded));
        verifyNoInteractions(db);
    }

    private String token(JwtEncoder encoder, String issuer, String id) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(issuer).subject("account")
            .issuedAt(now).expiresAt(now.plusSeconds(120));
        if (id != null) claims.id(id);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims.build()))
            .getTokenValue();
    }
}
