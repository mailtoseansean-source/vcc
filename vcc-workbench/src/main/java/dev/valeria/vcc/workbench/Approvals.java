package dev.valeria.vcc.workbench;

/** Asks Sean, on his PC, to allow one thing. False means denied or no answer. */
@FunctionalInterface
public interface Approvals {
    boolean ask(String title, String body);
}
