package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.nbt.NbtByte;
import ca.bkaw.mch.nbt.NbtCompound;
import ca.bkaw.mch.nbt.NbtInt;
import ca.bkaw.mch.nbt.NbtList;
import ca.bkaw.mch.nbt.NbtLongArray;
import ca.bkaw.mch.nbt.NbtString;
import ca.bkaw.mch.nbt.NbtTag;
import ca.bkaw.mch.viewer.standalone.data.BlocksData;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import ca.bkaw.mch.viewer.standalone.protocol.LightData;
import ca.bkaw.mch.viewer.standalone.protocol.PacketOutputStream;
import ca.bkaw.mch.viewer.standalone.protocol.PalettedContainer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * A chunk, with blocks and biomes converted to the ids that the protocol uses.
 * <p>
 * Chunks are shared between threads and must not be modified.
 *
 * @param chunkX The x coordinate of the chunk.
 * @param chunkZ The z coordinate of the chunk.
 * @param heightmaps The packed heights of each heightmap.
 * @param sections The sections with blocks and biomes, from bottom to top.
 * @param light The light of all sections.
 */
public record Chunk(int chunkX, int chunkZ, Map<HeightmapType, long[]> heightmaps, List<Section> sections, LightData light) {
    private static final String BIOME_REGISTRY = "minecraft:worldgen/biome";
    private static final String FALLBACK_BIOME = "minecraft:plains";

    /**
     * The heightmaps that are sent to the client. The names are the same as on disk.
     */
    public enum HeightmapType {
        WORLD_SURFACE(1),
        MOTION_BLOCKING(4),
        MOTION_BLOCKING_NO_LEAVES(5);

        private final int id;

        HeightmapType(int id) {
            this.id = id;
        }

        public int getId() {
            return this.id;
        }
    }

    /**
     * The blocks and biomes of a 16 blocks high part of a chunk.
     *
     * @param y The y coordinate of the section, in sections.
     * @param blockStates The global ids of the block states.
     * @param biomes The global ids of the biomes.
     * @param nonAirCount The number of blocks that are not air.
     * @param fluidCount The number of blocks that have a fluid.
     * @param unknownBlocks The original ids of blocks that do not exist in this version and
     *                      were replaced by a fallback, by their index in the palette of
     *                      the block states.
     */
    public record Section(
        int y,
        PalettedContainer blockStates,
        PalettedContainer biomes,
        int nonAirCount,
        int fluidCount,
        Map<Integer, String> unknownBlocks
    ) {
        private void write(PacketOutputStream out, MinecraftData data) throws IOException {
            out.writeShort(this.nonAirCount);
            out.writeShort(this.fluidCount);
            this.blockStates.write(out, data.getBlocksData().getStateCount());
            this.biomes.write(out, data.getSynchronizedRegistries().get(BIOME_REGISTRY).size());
        }
    }

    private record BlockStateName(String blockId, Map<String, String> properties) {}

    /**
     * Write all sections in the format used by the protocol.
     */
    public void writeSections(PacketOutputStream out, MinecraftData data) throws IOException {
        for (Section section : this.sections) {
            section.write(out, data);
        }
    }

    /**
     * Get the global id of the block state at a position in this chunk.
     *
     * @param x The x coordinate, in the world or relative to the chunk.
     * @param y The y coordinate in the world.
     * @param z The z coordinate, in the world or relative to the chunk.
     * @return The global id, or -1 if the position is outside of the world height.
     */
    public int getBlockStateId(int x, int y, int z) {
        Section section = this.getSection(y >> 4);
        return section != null ? section.blockStates.get(blockIndex(x, y, z)) : -1;
    }

    /**
     * Get the original id of a block that does not exist in this version, and therefore is
     * shown as a fallback block.
     *
     * @param x The x coordinate, in the world or relative to the chunk.
     * @param y The y coordinate in the world.
     * @param z The z coordinate, in the world or relative to the chunk.
     * @return The block id, or null if the block at the position is not unknown.
     */
    public @Nullable String getUnknownBlockId(int x, int y, int z) {
        Section section = this.getSection(y >> 4);
        if (section == null || section.unknownBlocks.isEmpty()) {
            return null;
        }
        return section.unknownBlocks.get(section.blockStates.getPaletteIndex(blockIndex(x, y, z)));
    }

    private @Nullable Section getSection(int sectionY) {
        for (Section section : this.sections) {
            if (section.y == sectionY) {
                return section;
            }
        }
        return null;
    }

    private static int blockIndex(int x, int y, int z) {
        return (y & 15) << 8 | (z & 15) << 4 | (x & 15);
    }

    /**
     * Read a chunk from chunk NBT from disk.
     *
     * @param chunkNbt The chunk NBT from disk.
     * @param data The data for the Minecraft version of the client.
     * @return The chunk.
     */
    public static Chunk fromNbt(NbtCompound chunkNbt, MinecraftData data) {
        List<Section> sections = readSections(chunkNbt, data);
        return new Chunk(
            ((NbtInt) chunkNbt.get("xPos")).getValue(),
            ((NbtInt) chunkNbt.get("zPos")).getValue(),
            readHeightmaps(chunkNbt),
            sections,
            LightData.fromNbt(chunkNbt, sections.size())
        );
    }

