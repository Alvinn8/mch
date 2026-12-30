package ca.bkaw.mch.nbt;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/**
 * An NBT tag.
 */
public interface NbtTag {
    /**
     * Get the id of this nbt tag type.
     *
     * @return The tag id.
     */
    byte getId();

    /**
     * Read the content of this tag onto this instance.
     * <p>
     * Will not read the tag id or name.
     *
     * @param dataInput The data input to read from.
     */
    void read(DataInput dataInput) throws IOException;

    /**
     * Write the content of this tag.
     * <p>
     * Will only write the content and not the tag id or name.
     *
     * @param dataOutput The data output to write to.
     */
    void write(DataOutput dataOutput) throws IOException;

    /**
     * Create a comparison report that recursively compares the current tag with the
     * other one and produces a human-readable string that describes whether the tags
     * are equal or different and in short describes the changes.
     *
     * @param other The other tag.
     * @return The comparison report.
     */
    String createCompareReport(NbtTag other, String indent);

    /**
     * Compare this nbt tag to the other nbt tag.
     *
     * @param other The other tag.
     * @return Whether the tags are equal.
     */
    @Override
    boolean equals(Object other);

    /**
     * Nbt tags must implement the {@link Object#hashCode()} method.
     *
     * @return The hash code.
     * @see Object#hashCode()
     */
    @Override
    int hashCode();

    /**
     * Get the amount of bytes required to store this nbt tag.
     *
     * @return The amount of bytes.
     */
    int byteSize();

    /**
     * Create a new empty nbt tag by tag id.
     * <p>
     * If the id is {@code 0} the {@link NbtEnd#INSTANCE} instance is returned.
     *
     * @param id The id of the tag.
     * @return The newly created nbt tag.
     */
    static NbtTag fromId(byte id) {
        if (id == NbtEnd.ID) return NbtEnd.INSTANCE;
        else if (id == NbtByte.ID) return new NbtByte();
        else if (id == NbtShort.ID) return new NbtShort();
        else if (id == NbtInt.ID) return new NbtInt();
        else if (id == NbtLong.ID) return new NbtLong();
        else if (id == NbtFloat.ID) return new NbtFloat();
        else if (id == NbtDouble.ID) return new NbtDouble();
        else if (id == NbtByteArray.ID) return new NbtByteArray();
        else if (id == NbtString.ID) return new NbtString();
        else if (id == NbtList.ID) return new NbtList();
        else if (id == NbtCompound.ID) return new NbtCompound();
        else if (id == NbtIntArray.ID) return new NbtIntArray();
        else if (id == NbtLongArray.ID) return new NbtLongArray();

        throw new IllegalArgumentException("Unknown nbt tag type id: " + id);
    }

    /**
     * Read nbt from a {@link DataInput}.
     *
     * @param dataInput The data input to read from.
     * @return The tag.
     * @throws IOException If an I/O error occurs.
     */
    static NbtTag readTag(DataInput dataInput) throws IOException {
        byte tagId = dataInput.readByte();
        dataInput.readUTF();
        NbtTag tag = NbtTag.fromId(tagId);
        tag.read(dataInput);
        return tag;
    }

    /**
     * Read nbt where the root tag must be a compound tag.
     *
     * @param dataInput The data input to read from.
     * @return The nbt compound.
     * @throws IOException If an I/O error occurs.
     */
    static NbtCompound readCompound(DataInput dataInput) throws IOException {
        NbtTag tag = readTag(dataInput);
        if (tag instanceof NbtCompound nbtCompound) {
            return nbtCompound;
        }
        throw new RuntimeException("Root tag must be a compound tag.");
    }

    /**
     * Skip past a tag, without creating objects for its content.
     * <p>
     * Skips exactly what {@link #readTag(DataInput)} would have read.
     *
     * @param dataInput The data input to skip in.
     * @throws IOException If an I/O error occurs.
     */
    static void skipTag(DataInput dataInput) throws IOException {
        byte tagId = dataInput.readByte();
        skipBytes(dataInput, dataInput.readUnsignedShort()); // Name
        skipContent(dataInput, tagId);
    }

    /**
     * Skip past what {@link #read(DataInput)} reads for a type of tag.
     */
    private static void skipContent(DataInput dataInput, byte tagId) throws IOException {
        switch (tagId) {
            case NbtByte.ID -> skipBytes(dataInput, Byte.BYTES);
            case NbtShort.ID -> skipBytes(dataInput, Short.BYTES);
            case NbtInt.ID, NbtFloat.ID -> skipBytes(dataInput, Integer.BYTES);
            case NbtLong.ID, NbtDouble.ID -> skipBytes(dataInput, Long.BYTES);
            case NbtByteArray.ID -> skipBytes(dataInput, dataInput.readInt());
            case NbtIntArray.ID -> skipBytes(dataInput, (long) dataInput.readInt() * Integer.BYTES);
            case NbtLongArray.ID -> skipBytes(dataInput, (long) dataInput.readInt() * Long.BYTES);
            case NbtString.ID -> skipBytes(dataInput, dataInput.readUnsignedShort());
            case NbtList.ID -> {
                byte listTypeId = dataInput.readByte();
                int size = dataInput.readInt();
                for (int i = 0; i < size; i++) {
                    skipContent(dataInput, listTypeId);
                }
            }
            case NbtCompound.ID -> {
                byte childId;
                while ((childId = dataInput.readByte()) != NbtEnd.ID) {
                    skipBytes(dataInput, dataInput.readUnsignedShort()); // Name
                    skipContent(dataInput, childId);
                }
            }
            default -> throw new IllegalArgumentException("Cannot skip nbt tag type id: " + tagId);
        }
    }

    private static void skipBytes(DataInput dataInput, long count) throws IOException {
        while (count > 0) {
            int skipped = dataInput.skipBytes((int) Math.min(count, Integer.MAX_VALUE));
            if (skipped == 0) {
                // Skipping may stop early for no reason. Throws if this is the end.
                dataInput.readByte();
                skipped = 1;
            }
            count -= skipped;
        }
    }

    /**
     * Write a named nbt tag.
     *
     * @param dataOutput The data output to write to.
     * @param tag The tag to write.
     * @param name The name of the tag.
     * @throws IOException If an I/O error occurs.
     */
    static void writeTag(DataOutput dataOutput, NbtTag tag, String name) throws IOException {
        dataOutput.writeByte(tag.getId());
        dataOutput.writeUTF(name);
        tag.write(dataOutput);
    }

    /**
     * Write an unnamed nbt tag.
     *
     * @param dataOutput The data output to write to.
     * @param tag The tag to write.
     * @throws IOException If an I/O error occurs.
     */
    static void writeTag(DataOutput dataOutput, NbtTag tag) throws IOException {
        writeTag(dataOutput, tag, "");
    }
}
