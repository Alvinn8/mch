package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.nbt.NbtCompound;
import ca.bkaw.mch.viewer.standalone.protocol.EncodedChunk;
import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

public class Player {
    private final PlayerConnection connection;
    private final ChunkCache chunkCache;
    private double x, y, z;
    private float yaw, pitch;
    private int lastTeleportId;
    private boolean awaitingTeleport;

    // Chunks are sent from the threads that load them. This lock guards the fields below and
    // is held while sending, so that the client gets chunk packets in a consistent order.
    private final Object chunkLock = new Object();
    private ChunkPos centerChunk = new ChunkPos(0, 0);
    private final Set<ChunkPos> sentChunks = new HashSet<>();

    public Player(PlayerConnection connection, ChunkCache chunkCache) {
        this.connection = connection;
        this.chunkCache = chunkCache;
    }

    public PlayerConnection getConnection() {
        return this.connection;
    }

    /**
     * Called when the client has moved.
     */
    public void handleMove(double x, double y, double z) throws IOException {
        // Until the client confirms a teleport, it still sends its old position.
        if (!this.awaitingTeleport) {
            this.updatePosition(x, y, z);
        }
    }

    public void teleport(double x, double y, double z) throws IOException {
        this.awaitingTeleport = true;
        this.lastTeleportId++;
        this.connection.getOutgoingPackets().sendPlayerPosition(this.lastTeleportId, x, y, z, this.yaw, this.pitch);
        this.updatePosition(x, y, z);
    }

    public void handleTeleportConfirmed(int teleportId) {
        if (teleportId == this.lastTeleportId) {
            this.awaitingTeleport = false;
        }
    }

    public void sendMessage(String message) throws IOException {
        this.connection.getOutgoingPackets().sendSystemChat(message);
    }

    public double getX() {
        return this.x;
    }

    public double getY() {
        return this.y;
    }

    public double getZ() {
        return this.z;
    }

    private void updatePosition(double x, double y, double z) throws IOException {
        this.x = x;
        this.y = y;
        this.z = z;
        ChunkPos newCenter = new ChunkPos((int) Math.floor(x / 16), (int) Math.floor(z / 16));
        // Only this thread changes the center, so it can be read without the lock.
        if (!newCenter.equals(this.centerChunk)) {
            this.setCenterChunk(newCenter);
        }
    }

    public void updateRotation(float yaw, float pitch) {
        this.yaw = yaw;
        this.pitch = pitch;
    }

    /**
     * Start sending the chunks around the player.
     */
    public void startSendingChunks() throws IOException {
        this.setCenterChunk(this.centerChunk);
    }

    private void setCenterChunk(ChunkPos center) throws IOException {
        List<ChunkPos> missingChunks = new ArrayList<>();
        synchronized (this.chunkLock) {
            this.centerChunk = center;
            this.connection.getOutgoingPackets().sendSetCenterChunk(center.x(), center.z());
            for (Iterator<ChunkPos> iterator = this.sentChunks.iterator(); iterator.hasNext(); ) {
                ChunkPos pos = iterator.next();
                if (!pos.isWithin(center, ChunkCache.VIEW_DISTANCE)) {
                    iterator.remove();
                    this.connection.getOutgoingPackets().sendForgetChunk(pos.x(), pos.z());
                }
            }
            for (ChunkPos pos : center.around(ChunkCache.VIEW_DISTANCE)) {
                if (!this.sentChunks.contains(pos)) {
                    missingChunks.add(pos);
                }
            }
        }
        this.chunkCache.setCenterChunkPos(center.x(), center.z());
        for (ChunkPos pos : missingChunks) {
            this.chunkCache.loadChunk(pos, chunkNbt -> this.sendChunk(pos, chunkNbt));
        }
    }

    /**
     * Send a chunk, unless it already has been sent or is no longer in view.
     */
    private void sendChunk(ChunkPos pos, NbtCompound chunkNbt) {
        if (!this.shouldSendChunk(pos)) {
            return;
        }
        EncodedChunk chunk;
        try {
            // Encoding takes most of the time, so do not hold the lock.
            chunk = EncodedChunk.fromNbt(chunkNbt, this.connection.getData());
        } catch (IOException | RuntimeException e) {
            System.err.println("Failed to encode chunk " + pos.x() + ", " + pos.z());
            e.printStackTrace();
            return;
        }
        synchronized (this.chunkLock) {
            // This can have changed while encoding.
            if (!this.shouldSendChunk(pos)) {
                return;
            }
            try {
                this.connection.getOutgoingPackets().sendChunkWithLight(chunk);
                this.sentChunks.add(pos);
            } catch (IOException e) {
                // The connection was closed, which the connection thread handles.
            }
        }
    }

    private boolean shouldSendChunk(ChunkPos pos) {
        synchronized (this.chunkLock) {
            return pos.isWithin(this.centerChunk, ChunkCache.VIEW_DISTANCE) && !this.sentChunks.contains(pos);
        }
    }

    /**
     * Called when the player has disconnected.
     */
    public void close() {
        this.chunkCache.close();
    }
}
