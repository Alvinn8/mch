package ca.bkaw.mch.viewer.standalone.protocol;

import org.jetbrains.annotations.Nullable;

import java.io.IOException;

/**
 * The blocks or biomes of a chunk section, stored as packed indices into a palette of
 * global ids.
 */
public class PalettedContainer {
    /**
     * What a container stores, which decides its size and how it is packed.
     */
    public enum Type {
        BLOCK_STATES(16 * 16 * 16, 4, 8),
        BIOMES(4 * 4 * 4, 1, 3);

        private final int size;
        private final int minPaletteBits;
        private final int maxPaletteBits;

        Type(int size, int minPaletteBits, int maxPaletteBits) {
            this.size = size;
            this.minPaletteBits = minPaletteBits;
            this.maxPaletteBits = maxPaletteBits;
        }
    }

    private final Type type;
    private final int[] palette;
    private final int bits;
    private final long[] data;

    /**
     * @param type What the container stores.
     * @param palette The global ids of the entries in the palette.
     * @param data The palette indices, packed like on disk. Not used, and may be null, if
     *             the palette only has one entry.
     */
    public PalettedContainer(Type type, int[] palette, long @Nullable [] data) {
        this.type = type;
        this.palette = palette;
        if (palette.length == 1) {
            this.bits = 0;
            this.data = new long[0];
            return;
        }
        this.bits = Math.max(type.minPaletteBits, bitsFor(palette.length));
        int expectedLength = packedLength(type.size, this.bits);
        if (data == null || data.length != expectedLength) {
            throw new IllegalArgumentException("Expected " + expectedLength + " longs of " + type + " data for "
                + palette.length + " palette entries but got " + (data == null ? "none" : data.length));
        }
        this.data = data;
    }

    /**
     * Get the number of entries in the container.
     */
    public int size() {
        return this.type.size;
    }

    /**
     * Get the global id of the entry at an index.
     */
    public int get(int index) {
        return this.palette[this.getPaletteIndex(index)];
    }

    /**
     * Get the index in the palette of the entry at an index.
     */
    public int getPaletteIndex(int index) {
        return this.bits == 0 ? 0 : getPacked(this.data, this.bits, index);
    }

    /**
     * Write the container in the format used by the protocol.
     *
     * @param out The stream to write to.
     * @param globalIdCount The number of global ids that exist, which decides how many bits
     *                      are used when there are too many entries to send a palette.
     */
    public void write(PacketOutputStream out, int globalIdCount) throws IOException {
        if (this.bits == 0) {
            out.writeByte(0);
            out.writeVarInt(this.palette[0]);
        } else if (this.bits <= this.type.maxPaletteBits) {
            // Same format as on disk.
            out.writeByte(this.bits);
            out.writeVarInt(this.palette.length);
            for (int globalId : this.palette) {
                out.writeVarInt(globalId);
            }
            writeLongs(out, this.data);
        } else {
            // No palette, the data has global ids directly.
            int globalBits = bitsFor(globalIdCount);
            long[] globalData = new long[packedLength(this.type.size, globalBits)];
            for (int i = 0; i < this.type.size; i++) {
                setPacked(globalData, globalBits, i, this.get(i));
            }
            out.writeByte(globalBits);
            writeLongs(out, globalData);
        }
    }

    private static void writeLongs(PacketOutputStream out, long[] longs) throws IOException {
        // The length is not sent, the client calculates it.
        for (long l : longs) {
            out.writeLong(l);
        }
    }

    /**
     * Get the number of longs needed. Entries are never split between two longs.
     */
    private static int packedLength(int size, int bits) {
        return Math.ceilDiv(size, 64 / bits);
    }

    private static int getPacked(long[] data, int bits, int index) {
        int perLong = 64 / bits;
        return (int) ((data[index / perLong] >>> (index % perLong * bits)) & ((1L << bits) - 1));
    }

    /**
     * Set an entry that is currently zero.
     */
    private static void setPacked(long[] data, int bits, int index, int value) {
        int perLong = 64 / bits;
        data[index / perLong] |= (long) value << (index % perLong * bits);
    }

    /**
     * Get the number of bits needed to tell the given number of values apart.
     */
    private static int bitsFor(int count) {
        return 32 - Integer.numberOfLeadingZeros(count - 1);
    }
}
