package dev.valeria.vcc.workbench.sandbox;

import org.junit.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class PathMapperTest {
    private final PathMapper m = new PathMapper(Map.of(
            "C:\\Users\\mailt\\VCC", "V:",
            "C:\\Program Files\\Eclipse Adoptium\\jdk-21.0.13.10002-hotspot", "W:"));

    @Test public void mapsPathsUnderARoot() {
        assertEquals("V:\\plugins\\a", m.map("C:\\Users\\mailt\\VCC\\plugins\\a"));
        assertEquals("V:\\", m.map("C:\\Users\\mailt\\VCC"));
        assertEquals("W:\\bin\\java.exe", m.map("C:\\Program Files\\Eclipse Adoptium\\jdk-21.0.13.10002-hotspot\\bin\\java.exe"));
        assertEquals("v:\\x", m.map("c:\\users\\MAILT\\vcc\\x").toLowerCase());
    }

    @Test public void leavesLookAlikesAlone() {
        assertEquals("C:\\Users\\mailt\\VCC2\\x", m.map("C:\\Users\\mailt\\VCC2\\x"));
        assertEquals("D:\\C:\\Users\\mailt\\VCCx", m.map("D:\\C:\\Users\\mailt\\VCCx"));
        assertEquals("C:\\Users\\mailt\\Documents", m.map("C:\\Users\\mailt\\Documents"));
    }

    @Test public void mapsInsideOptionStrings() {
        assertEquals("-Xmx2g -Duser.home=V:\\sandboxes\\b\\home -Djava.io.tmpdir=V:\\sandboxes\\b\\tmp",
                m.map("-Xmx2g -Duser.home=C:\\Users\\mailt\\VCC\\sandboxes\\b\\home -Djava.io.tmpdir=C:\\Users\\mailt\\VCC\\sandboxes\\b\\tmp"));
    }

    @Test public void mapsAWholeSpec() {
        LaunchSpec s = new LaunchSpec(List.of("C:\\Users\\mailt\\VCC\\mods\\hello\\gradlew.bat", "build"), Path.of("C:\\Users\\mailt\\VCC\\mods\\hello"),
                Map.of("GRADLE_USER_HOME", "C:\\Users\\mailt\\VCC\\.gradle-home\\b"), Limits.BUILD, "vcc.build.mods.hello",
                List.of(Path.of("C:\\Users\\mailt\\VCC\\mods\\hello"), Path.of("C:\\Users\\mailt\\VCC\\sandboxes\\b\\home")), List.of(),
                false, Path.of("C:\\Users\\mailt\\VCC\\sandboxes\\b\\home"), Path.of("C:\\Users\\mailt\\VCC\\sandboxes\\b\\home"));
        LaunchSpec t = m.map(s);
        assertEquals("V:\\mods\\hello\\gradlew.bat", t.command().get(0));
        assertEquals("V:\\.gradle-home\\b", t.env().get("GRADLE_USER_HOME"));
        assertEquals(Path.of("V:\\mods\\hello"), t.dir());
        assertEquals(Path.of("V:\\sandboxes\\b\\home"), t.home());
    }
}
