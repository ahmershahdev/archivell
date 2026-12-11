package edu.hitms.dms;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import io.swagger.v3.oas.annotations.OpenAPIDefinition;
import io.swagger.v3.oas.annotations.enums.SecuritySchemeType;
import io.swagger.v3.oas.annotations.info.Contact;
import io.swagger.v3.oas.annotations.info.Info;
import io.swagger.v3.oas.annotations.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
@OpenAPIDefinition(info = @Info(title = "Archivell API", version = "1.0",
    description = "Documents, revisions, approvals, accounts, and audit records.",
    contact = @Contact(name = "Syed Ahmer Shah", url = "https://ahmershah.dev/", email = "support@ahmershah.dev")))
@SecurityScheme(name = "bearerAuth", type = SecuritySchemeType.HTTP, scheme = "bearer", bearerFormat = "JWT")
class SecurityConfiguration {
    static final String ISSUER = "hitms-dms";

    @Bean
    SecretKey signingKey(@Value("${dms.jwt-secret}") String secret, @Value("${dms.demo}") boolean demo,
                         @Value("${spring.datasource.password}") String databasePassword) {
        if (!demo && (databasePassword.isBlank() || databasePassword.equals("dms-local"))) {
            throw new IllegalArgumentException("Set a unique database password when demo mode is disabled");
        }
        if (demo && secret.isBlank()) {
            var generated = new byte[32];
            new SecureRandom().nextBytes(generated);
            return new SecretKeySpec(generated, "HmacSHA256");
        }
        var bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32 || secret.equals("local-dms-demo-" + "signing-key-change-before-deployment")) {
            throw new IllegalArgumentException("DMS_JWT_SECRET must contain at least 32 bytes of a unique secret");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    JwtEncoder jwtEncoder(SecretKey key) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean
    JwtDecoder jwtDecoder(SecretKey key, JdbcTemplate db) {
        var decoder = NimbusJwtDecoder.withSecretKey(key).build();
        var standard = JwtValidators.createDefaultWithIssuer(ISSUER);
        decoder.setJwtValidator(jwt -> {
            var result = standard.validate(jwt);
            if (result.hasErrors()) return result;
            try {
                var id = UUID.fromString(jwt.getId());
                var now = OffsetDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
                var active = db.queryForObject("""
                    SELECT EXISTS (
                        SELECT 1 FROM login_sessions s JOIN accounts a ON a.username = s.username
                        WHERE s.id = ? AND s.username = ? AND s.expires_at > ? AND a.disabled_at IS NULL
                        AND (a.expires_at IS NULL OR a.expires_at > statement_timestamp())
                    )
                    """, Boolean.class, id, jwt.getSubject(), now);
                if (Boolean.TRUE.equals(active)) return OAuth2TokenValidatorResult.success();
            } catch (IllegalArgumentException | NullPointerException ignored) {
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Session expired", null));
        });
        return decoder;
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain security(HttpSecurity http) throws Exception {
        // The API accepts explicit Authorization headers and never authenticates from cookies.
        return http.csrf(csrf -> csrf.disable())
            .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .authorizeHttpRequests(rules -> rules
                .requestMatchers("/api/auth/login", "/api/health", "/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html", "/error").permitAll()
                .anyRequest().authenticated())
            .oauth2ResourceServer(oauth -> oauth.jwt(jwt -> {}))
            .build();
    }
}
