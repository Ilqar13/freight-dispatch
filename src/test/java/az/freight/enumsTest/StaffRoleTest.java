package az.freight.enumsTest;

import static az.freight.enums.StaffRole.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class StaffRoleTest {

    @Test
    void superAdminManagesEveryone() {
        for (var r : values()) assertTrue(SUPER_ADMIN.canManage(r), r.name());
    }

    @Test
    void adminManagesOnlyDispatcherAndEditor() {
        assertTrue(ADMIN.canManage(DISPATCHER));
        assertTrue(ADMIN.canManage(EDITOR));
        assertFalse(ADMIN.canManage(ADMIN));
        assertFalse(ADMIN.canManage(SUPER_ADMIN));
    }

    @Test
    void othersManageNobody() {
        for (var r : values()) {
            assertFalse(DISPATCHER.canManage(r));
            assertFalse(EDITOR.canManage(r));
        }
    }
}
