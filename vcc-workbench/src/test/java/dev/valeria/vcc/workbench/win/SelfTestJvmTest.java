package dev.valeria.vcc.workbench.win;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;

/** Self-test probes start small, so a PC with lots of memory doesn't make them commit more than their cap at launch. */
public class SelfTestJvmTest {
    @Test public void probesStartSmallByDefault() {
        assertEquals(List.of("-Xms16m"), SelfTest.probeJvm(List.of()));
        assertEquals(List.of("-Xms16m", "-XX:MaxRAM=96g"), SelfTest.probeJvm(List.of("-XX:MaxRAM=96g")));
    }

    @Test public void aProbeThatSetsItsOwnStartKeepsIt() {
        assertEquals(SelfTest.MEMORY_PROBE_JVM, SelfTest.probeJvm(SelfTest.MEMORY_PROBE_JVM));
    }
}
