package dev.valeria.vcc.workbench.win;

import org.junit.Test;

import static org.junit.Assert.*;

/** SDDL text handling; pure text, runs everywhere. */
public class ParentAclTest {
    private static final String CAP = "S-1-15-3-1024-1-2-3";

    @Test public void addsOneEntryAfterExplicitDenies() throws Exception {
        String before = "D:PAI(D;;FA;;;S-1-5-7)(A;OICI;FA;;;SY)(A;OICIID;0x1200a9;;;BU)";
        String after = ParentAcl.withAce(before, CAP);
        assertEquals("D:PAI(D;;FA;;;S-1-5-7)(A;;0x1000a1;;;" + CAP + ")(A;OICI;FA;;;SY)(A;OICIID;0x1200a9;;;BU)", after);
        assertEquals(before, ParentAcl.withoutAce(after, CAP));
    }

    @Test public void addingTwiceChangesNothing() throws Exception {
        String once = ParentAcl.withAce("D:(A;;FA;;;SY)", CAP);
        assertEquals(once, ParentAcl.withAce(once, CAP));
    }

    @Test public void inheritedDeniesStayAfterUs() throws Exception {
        assertEquals("D:AI(A;;0x1000a1;;;" + CAP + ")(D;ID;FA;;;S-1-5-7)", ParentAcl.withAce("D:AI(D;ID;FA;;;S-1-5-7)", CAP));
    }

    @Test public void theEntryIsNotInheritableAndHasNoWriteRights() {
        String ace = ParentAcl.ace(CAP);
        assertEquals("(A;;0x1000a1;;;" + CAP + ")", ace); // no OI/CI flags; list, traverse, read attributes, synchronize
        int mask = Integer.parseInt(ParentAcl.MASK.substring(2), 16);
        assertEquals(0x1 | 0x20 | 0x80 | 0x100000, mask);
    }

    @Test public void flagsAreRead() {
        assertEquals("PAI", ParentAcl.daclFlags("D:PAI(A;;FA;;;SY)"));
        assertEquals("AI", ParentAcl.daclFlags("D:AI(A;;FA;;;SY)"));
        assertEquals("", ParentAcl.daclFlags("D:(A;;FA;;;SY)"));
    }

    @Test(expected = dev.valeria.vcc.workbench.WorkbenchException.class) public void unexpectedTextIsRefused() throws Exception {
        ParentAcl.withAce("O:BAG:SY", CAP);
    }

    @Test public void conditionalEntriesWithNestedBracketsSurvive() throws Exception {
        String cond = "(XA;;FA;;;WD;(Member_of {SID(BA)}))";
        String sddl = "D:AI(D;;FA;;;S-1-5-7)" + cond + "(A;OICIID;FA;;;SY)";
        String out = ParentAcl.withAce(sddl, "S-1-15-3-1");
        assertEquals("D:AI(D;;FA;;;S-1-5-7)" + ParentAcl.ace("S-1-15-3-1") + cond + "(A;OICIID;FA;;;SY)", out);
        assertEquals(sddl, ParentAcl.withoutAce(out, "S-1-15-3-1"));
    }

    @Test public void autoInheritRequiredFlagIsKept() throws Exception {
        assertEquals("PAIAR", ParentAcl.daclFlags("D:PAIAR(A;;FA;;;SY)"));
        assertTrue(ParentAcl.withAce("D:PAIAR(A;;FA;;;SY)S:(ML;;NW;;;LW)", "S-1-15-3-1").startsWith("D:PAIAR"));
        assertTrue(ParentAcl.withAce("D:PAIAR(A;;FA;;;SY)S:(ML;;NW;;;LW)", "S-1-15-3-1").endsWith("S:(ML;;NW;;;LW)"));
    }

    @Test(expected = dev.valeria.vcc.workbench.WorkbenchException.class) public void unbalancedBracketsAreRefused() throws Exception {
        ParentAcl.withAce("D:(A;;FA;;;SY", "S-1-15-3-1");
    }
}
