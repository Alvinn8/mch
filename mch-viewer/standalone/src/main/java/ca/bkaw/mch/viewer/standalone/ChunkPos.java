package ca.bkaw.mch.viewer.standalone;

import java.util.ArrayList;
import java.util.List;

/**
 * The position of a chunk in a dimension, in chunk coordinates.
 */
public record ChunkPos(int x, int z) {
    /**
     * Check if this chunk is in the square with the given radius around a center chunk.
     */
    public boolean isWithin(ChunkPos center, int distance) {
        return Math.abs(this.x - center.x) <= distance && Math.abs(this.z - center.z) <= distance;
    }

    /**
     * Get all chunks in the square with the given radius around this chunk, closest first.
     */
    public List<ChunkPos> around(int distance) {
        int diameter = 2 * distance + 1;
        List<ChunkPos> positions = new ArrayList<>(diameter * diameter);
        positions.add(this);
        for (int ring = 1; ring <= distance; ring++) {
            for (int i = -ring; i < ring; i++) {
                // One chunk on each side of the ring.
                positions.add(new ChunkPos(this.x + i, this.z - ring));
                positions.add(new ChunkPos(this.x + ring, this.z + i));
                positions.add(new ChunkPos(this.x - i, this.z + ring));
                positions.add(new ChunkPos(this.x - ring, this.z - i));
            }
        }
        return positions;
    }
}
