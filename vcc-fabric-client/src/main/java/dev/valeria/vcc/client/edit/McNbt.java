package dev.valeria.vcc.client.edit;

import dev.valeria.vcc.core.nbt.Nbt;
import dev.valeria.vcc.core.nbt.NbtCompound;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;

/** Converts the core's NBT to Minecraft's by writing bytes and reading them back. */
public final class McNbt {
    private McNbt() {}

    public static CompoundTag toMinecraft(NbtCompound tag) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Nbt.write(out, "", tag, false);
        return NbtIo.read(new DataInputStream(new ByteArrayInputStream(out.toByteArray())), NbtAccounter.unlimitedHeap());
    }
}
