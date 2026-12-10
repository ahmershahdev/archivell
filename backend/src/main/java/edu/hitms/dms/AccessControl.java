package edu.hitms.dms;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class AccessControl {
    record Permissions(boolean read, boolean edit, boolean manage) {}
    private interface RolePolicy {
        Permissions evaluate(boolean owner, boolean restricted, boolean granted, boolean writeGrant);
    }
    private static final RolePolicy ADMIN = (owner, restricted, granted, write) -> new Permissions(true, true, true);
    private static final RolePolicy EDITOR = (owner, restricted, granted, write) ->
        new Permissions(owner || !restricted || granted, owner || !restricted || write, owner);
    private static final RolePolicy VIEWER = (owner, restricted, granted, write) ->
        new Permissions(owner || !restricted || granted, false, false);

    private final JdbcTemplate db;

    AccessControl(JdbcTemplate db) {
        this.db = db;
    }

    Permissions permissions(Document document, Accounts.Person actor) {
        var grant = db.query("""
            SELECT can_edit FROM document_access WHERE document_id = ? AND username = ?
            """, (row, index) -> row.getBoolean(1), document.id, actor.username()).stream().findFirst();
        return permissions(document.owner, document.restricted, actor, grant.isPresent(), grant.orElse(false));
    }

    Permissions permissions(String owner, boolean restricted, Accounts.Person actor, boolean granted, boolean canEdit) {
        var policy = switch (actor.role()) {
            case ADMIN -> ADMIN;
            case EDITOR -> EDITOR;
            case VIEWER -> VIEWER;
        };
        return policy.evaluate(actor.username().equals(owner), restricted, granted, canEdit);
    }
}
