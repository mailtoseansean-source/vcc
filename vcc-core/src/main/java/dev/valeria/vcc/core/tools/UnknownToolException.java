package dev.valeria.vcc.core.tools;

public final class UnknownToolException extends Exception {
    public UnknownToolException(String name) {
        super("Unknown tool: " + name);
    }
}
