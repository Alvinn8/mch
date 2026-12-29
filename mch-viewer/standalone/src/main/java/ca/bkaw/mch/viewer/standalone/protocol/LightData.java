package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.nbt.NbtByte;
import ca.bkaw.mch.nbt.NbtByteArray;
import ca.bkaw.mch.nbt.NbtCompound;
import ca.bkaw.mch.nbt.NbtInt;
import ca.bkaw.mch.nbt.NbtList;
import ca.bkaw.mch.nbt.NbtTag;

import java.io.IOException;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;

/**
 * The light of a chunk.
 * <p>
 * Every section always has light, including those without light data on disk. The client
 * keeps its old light for sections that are left out, which would be wrong when a chunk
 * replaces another one.
 * <p>
 * Light extends one section outside the world, so the first section is the one below the
 * lowest section with blocks. The light of a section has 4 bits per block.
 *
 * @param sky The light from the sky for each section, from bottom to top.
 * @param block The light from blocks for each section, from bottom to top.
 */
public record LightData(List<byte[]> sky, List<byte[]> block) {
    private static final int LAYER_BYTES = 16 * 16 / 2;
    private static final int SECTION_BYTES = 16 * LAYER_BYTES;
    private static final byte[] NO_LIGHT = new byte[SECTION_BYTES];
    private static final byte[] FULL_LIGHT = new byte[SECTION_BYTES];
    static {
        Arrays.fill(FULL_LIGHT, (byte) 0xFF);
    }

    /**
     * Read the light from chunk NBT from disk.
     *
     * @param chunkNbt The chunk NBT from disk.
     * @param blockSectionCount The number of sections with blocks in the chunk.
     */
    public static LightData fromNbt(NbtCompound chunkNbt, int blockSectionCount) {
        int sectionCount = blockSectionCount + 2;

        byte[][] sky = readSections(chunkNbt, "SkyLight", sectionCount);
        // From top to bottom, since what is above determines missing sky light.
        byte[] missingSkyLight = FULL_LIGHT;
        for (int i = sectionCount - 1; i >= 0; i--) {
            if (sky[i] == null) {
                sky[i] = missingSkyLight;
            } else {
                missingSkyLight = repeatLowestLayer(sky[i]);
            }
        }

        byte[][] block = readSections(chunkNbt, "BlockLight", sectionCount);
        for (int i = 0; i < sectionCount; i++) {
            if (block[i] == null) {
                block[i] = NO_LIGHT;
            }
        }

        return new LightData(List.of(sky), List.of(block));
    }

    /**
     * Read one type of light. Sections without light data are null.
     */
    private static byte[][] readSections(NbtCompound chunkNbt, String name, int sectionCount) {
        int lowestLightY = ((NbtInt) chunkNbt.get("yPos")).getValue() - 1;
        byte[][] sections = new byte[sectionCount][];
        for (NbtTag sectionNbtTag : ((NbtList) chunkNbt.get("sections")).getValue()) {
            NbtCompound sectionNbt = (NbtCompound) sectionNbtTag;
            if (sectionNbt.get(name) instanceof NbtByteArray light) {
                int index = ((NbtByte) sectionNbt.get("Y")).getValue() - lowestLightY;
                if (index >= 0 && index < sectionCount) {
                    sections[index] = light.getValue();
                }
            }
        }
        return sections;
    }

    /**
     * Get the sky light of the sections below, if they have no light data. The lowest layer
     * of blocks is used for all layers, like the client does.
     */
    private static byte[] repeatLowestLayer(byte[] section) {
        byte[] light = new byte[SECTION_BYTES];
        for (int y = 0; y < 16; y++) {
            System.arraycopy(section, 0, light, y * LAYER_BYTES, LAYER_BYTES);
        }
        return light;
    }

    /**
     * Write the light in the format used by the protocol.
     */
    public void write(PacketOutputStream out) throws IOException {
        // Sections that are completely dark are only marked as such, without any data.
        BitSet darkSky = findDarkSections(this.sky);
        BitSet darkBlock = findDarkSections(this.block);
        out.writeBitSet(invert(darkSky, this.sky.size()));
        out.writeBitSet(invert(darkBlock, this.block.size()));
        out.writeBitSet(darkSky);
        out.writeBitSet(darkBlock);
        writeSections(out, this.sky, darkSky);
        writeSections(out, this.block, darkBlock);
    }

    private static BitSet findDarkSections(List<byte[]> sections) {
        BitSet dark = new BitSet();
        for (int i = 0; i < sections.size(); i++) {
            dark.set(i, Arrays.equals(sections.get(i), NO_LIGHT));
        }
        return dark;
    }

    private static BitSet invert(BitSet bitSet, int size) {
        BitSet inverted = (BitSet) bitSet.clone();
        inverted.flip(0, size);
        return inverted;
    }

    private static void writeSections(PacketOutputStream out, List<byte[]> sections, BitSet dark) throws IOException {
        out.writeVarInt(sections.size() - dark.cardinality());
        for (int i = 0; i < sections.size(); i++) {
            if (!dark.get(i)) {
                out.writeVarInt(sections.get(i).length);
                out.write(sections.get(i));
            }
        }
    }
}
