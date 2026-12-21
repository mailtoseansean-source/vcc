package dev.valeria.vcc.workbench.sandbox;

import dev.valeria.vcc.workbench.WorkbenchException;

import java.util.List;

/** Builds a CreateProcess command line. Batch files go through cmd.exe and may not contain cmd metacharacters. */
public final class WinCommandLine {
    private WinCommandLine() {}

    public static String build(List<String> command, String systemRoot) throws WorkbenchException {
        for (String a : command) if (a.indexOf('\0') >= 0) throw new WorkbenchException("NUL in a command argument.");
        String program = command.get(0);
        if (!program.matches("(?i)[a-z]:\\\\.+")) throw new WorkbenchException("The program must be a full path, got " + program + ".");
        String lower = program.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".bat") || lower.endsWith(".cmd")) {
            StringBuilder inner = new StringBuilder();
            for (int i = 0; i < command.size(); i++) {
                String a = command.get(i);
                if (a.matches(".*[\"%^&|<>!()\\r\\n].*")) throw new WorkbenchException("A batch-file argument can't contain cmd characters: " + a);
                if (i > 0) inner.append(' ');
                inner.append(i == 0 || a.isEmpty() || a.indexOf(' ') >= 0 || a.indexOf('\t') >= 0 ? "\"" + a + "\"" : a);
            }
            return systemRoot + "\\System32\\cmd.exe /d /s /c \"" + inner + "\"";
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < command.size(); i++) {
            if (i > 0) b.append(' ');
            b.append(quote(command.get(i)));
        }
        return b.toString();
    }

    /** The CommandLineToArgvW rules: quote when needed, double backslashes that precede a quote. */
    static String quote(String a) {
        if (!a.isEmpty() && a.chars().noneMatch(c -> c == ' ' || c == '\t' || c == '"' || c == '\n' || c == '\u000b')) return a;
        StringBuilder b = new StringBuilder("\"");
        int slashes = 0;
        for (char c : a.toCharArray()) {
            if (c == '\\') {
                slashes++;
                continue;
            }
            if (c == '"') b.append("\\".repeat(slashes * 2 + 1)).append('"');
            else b.append("\\".repeat(slashes)).append(c);
            slashes = 0;
        }
        return b.append("\\".repeat(slashes * 2)).append('"').toString();
    }
}
