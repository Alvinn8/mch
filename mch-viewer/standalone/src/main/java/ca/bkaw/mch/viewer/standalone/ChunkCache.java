package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.object.dimension.Dimension;
import ca.bkaw.mch.region.MchRegionFile;
import ca.bkaw.mch.region.RegionStorageVisitor;
import ca.bkaw.mch.repository.MchRepository;
import ca.bkaw.mch.repository.TrackedWorld;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * Loads and caches the chunks around a center chunk.
 * <p>
 * Region storage files can only be streamed from start to end, so reading a single chunk
 * costs about as much as reading all of them. Chunks are therefore loaded one region at a
 * time, and chunks a bit further away than needed are kept from each read, so that moving
 * the center does not cause the same region to be read again for every chunk moved.
 * <p>
 * This class is thread safe.
 */
public class ChunkCache implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(ChunkCache.class);

    /**
     * The distance from the center, in chunks, where chunks can be requested.
     */
    public static final int VIEW_DISTANCE = 10;
    /**
     * Regions are read when a chunk within this distance is missing. Larger than the view
     * distance so that chunks usually are loaded before they are needed.
     */
    private static final int PRELOAD_DISTANCE = VIEW_DISTANCE + 2;
    /**
     * When a region is read, chunks within this distance are kept. Chunks further away
     * are removed from the cache.
     */
    private static final int KEEP_DISTANCE = PRELOAD_DISTANCE + 4;
    /**
     * An area with a diameter smaller than a region touches at most four regions.
     */
    private static final int MAX_THREADS = 4;

    private record RegionPos(int x, int z) {
        static RegionPos of(ChunkPos chunkPos) {
            return new RegionPos(chunkPos.x() >> 5, chunkPos.z() >> 5);
        }
    }

    /**
     * Thrown to stop visiting a region when the remaining chunks are not needed.
     */
    private static class StopVisitException extends IOException {
        @Override
        public Throwable fillInStackTrace() {
            return this;
        }
    }

    private final MchRepository repository;
    private final TrackedWorld trackedWorld;
    private final String dimensionKey;
    private final Dimension dimension;
    private final MinecraftData data;
    private final ExecutorService executor = Executors.newFixedThreadPool(
        Math.min(MAX_THREADS, Runtime.getRuntime().availableProcessors()),
        Thread.ofPlatform().daemon().name("chunk-loader-", 0).factory()
    );

    private @Nullable ChunkPos center;
    /**
     * The loaded chunks. Empty for chunks that do not exist or could not be read.
     */
    private final Map<ChunkPos, Optional<Chunk>> chunks = new HashMap<>();
    private final Map<ChunkPos, List<Consumer<Chunk>>> listeners = new HashMap<>();
    private final Set<RegionPos> loadingRegions = new HashSet<>();
    private boolean closed;

    public ChunkCache(MchRepository repository, TrackedWorld trackedWorld, String dimensionKey, Dimension dimension, MinecraftData data) {
        this.repository = repository;
        this.trackedWorld = trackedWorld;
        this.dimensionKey = dimensionKey;
        this.dimension = dimension;
        this.data = data;
    }

    /**
     * Set the center chunk, start loading the chunks around it, and forget chunks and
     * listeners that are now too far away.
     */
    public synchronized void setCenterChunkPos(int chunkX, int chunkZ) {
        ChunkPos newCenter = new ChunkPos(chunkX, chunkZ);
        if (this.closed || newCenter.equals(this.center)) {
            return;
        }
        this.center = newCenter;
        this.chunks.keySet().removeIf(pos -> !pos.isWithin(newCenter, KEEP_DISTANCE));
        this.listeners.keySet().removeIf(pos -> !pos.isWithin(newCenter, VIEW_DISTANCE));
        this.loadMissingRegions();
    }

    /**
     * Get a chunk within {@link #VIEW_DISTANCE} of the center chunk.
     * <p>
     * The listener is called immediately if the chunk is cached, and otherwise from another
     * thread when it has been loaded. It is never called if the center moves too far away from
     * the chunk before it has been loaded, or if this chunk cache is closed.
     *
     * @param chunkPos The position of the chunk.
     * @param onLoad The listener to call with the chunk, or with null if the chunk does not
     *               exist or could not be read.
     */
    public void loadChunk(ChunkPos chunkPos, Consumer<@Nullable Chunk> onLoad) {
        Optional<Chunk> chunk;
        synchronized (this) {
            if (this.closed || this.center == null || !chunkPos.isWithin(this.center, VIEW_DISTANCE)) {
                return;
            }
            chunk = this.chunks.get(chunkPos);
            if (chunk == null) {
                // Everything within the view distance is already being loaded.
                this.listeners.computeIfAbsent(chunkPos, _ -> new ArrayList<>(1)).add(onLoad);
                return;
            }
        }
        onLoad.accept(chunk.orElse(null));
    }

    /**
     * Get a chunk if it has already been loaded, without waiting for it.
     *
     * @return The chunk, or null if it is not loaded or does not exist.
     */
    public synchronized @Nullable Chunk getLoadedChunk(ChunkPos chunkPos) {
        Optional<Chunk> chunk = this.chunks.get(chunkPos);
        return chunk != null ? chunk.orElse(null) : null;
    }

    /**
     * Stop loading chunks and release all cached chunks.
     */
    @Override
    public synchronized void close() {
        this.closed = true;
        this.chunks.clear();
        this.listeners.clear();
        this.executor.shutdown();
    }

    /**
     * Start reading all regions that have missing chunks, unless they are already being
     * read. Must be called while holding the lock.
     */
    private void loadMissingRegions() {
        if (this.closed || this.center == null) {
            return;
        }
        for (ChunkPos pos : this.center.around(PRELOAD_DISTANCE)) {
            if (!this.chunks.containsKey(pos)) {
                RegionPos regionPos = RegionPos.of(pos);
                if (this.loadingRegions.add(regionPos)) {
                    this.executor.execute(() -> this.loadRegion(regionPos));
                }
            }
        }
    }

    private void loadRegion(RegionPos regionPos) {
        Set<ChunkPos> wanted = this.getMissingChunks(regionPos);
        boolean stopped = false;
        try {
            if (!wanted.isEmpty()) {
                this.readRegion(regionPos, wanted);
            }
        } catch (StopVisitException e) {
            stopped = true;
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Failed to read region {}, {}", regionPos.x, regionPos.z, e);
        }
        List<Consumer<Chunk>> missingListeners = new ArrayList<>();
        synchronized (this) {
            if (!stopped) {
                // Remember the chunks that were not found, to not look for them again.
                for (ChunkPos pos : wanted) {
                    missingListeners.addAll(this.storeChunk(pos, Optional.empty()));
                }
            }
            this.loadingRegions.remove(regionPos);
            // The center may have moved while reading, so that other chunks in the region
            // now are missing.
            this.loadMissingRegions();
        }
        for (Consumer<Chunk> listener : missingListeners) {
            listener.accept(null);
        }
    }

    /**
     * Get the chunks in a region that are close enough to be kept but are not loaded.
     */
    private synchronized Set<ChunkPos> getMissingChunks(RegionPos regionPos) {
        Set<ChunkPos> missing = new HashSet<>();
        if (this.closed || this.center == null) {
            return missing;
        }
        for (ChunkPos pos : this.center.around(KEEP_DISTANCE)) {
            if (RegionPos.of(pos).equals(regionPos) && !this.chunks.containsKey(pos)) {
                missing.add(pos);
            }
        }
        return missing;
    }

    /**
     * Read chunks from a region.
     *
     * @param regionPos The region.
     * @param wanted The chunks to read. Chunks are removed when they have been handled, so
     *               those that do not exist are left when this method returns.
     * @throws StopVisitException If the chunks are no longer needed.
     */
    private void readRegion(RegionPos regionPos, Set<ChunkPos> wanted) throws IOException {
        int regionX = regionPos.x;
        int regionZ = regionPos.z;
        Dimension.RegionFileReference regionFile = this.dimension.getRegionFile(regionX, regionZ);
        if (regionFile == null) {
            return;
        }
        int[] chunkVersionNumbers = MchRegionFile.read(
            this.repository, this.trackedWorld, this.dimensionKey, regionX, regionZ, regionFile.getVersionNumber()
        );
        // The index of the last chunk to read. Nothing after it has to be decompressed.
        int lastIndex = -1;
        for (ChunkPos pos : wanted) {
            int index = (pos.z() & 31) * 32 + (pos.x() & 31);
            if (chunkVersionNumbers[index] != 0) {
                lastIndex = Math.max(lastIndex, index);
            }
        }
        if (lastIndex == -1) {
            return;
        }
        int stopIndex = lastIndex;
        try {
            RegionStorageVisitor.visitReadOnly(this.repository, this.trackedWorld, this.dimensionKey, regionX, regionZ, chunk -> {
                ChunkPos pos = new ChunkPos(regionX * 32 + chunk.getChunkX(), regionZ * 32 + chunk.getChunkZ());
                int versionNumber = chunkVersionNumbers[chunk.getIndex()];
                if (versionNumber != 0 && wanted.contains(pos)) {
                    if (!this.isRegionNeeded(regionPos)) {
                        throw new StopVisitException();
                    }
                    this.restoreChunk(chunk, pos, versionNumber);
                    wanted.remove(pos);
                }
                if (chunk.getIndex() == stopIndex) {
                    throw new StopVisitException();
                }
            });
        } catch (StopVisitException e) {
            if (!this.isRegionNeeded(regionPos)) {
                throw e;
            }
            // Everything was read.
        }
    }

    private void restoreChunk(RegionStorageVisitor.Chunk chunkStorage, ChunkPos pos, int versionNumber) {
        Chunk chunk = null;
        try {
            chunk = Chunk.fromNbt(chunkStorage.restore(versionNumber).nbt(), this.data);
        } catch (RuntimeException e) {
            // Other chunks in the region can still be read.
            LOGGER.error("Failed to restore chunk {}, {}", pos.x(), pos.z(), e);
        }
        List<Consumer<Chunk>> chunkListeners;
        synchronized (this) {
            chunkListeners = this.storeChunk(pos, Optional.ofNullable(chunk));
        }
        for (Consumer<Chunk> listener : chunkListeners) {
            listener.accept(chunk);
        }
    }

    /**
     * Store a chunk if it still is close enough. Must be called while holding the lock.
     *
     * @return The listeners that were waiting for the chunk.
     */
    private List<Consumer<Chunk>> storeChunk(ChunkPos pos, Optional<Chunk> chunk) {
        if (this.closed || this.center == null || !pos.isWithin(this.center, KEEP_DISTANCE)) {
            return List.of();
        }
        this.chunks.put(pos, chunk);
        List<Consumer<Chunk>> chunkListeners = this.listeners.remove(pos);
        return chunkListeners != null ? chunkListeners : List.of();
    }

    /**
     * Check if any chunk in the region is close enough to be loaded.
     */
    private synchronized boolean isRegionNeeded(RegionPos regionPos) {
        if (this.closed || this.center == null) {
            return false;
        }
        ChunkPos closest = new ChunkPos(
            Math.clamp(this.center.x(), regionPos.x * 32, regionPos.x * 32 + 31),
            Math.clamp(this.center.z(), regionPos.z * 32, regionPos.z * 32 + 31)
        );
        return closest.isWithin(this.center, PRELOAD_DISTANCE);
    }
}
