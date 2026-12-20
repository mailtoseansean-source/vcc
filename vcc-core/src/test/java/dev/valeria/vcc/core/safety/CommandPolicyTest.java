package dev.valeria.vcc.core.safety;

import org.junit.Test;

import java.util.Set;

import static org.junit.Assert.*;

public class CommandPolicyTest {
    private static boolean needs(String raw) {
        return CommandPolicy.needsConfirmation(CommandPolicy.normalise(raw));
    }

    @Test
    public void normaliseStripsOneSlashAndSpaces() {
        assertEquals("fill 1 2 3 4 5 6 stone", CommandPolicy.normalise("  /fill 1 2 3 4 5 6 stone  "));
        assertEquals("/say hi", CommandPolicy.normalise("//say hi"));
        assertEquals("seed", CommandPolicy.normalise("seed"));
    }

    @Test
    public void worldChangesNeedConfirmation() {
        assertTrue(needs("fill 0 0 0 1 1 1 stone"));
        assertTrue(needs("setblock ~ ~ ~ stone"));
        assertTrue(needs("time set day"));
        assertTrue(needs("gamerule keepInventory true"));
        assertTrue(needs("data merge block 1 2 3 {}"));
        assertTrue(needs("execute as @a run kill @s"));
        assertTrue(needs("kill @e"));
    }

    @Test
    public void readOnlyCommandsSkipConfirmation() {
        assertFalse(needs("seed"));
        assertFalse(needs("/help"));
        assertFalse(needs("list"));
        assertFalse(needs("locate structure minecraft:village_plains"));
        assertFalse(needs("data get block 1 2 3"));
        assertFalse(needs("time query daytime"));
        assertFalse(needs("gamerule keepInventory"));
        assertFalse(needs("scoreboard objectives list"));
        assertFalse(needs("minecraft:seed"));
    }

    @Test
    public void onlySelfTeleportSkipsConfirmation() {
        assertFalse(needs("tp @s 1 2 3"));
        assertFalse(needs("teleport @s 1 64 3 90 0"));
        assertFalse(needs("minecraft:tp @s 1 2 3"));
        assertTrue(needs("tp Steve 1 2 3"));
        assertTrue(needs("tp @a 1 2 3"));
        assertTrue(needs("tp @s[x=0] 1 2 3"));
        assertTrue(needs("tp 1 2 3"));
    }

    @Test
    public void clientSideCommandsAreDetected() {
        assertTrue(CommandPolicy.isClientSide("vcc trust on", Set.of()));
        assertTrue(CommandPolicy.isClientSide("vcc resume", Set.of()));
        assertTrue(CommandPolicy.isClientSide("othermod go", Set.of("othermod")));
        assertFalse(CommandPolicy.isClientSide("fill 0 0 0 1 1 1 stone", Set.of("othermod")));
    }

    @Test
    public void firstWordDropsNamespace() {
        assertEquals("tp", CommandPolicy.root("minecraft:tp @s 1 2 3"));
        assertEquals("seed", CommandPolicy.root("seed"));
        assertEquals("", CommandPolicy.root(""));
    }

    // Review I1: tp @s only skips the prompt in creative or spectator (no fall or void death).
    @Test
    public void selfTeleportAsksOutsideCreative() {
        assertTrue(CommandPolicy.needsConfirmation("tp @s 0 -100 0", false));
        assertFalse(CommandPolicy.needsConfirmation("tp @s 0 -100 0", true));
        assertFalse(CommandPolicy.needsConfirmation("seed", false));
    }

    // Review I2: characters the server kicks for are rejected before sending.
    @Test
    public void disallowedCharactersAreFound() {
        assertEquals(-1, CommandPolicy.disallowedCharAt("say hello"));
        assertEquals(4, CommandPolicy.disallowedCharAt("say \u00a76Welcome"));
        assertEquals(2, CommandPolicy.disallowedCharAt("tp\t@s 0 0 0"));
        assertEquals(1, CommandPolicy.disallowedCharAt("a\u007fb"));
        assertEquals(-1, CommandPolicy.disallowedCharAt("say h\u00e9llo \u4f60\u597d"));
    }

    // Review M1: only the minecraft: namespace counts as vanilla.
    @Test
    public void otherNamespacesNeedConfirmation() {
        assertTrue(needs("anyplugin:seed"));
        assertTrue(needs("worldedit:tp @s 0 0 0"));
        assertFalse(needs("minecraft:seed"));
    }

    @Test
    public void namespacedClientCommandsAreDetected() {
        assertTrue(CommandPolicy.isClientSide("fabric-command-api-v2:client help", Set.of("fabric-command-api-v2:client")));
        assertTrue(CommandPolicy.isClientSide("vcc:vcc trust on", Set.of()));
        assertTrue(CommandPolicy.isClientSide("othermod:go", Set.of("go")));
    }
}
