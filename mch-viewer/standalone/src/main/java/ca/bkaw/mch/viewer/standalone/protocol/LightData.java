package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.nbt.NbtByte;
import ca.bkaw.mch.nbt.NbtByteArray;
import ca.bkaw.mch.nbt.NbtCompound;
import ca.bkaw.mch.nbt.NbtInt;
import ca.bkaw.mch.nbt.NbtList;
import ca.bkaw.mch.nbt.NbtTag;

import java.io.IOException;
import java.util.BitSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The light of a chunk.
 *
 * @param sky The light from the sky.
 * @param block The light from blocks.
 */
public record LightData(Layer sky, Layer block) {
    /**
     * One type of light for all sections in a chunk.
     *
     * @param mask The sections that have light data. Light extends one section outside the
     *             world, so the first bit is the section below the lowest one.
     * @param sections The light of each section in the mask, from bottom to top, with 4 bits
     *                 per block.
     */
    public record Layer(BitSet mask, List<byte[]> sections) {}

    /**
     * Read the light from chunk NBT from disk.
     */
    public static LightData fromNbt(NbtCompound chunkNbt) {
        return new LightData(readLayer(chunkNbt, "SkyLight"), readLayer(chunkNbt, "BlockLight"));
    }

    private static Layer readLayer(NbtCompound chunkNbt, String name) {
        int lowestLightY = ((NbtInt) chunkNbt.get("yPos")).getValue() - 1;
        BitSet mask = new BitSet();
        // Sorted by Y, since the client expects the same order as in the mask.
        Map<Integer, byte[]> sections = new TreeMap<>();
        for (NbtTag sectionNbtTag : ((NbtList) chunkNbt.get("sections")).getValue()) {
            NbtCompound sectionNbt = (NbtCompound) sectionNbtTag;
            // Sections without light data are left out, like the vanilla server does.
            if (sectionNbt.get(name) instanceof NbtByteArray light) {
                int y = ((NbtByte) sectionNbt.get("Y")).getValue();
                mask.set(y - lowestLightY);
                sections.put(y, light.getValue());
            }
        }
        return new Layer(mask, List.copyOf(sections.values()));
    }

    /**
     * Write the light in the format used by the protocol.
     */
    public void write(PacketOutputStream out) throws IOException {
        out.writeBitSet(this.sky.mask);
        out.writeBitSet(this.block.mask);
        out.writeBitSet(new BitSet()); // Sections with sky light data that is all zero
        out.writeBitSet(new BitSet()); // Sections with block light data that is all zero
        writeSections(out, this.sky.sections);
        writeSections(out, this.block.sections);
    }

    private static void writeSections(PacketOutputStream out, List<byte[]> sections) throws IOException {
        out.writeVarInt(sections.size());
        for (byte[] section : sections) {
            out.writeVarInt(section.length);
            out.write(section);
        }
    }
}
