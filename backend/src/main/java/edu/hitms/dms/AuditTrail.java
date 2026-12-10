package edu.hitms.dms;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Component
class AuditTrail {
    record Event(String action, String actor, UUID documentId, String detail) {}
    record Entry(long id, String action, String actor, UUID documentId, String detail, OffsetDateTime occurredAt) {}

    private final ApplicationEventPublisher events;
    private final JdbcTemplate db;

    AuditTrail(ApplicationEventPublisher events, JdbcTemplate db) {
        this.events = events;
        this.db = db;
    }

    void record(String action, Accounts.Person actor, UUID id, String detail) {
        events.publishEvent(new Event(action, actor.username(), id, detail));
    }

    @EventListener
    void persist(Event event) {
        db.update("""
            INSERT INTO audit_events (action, actor, document_id, detail, occurred_at)
            VALUES (?, ?, ?, ?, now())
            """, event.action(), event.actor(), event.documentId(), event.detail());
    }

    List<Entry> recent() {
        return db.query("""
            SELECT id, action, actor, document_id, detail, occurred_at FROM audit_events
            ORDER BY occurred_at DESC, id DESC LIMIT 200
            """, (row, index) -> new Entry(row.getLong("id"), row.getString("action"),
            row.getString("actor"), row.getObject("document_id", UUID.class), row.getString("detail"),
            row.getObject("occurred_at", OffsetDateTime.class)));
    }
}

@RestController
@SecurityRequirement(name = "bearerAuth")
class AuditController {
    private final Accounts accounts;
    private final AuditTrail audit;

    AuditController(Accounts accounts, AuditTrail audit) {
        this.accounts = accounts;
        this.audit = audit;
    }

    @GetMapping("/api/audit")
    List<AuditTrail.Entry> recent(@AuthenticationPrincipal Jwt jwt) {
        Accounts.requireAdmin(accounts.person(jwt));
        return audit.recent();
    }
}
