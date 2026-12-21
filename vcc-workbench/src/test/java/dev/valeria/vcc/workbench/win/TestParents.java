package dev.valeria.vcc.workbench.win;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Does on the throwaway test machine what Sean does once with --parent-list grant: lets VCC sandboxes list the
 * folders above the workspace (and above the test JDK and classes). The launcher itself never does this.
 */
final class TestParents {
    private TestParents() {}

    static void allow(WinSandboxLauncher l, List<Path> folders) throws Exception {
        try {
            Path backups = Files.createTempDirectory("vcc-test-acl-backup");
            for (Path f : folders) {
                for (Path p : ParentListSetup.parents(f.toRealPath())) {
                    if (!ParentAcl.has(ParentAcl.read(p), l.parentListSid())) ParentAcl.grant(p, l.parentListSid(), backups);
                }
            }
        } catch (Exception e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException(e);
        }
    }
}
