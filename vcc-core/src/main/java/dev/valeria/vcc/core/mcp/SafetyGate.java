package dev.valeria.vcc.core.mcp;

import java.util.Optional;

/** Returns why tool calls are blocked right now (for example the emergency stop), or empty. */
@FunctionalInterface
public interface SafetyGate {
    Optional<String> blockReason();
}
