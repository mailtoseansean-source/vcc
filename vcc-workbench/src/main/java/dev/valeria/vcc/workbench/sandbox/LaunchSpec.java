package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * One process to start in a sandbox.
 *
 * @param sandboxName AppContainer profile name, e.g. vcc.build.hello. One per project or server, so they can't read each other.
 * @param readWrite   folders the sandbox may read and write (everything else under the user is unreachable)
 * @param readOnly    extra folders it may read, such as a JDK outside Program Files
 * @param network     outbound internet (Windows "internetClient" capability); false means no network at all
 * @param home        the sandbox's own home folder (USERPROFILE, APPDATA, user.home point inside it); must be in readWrite
 * @param tmp         the sandbox's own temp folder; must be in readWrite
 */
public record LaunchSpec(List<String> command, Path dir, Map<String, String> env, Limits limits, String sandboxName,
                         List<Path> readWrite, List<Path> readOnly, boolean network, Path home, Path tmp) {

    /** Home and temp default to the first writable folder (tests). */
    public LaunchSpec(List<String> command, Path dir, Map<String, String> env, Limits limits, String sandboxName,
                      List<Path> readWrite, List<Path> readOnly, boolean network) {
        this(command, dir, env, limits, sandboxName, readWrite, readOnly, network,
                readWrite.isEmpty() ? dir : readWrite.get(0), readWrite.isEmpty() ? dir : readWrite.get(0));
    }

    public void check() throws WorkbenchException {
        if (sandboxName == null || !sandboxName.matches("vcc(\\.[a-z0-9][a-z0-9-]{0,30}){1,3}") || sandboxName.length() > 64) {
            throw new WorkbenchException("Bad sandbox name \"" + sandboxName + "\".");
        }
        if (command == null || command.isEmpty()) throw new WorkbenchException("No command.");
        if (readWrite == null || readWrite.isEmpty()) throw new WorkbenchException("A sandbox needs at least one folder it may write.");
        if (readWrite.stream().noneMatch(home::startsWith) || readWrite.stream().noneMatch(tmp::startsWith)) {
            throw new WorkbenchException("The sandbox's home and temp folders must be inside its writable folders.");
        }
        limits.check();
    }
}
