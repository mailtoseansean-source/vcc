package dev.valeria.vcc.workbench.win;

import org.junit.Test;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.Assert.*;

/** Parsing of icacls output; pure text, runs everywhere. */
public class GrantsTest {
    private static final String SID = "S-1-15-2-111-222";
    private static final Path F = Path.of("C:\\VCC\\plugins\\a");

    private static String out(String... aceLines) {
        StringBuilder b = new StringBuilder("C:\\VCC\\plugins\\a ").append(aceLines[0]).append('\n');
        for (int i = 1; i < aceLines.length; i++) b.append("                  ").append(aceLines[i]).append('\n');
        return b.append("\nSuccessfully processed 1 files; Failed processing 0 files\n").toString();
    }

    @Test public void findsBothWriteAces() {
        String o = out("NT AUTHORITY\\SYSTEM:(OI)(CI)(F)", SID + ":(OI)(CI)(IO)(M)", SID + ":(RX,W)");
        assertTrue(Grants.hasAllow(o, F, SID, Grants.INSIDE_WRITE));
        assertTrue(Grants.hasAllow(o, F, SID, Grants.ROOT_WRITE));
        assertFalse(Grants.hasAllow(o, F, SID, Grants.READ_ONLY));
    }

    @Test public void denyEntriesDontCount() {
        assertFalse(Grants.hasAllow(out(SID + ":(DENY)(OI)(CI)(IO)(M)"), F, SID, Grants.INSIDE_WRITE));
    }

    @Test public void inheritedEntriesStillApply() {
        assertTrue(Grants.hasAllow(out(SID + ":(I)(OI)(CI)(RX)"), F, SID, Grants.READ_ONLY));
    }

    @Test public void parentListRightsMatchInAnyOrder() {
        assertTrue(Grants.hasAllow(out("S-1-15-3-1024-9:(S,RD,X,RA)"), F, "S-1-15-3-1024-9", Grants.PARENT_LIST));
        assertFalse(Grants.hasAllow(out("S-1-15-3-1024-9:(RD,RA)"), F, "S-1-15-3-1024-9", Grants.PARENT_LIST));
    }

    @Test public void otherSidsAndThePathLineDontMatch() {
        // A folder whose name contains the SID text: the path at the start of the first line must not match.
        Path weird = Path.of("C:\\" + SID);
        String o = weird + " BUILTIN\\Users:(RX)\n";
        assertFalse(Grants.hasAllow(o, weird, SID, Grants.READ_ONLY));
        assertFalse(Grants.hasAllow(out("S-1-15-2-111-2222:(OI)(CI)(RX)"), F, SID, Grants.READ_ONLY));
    }

    @Test public void everyAppContainerIgnoresInheritOnlyAndDeny() {
        Set<String> read = Set.of("RX", "R", "M", "F");
        assertTrue(Grants.everyAppContainer(out("APPLICATION PACKAGE AUTHORITY\\ALL APPLICATION PACKAGES:(I)(RX)"), F, read));
        assertFalse(Grants.everyAppContainer(out("APPLICATION PACKAGE AUTHORITY\\ALL APPLICATION PACKAGES:(I)(OI)(CI)(IO)(GR,GE)"), F, read));
        assertFalse(Grants.everyAppContainer(out("APPLICATION PACKAGE AUTHORITY\\ALL APPLICATION PACKAGES:(DENY)(RX)"), F, read));
        assertTrue(Grants.everyAppContainer(out("S-1-15-2-1:(RX)"), F, read));
    }

    @Test public void specsAndAdminCommand() {
        assertEquals("(OI)(CI)(IO)(M)", Grants.spec(Grants.INSIDE_WRITE));
        assertEquals("(RX,W)", Grants.spec(Grants.ROOT_WRITE));
        assertEquals("(RA,RD,S,X)", Grants.spec(Grants.PARENT_LIST));
        assertEquals("icacls \"C:\\\\\" /grant *S-1:(RA,RD,S,X)", String.join(" ", Grants.adminCommand("S-1", Path.of("C:\\"))));
    }
}
