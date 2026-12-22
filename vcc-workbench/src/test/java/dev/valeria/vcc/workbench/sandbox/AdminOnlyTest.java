package dev.valeria.vcc.workbench.sandbox;

import org.junit.Test;

import static org.junit.Assert.*;

/** Who can change a file, from its owner and permission text. */
public class AdminOnlyTest {
    private static final String TI = "S-1-5-80-956008885-3418522649-1831038044-1853292631-2271478464";
    private static final String SEAN = "S-1-5-21-1-2-3-1001";

    @Test public void aNormalProgramFilesFolderIsAdminOnly() {
        assertNull(AdminOnly.problem("O:BAD:AI(A;ID;FA;;;" + TI + ")(A;CIIOID;GA;;;" + TI + ")(A;ID;FA;;;SY)(A;OICIIOID;GA;;;SY)(A;ID;FA;;;BA)(A;OICIIOID;GA;;;BA)"
                + "(A;ID;0x1200a9;;;BU)(A;OICIIOID;GXGR;;;BU)(A;OICIIOID;GA;;;CO)(A;ID;0x1200a9;;;AC)(A;OICIIOID;GXGR;;;AC)"));
    }

    @Test public void anyoneElseWithWriteAccessIsAProblem() {
        for (String rights : new String[] {"FA", "FW", "GA", "GW", "0x1301bf", "0x2", "0x40000", "0x80000", "0x10000", "0x100116", "WD", "CCDC", "XX"}) {
            assertNotNull(rights, AdminOnly.problem("O:BAD:AI(A;ID;FA;;;BA)(A;;" + rights + ";;;BU)"));
        }
        assertNotNull("inherited by new files", AdminOnly.problem("O:BAD:(A;;FA;;;BA)(A;OICIIO;GA;;;BU)"));
        assertNotNull(AdminOnly.problem("O:BAD:(A;;FA;;;BA)(A;;FA;;;" + SEAN + ")"));
        assertNotNull("conditional allow", AdminOnly.problem("O:BAD:(XA;;FA;;;WD;(Member_of {SID(BA)}))"));
        assertNotNull("creator owner on the file itself", AdminOnly.problem("O:BAD:(A;;FA;;;CO)"));
    }

    @Test public void theOwnerCanAlwaysChangePermissionsSoItMustBeAnAdministrator() {
        assertNotNull(AdminOnly.problem("O:" + SEAN + "D:(A;;FA;;;BA)"));
        assertNull(AdminOnly.problem("O:SYD:(A;;FA;;;BA)"));
        assertNull(AdminOnly.problem("O:" + TI + "D:(A;;FA;;;BA)"));
    }

    @Test public void denyEntriesAreNotAProblemAndUnreadableTextIs() {
        assertNull(AdminOnly.problem("O:BAD:(D;;FA;;;BU)(A;;FA;;;BA)"));
        assertNotNull("no permissions list means everyone may", AdminOnly.problem("O:BAD:NO_ACCESS_CONTROL"));
        assertNotNull(AdminOnly.problem("O:BA"));
        assertNotNull(AdminOnly.problem("D:(A;;FA;;;BA)"));
        assertNotNull(AdminOnly.problem("O:BAD:(A;;FA;;;BA"));
        assertNotNull(AdminOnly.problem("O:BAD:(A;;FA;;;BA)junk(A;;FA;;;BU)"));
    }
}
