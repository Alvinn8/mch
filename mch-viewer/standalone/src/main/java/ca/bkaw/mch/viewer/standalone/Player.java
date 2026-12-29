package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class Player {
    private final PlayerConnection connection;
    private WorldView view;
    private double x, y, z;
    private float yaw, pitch;
    private int lastTeleportId;
    private boolean awaitingTeleport;

    // Chunks are sent from the threads that load them. This lock guards the fields below and
    // is held while sending, so that the client gets chunk packets in a consistent order.
    private final Object chunkLock = new Object();
    private ChunkPos centerChunk = new ChunkPos(0, 0);
    private ChunkCache chunkCache;
    // The chunks that the client has, and where they came from. A chunk from another chunk
    // cache than the current one is outdated, since the player now views something else.
    private final Map<ChunkPos, ChunkCache> sentChunks = new HashMap<>();

    public Player(PlayerConnection connection, WorldView view) {
        this.connection = connection;
        this.view = view;
        this.chunkCache = this.createChunkCache(view);
    }

    private ChunkCache createChunkCache(WorldView view) {
        return new ChunkCache(
            view.repository(), view.trackedWorld(), view.dimensionKey(), view.dimension(), this.connection.getData()
        );
    }

    public WorldView getView() {
        return this.view;
    }

    /**
     * Change what the player is viewing, without leaving the game. The client keeps the old
     * chunks until the new ones have been loaded, so that the changes are seen in place.
     */
    public void changeView(WorldView view) throws IOException {
        ChunkCache oldChunkCache = this.chunkCache;
        this.view = view;
        synchronized (this.chunkLock) {
            this.chunkCache = this.createChunkCache(view);
        }
        oldChunkCache.close();
        this.startSendingChunks();
        this.sendMessage("Viewing " + WorldView.describe(view.commit()));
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
            for (Iterator<ChunkPos> iterator = this.sentChunks.keySet().iterator(); iterator.hasNext(); ) {
                ChunkPos pos = iterator.next();
                if (!pos.isWithin(center, ChunkCache.VIEW_DISTANCE)) {
                    iterator.remove();
                    this.connection.getOutgoingPackets().sendForgetChunk(pos.x(), pos.z());
                }
            }
            for (ChunkPos pos : center.around(ChunkCache.VIEW_DISTANCE)) {
                if (!this.isUpToDate(pos)) {
                    missingChunks.add(pos);
                }
            }
        }
        // Only this thread changes the chunk cache, so it can be read without the lock.
        ChunkCache source = this.chunkCache;
        source.setCenterChunkPos(center.x(), center.z());
        for (ChunkPos pos : missingChunks) {
            source.loadChunk(pos, chunk -> this.sendChunk(source, pos, chunk));
        }
    }

    /**
     * Check if the client has the chunk from what the player is viewing now. Must be called
     * while holding the lock.
     */
    private boolean isUpToDate(ChunkPos pos) {
        return this.sentChunks.get(pos) == this.chunkCache;
    }

    /**
     * Send a chunk, unless it already has been sent or is no longer in view.
     *
     * @param source The chunk cache that loaded the chunk.
     * @param pos The position of the chunk.
     * @param chunk The chunk, or null if it does not exist.
     */
    private void sendChunk(ChunkCache source, ChunkPos pos, @Nullable Chunk chunk) {
        synchronized (this.chunkLock) {
            if (source != this.chunkCache
                || !pos.isWithin(this.centerChunk, ChunkCache.VIEW_DISTANCE)
                || this.isUpToDate(pos)) {
                return;
            }
            try {
                if (chunk == null) {
                    if (this.sentChunks.remove(pos) != null) {
                        // The chunk only exists in what the player viewed before.
                        this.connection.getOutgoingPackets().sendForgetChunk(pos.x(), pos.z());
                    }
                    return;
                }
                this.connection.getOutgoingPackets().sendChunkWithLight(chunk);
                this.sentChunks.put(pos, source);
            } catch (IOException e) {
                // The connection was closed, which the connection thread handles.
            }
        }
    }

    /**
     * Called when the player has disconnected.
     */
    public void close() {
        this.chunkCache.close();
    }
}
