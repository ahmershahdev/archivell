package edu.hitms.dms;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

class AccessControlTest {
    private final AccessControl control = new AccessControl(null);

    @Test
    void restrictedDocumentRequiresExplicitGrantForNonOwners() {
        var editor = new Accounts.Person("editor", Accounts.Role.EDITOR);
        assertFalse(control.permissions("owner", true, editor, false, false).read());
        assertEquals(new AccessControl.Permissions(true, false, false),
            control.permissions("owner", true, editor, true, false));
        assertEquals(new AccessControl.Permissions(true, true, false),
            control.permissions("owner", true, editor, true, true));
    }

    @Test
    void viewerCannotWriteAndAdminCanManageAnyDocument() {
        var viewer = new Accounts.Person("viewer", Accounts.Role.VIEWER);
        var admin = new Accounts.Person("admin", Accounts.Role.ADMIN);
        assertFalse(control.permissions("owner", true, viewer, true, true).edit());
        assertTrue(control.permissions("owner", true, admin, false, false).manage());
    }
}
