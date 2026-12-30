package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.viewer.standalone.data.MinecraftData;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * Splits a connection into packets, and compresses them once compression is enabled.
 * <p>
 * A packet is sent as its length followed by the packet. With compression enabled, the
 * length is instead followed by the uncompressed length and the compressed packet. The
 * uncompressed length is zero for small packets, which are not compressed.
 */
public class PacketFraming {
    /**
     * Packets with at least this many bytes are compressed. Same as the vanilla default.
     */
    public static final int COMPRESSION_THRESHOLD = 256;
    // The limits that vanilla has.
    private static final int MAX_LENGTH = (1 << 21) - 1;
    private static final int MAX_UNCOMPRESSED_LENGTH = 1 << 23;

    private final MinecraftData data;
    private final PacketInputStream input;
    private final PacketOutputStream output;
    private volatile boolean compressionEnabled;

    public PacketFraming(InputStream input, OutputStream output, MinecraftData data) {
        this.data = data;
        this.input = new PacketInputStream(input, data);
        this.output = new PacketOutputStream(output, data);
    }

    /**
     * Use compression for all following packets, in both directions. The client must have
     * been told to do the same.
     */
    public void enableCompression() {
        this.compressionEnabled = true;
    }

    /**
     * Wait for a packet and read it.
     *
     * @return A stream with only the packet, starting with the packet id.
     */
    public PacketInputStream readPacket() throws IOException {
        byte[] bytes = new byte[validateLength(this.input.readVarInt(), MAX_LENGTH)];
        this.input.readFully(bytes);
        PacketInputStream packet = new PacketInputStream(new ByteArrayInputStream(bytes), this.data);
        if (!this.compressionEnabled) {
            return packet;
        }
        int uncompressedLength = validateLength(packet.readVarInt(), MAX_UNCOMPRESSED_LENGTH);
        if (uncompressedLength == 0) {
            return packet;
        }
        try (InflaterInputStream inflater = new InflaterInputStream(packet)) {
            byte[] uncompressed = inflater.readNBytes(uncompressedLength);
            if (uncompressed.length != uncompressedLength) {
                throw new EOFException("The packet is shorter than its uncompressed length");
            }
            return new PacketInputStream(new ByteArrayInputStream(uncompressed), this.data);
        }
    }

    private static int validateLength(int length, int maxLength) throws IOException {
        if (length < 0 || length > maxLength) {
            throw new IOException("Invalid packet length: " + length);
        }
        return length;
    }

    /**
     * Send a packet. Must not be called by multiple threads at the same time.
     *
     * @param packet The packet, starting with the packet id.
     */
    public void writePacket(ByteArrayOutputStream packet) throws IOException {
        ByteArrayOutputStream frame = packet;
        if (this.compressionEnabled) {
            boolean compress = packet.size() >= COMPRESSION_THRESHOLD;
            frame = new ByteArrayOutputStream();
            new PacketOutputStream(frame, this.data).writeVarInt(compress ? packet.size() : 0);
            if (compress) {
                try (DeflaterOutputStream deflater = new DeflaterOutputStream(frame)) {
                    packet.writeTo(deflater);
                }
            } else {
                packet.writeTo(frame);
            }
        }
        this.output.writeVarInt(frame.size());
        frame.writeTo(this.output);
        this.output.flush();
    }
}