    /**
     * Read the heightmaps that the client uses. They are packed the same way on disk as in
     * the protocol.
     */
    private static Map<HeightmapType, long[]> readHeightmaps(NbtCompound chunkNbt) {
        Map<HeightmapType, long[]> heightmaps = new EnumMap<>(HeightmapType.class);
        if (chunkNbt.get("Heightmaps") instanceof NbtCompound heightmapsNbt) {
            for (HeightmapType type : HeightmapType.values()) {
                // Heightmaps can be missing, for example if the chunk is not fully generated.
                if (heightmapsNbt.get(type.name()) instanceof NbtLongArray heights) {
                    heightmaps.put(type, heights.getValue());
                }
            }
        }
        return heightmaps;
    }

    private static List<Section> readSections(NbtCompound chunkNbt, MinecraftData data) {
        List<Section> sections = new ArrayList<>();
        for (NbtTag sectionNbtTag : ((NbtList) chunkNbt.get("sections")).getValue()) {
            NbtCompound sectionNbt = (NbtCompound) sectionNbtTag;
            // Sections right outside the world only have light.
            if (sectionNbt.get("block_states") != null) {
                sections.add(readSection(sectionNbt, data));
            }
        }
        sections.sort(Comparator.comparingInt(Section::y));
        return List.copyOf(sections);
    }

    private static Section readSection(NbtCompound sectionNbt, MinecraftData data) {
        BlocksData blocksData = data.getBlocksData();
        NbtCompound blockStatesNbt = (NbtCompound) sectionNbt.get("block_states");
        NbtTag[] blockPaletteNbt = ((NbtList) blockStatesNbt.get("palette")).getValue();
        int[] blockPalette = new int[blockPaletteNbt.length];
        Map<Integer, String> unknownBlocks = new HashMap<>();
        for (int i = 0; i < blockPalette.length; i++) {
            BlockStateName name = readBlockStateName(blockPaletteNbt[i]);
            BlocksData.BlockData.State state = blocksData.findState(name.blockId, name.properties);
            if (state != null) {
                blockPalette[i] = state.getId();
            } else {
                blockPalette[i] = blocksData.getFallbackStateId();
                unknownBlocks.put(i, name.blockId);
            }
        }
        PalettedContainer blockStates = readContainer(PalettedContainer.Type.BLOCK_STATES, blockPalette, blockStatesNbt);

        NbtCompound biomesNbt = (NbtCompound) sectionNbt.get("biomes");
        int[] biomePalette = Arrays.stream(((NbtList) biomesNbt.get("palette")).getValue())
            .mapToInt(nbt -> biomeId(nbt, data))
            .toArray();
        PalettedContainer biomes = readContainer(PalettedContainer.Type.BIOMES, biomePalette, biomesNbt);

        return new Section(
            ((NbtByte) sectionNbt.get("Y")).getValue(),
            blockStates,
            biomes,
            count(blockStates, id -> !blocksData.isAir(id)),
            count(blockStates, blocksData::hasFluid),
            Map.copyOf(unknownBlocks)
        );
    }

    /**
     * Count the entries in a container that have a global id matching the predicate.
     */
    private static int count(PalettedContainer container, IntPredicate predicate) {
        int count = 0;
        for (int i = 0; i < container.size(); i++) {
            if (predicate.test(container.get(i))) {
                count++;
            }
        }
        return count;
    }

    /**
     * Read a paletted container from disk.
     *
     * @param type What the container stores.
     * @param palette The global ids of the entries in the palette.
     * @param nbt The NBT with the data.
     */
    private static PalettedContainer readContainer(PalettedContainer.Type type, int[] palette, NbtCompound nbt) {
        long[] data = nbt.get("data") instanceof NbtLongArray dataNbt ? dataNbt.getValue() : null;
        return new PalettedContainer(type, palette, data);
    }

    /**
     * Get the id of a biome, or of a fallback biome if it does not exist in this version.
     */
    private static int biomeId(NbtTag nbt, MinecraftData data) {
        List<String> biomes = data.getSynchronizedRegistries().get(BIOME_REGISTRY);
        int id = biomes.indexOf(((NbtString) nbt).getValue());
        return id != -1 ? id : data.getRegistryId(BIOME_REGISTRY, FALLBACK_BIOME);
    }

    /**
     * Read a block state from a palette on disk.
     */
    private static BlockStateName readBlockStateName(NbtTag nbt) {
        if (nbt instanceof NbtString nbtString) {
            return new BlockStateName(nbtString.getValue(), Map.of());
        }
        if (!(nbt instanceof NbtCompound nbtCompound)) {
            throw new IllegalArgumentException("Invalid block state nbt: " + nbt);
        }
        NbtTag nameTag = nbtCompound.get("id");
        NbtTag propertiesTag = nbtCompound.get("properties");
        if (nbtCompound.get("Name") instanceof NbtString oldNameTag) {
            // Chunks saved by older Minecraft versions use other names.
            nameTag = oldNameTag;
            propertiesTag = nbtCompound.get("Properties");
        }
        if (nameTag == null) {
            // An NBT list can mix strings and compounds, but in such a case the strings
            // are wrapped in a compound with an empty name.
            nameTag = nbtCompound.get("");
        }
        Map<String, String> properties = new HashMap<>();
        if (propertiesTag instanceof NbtCompound propertiesNbt) {
            for (Map.Entry<String, NbtTag> entry : propertiesNbt.entrySet()) {
                properties.put(entry.getKey(), ((NbtString) entry.getValue()).getValue());
            }
        }
        return new BlockStateName(((NbtString) nameTag).getValue(), properties);
    }
}
