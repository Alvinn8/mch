package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.nbt.NbtByte;
import ca.bkaw.mch.nbt.NbtCompound;
import ca.bkaw.mch.nbt.NbtInt;
import ca.bkaw.mch.nbt.NbtList;
import ca.bkaw.mch.nbt.NbtLongArray;
import ca.bkaw.mch.nbt.NbtString;
import ca.bkaw.mch.nbt.NbtTag;
import ca.bkaw.mch.viewer.standalone.data.BlocksData;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;

/**
 * The contents of a chunk, converted from how it is stored on disk to what the protocol
 * uses.
 *
 * @param chunkX The x coordinate of the chunk.
 * @param chunkZ The z coordinate of the chunk.
 * @param heightmaps The packed heights of each heightmap.
 * @param sections The encoded blocks and biomes of all sections, from bottom to top.
 * @param light The light of all sections.
 */
public record EncodedChunk(int chunkX, int chunkZ, Map<HeightmapType, long[]> heightmaps, byte[] sections, LightData light) {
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
     * Convert chunk NBT from disk to what is sent in a chunk packet.
     *
     * @param chunkNbt The chunk NBT from disk.
     * @param data The data for the Minecraft version of the client.
     * @return The encoded chunk.
     */
    public static EncodedChunk fromNbt(NbtCompound chunkNbt, MinecraftData data) throws IOException {
        return new EncodedChunk(
            ((NbtInt) chunkNbt.get("xPos")).getValue(),
            ((NbtInt) chunkNbt.get("zPos")).getValue(),
            readHeightmaps(chunkNbt),
            encodeSections(chunkNbt, data),
            LightData.fromNbt(chunkNbt)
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

    private static byte[] encodeSections(NbtCompound chunkNbt, MinecraftData data) throws IOException {
        ByteArrayOutputStream sectionBytes = new ByteArrayOutputStream();
        PacketOutputStream sections = new PacketOutputStream(sectionBytes, data);
        NbtTag[] sortedSections = Arrays.stream(((NbtList) chunkNbt.get("sections")).getValue()).sorted(
            (a, b) -> {
                int aY = ((NbtByte) ((NbtCompound) a).get("Y")).getValue();
                int bY = ((NbtByte) ((NbtCompound) b).get("Y")).getValue();
                return Integer.compare(aY, bY);
            }
        ).toArray(NbtTag[]::new);
        for (NbtTag sectionNbtTag : sortedSections) {
            NbtCompound sectionNbt = (NbtCompound) sectionNbtTag;
            if (sectionNbt.get("block_states") == null) {
                // Sections right outside the world only have light.
                continue;
            }
            encodeSection(sectionNbt, sections, data);
        }
        return sectionBytes.toByteArray();
    }

    private static void encodeSection(NbtCompound sectionNbt, PacketOutputStream out, MinecraftData data) throws IOException {
        PalettedContainer blockStates = readContainer(
            PalettedContainer.Type.BLOCK_STATES,
            (NbtCompound) sectionNbt.get("block_states"),
            nbt -> blockStateId(nbt, data)
        );
        PalettedContainer biomes = readContainer(
            PalettedContainer.Type.BIOMES,
            (NbtCompound) sectionNbt.get("biomes"),
            nbt -> biomeId(nbt, data)
        );
        BlocksData blocksData = data.getBlocksData();
        out.writeShort(count(blockStates, id -> !blocksData.isAir(id))); // Non-empty block count
        out.writeShort(count(blockStates, blocksData::hasFluid)); // Fluid count
        blockStates.write(out, blocksData.getStateCount());
        biomes.write(out, data.getSynchronizedRegistries().get(BIOME_REGISTRY).size());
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
     * @param nbt The NBT with the palette and data.
     * @param globalIdGetter Gets the global id of an entry in the palette.
     */
    private static PalettedContainer readContainer(PalettedContainer.Type type, NbtCompound nbt, ToIntFunction<NbtTag> globalIdGetter) {
        NbtTag[] paletteNbt = ((NbtList) nbt.get("palette")).getValue();
        int[] palette = Arrays.stream(paletteNbt).mapToInt(globalIdGetter).toArray();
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
     * Read a block state from a palette on disk and get its global id.
     */
    private static int blockStateId(NbtTag nbt, MinecraftData data) {
        if (nbt instanceof NbtString nbtString) {
            return data.getBlocksData().resolveStateId(nbtString.getValue(), Map.of());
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
        return data.getBlocksData().resolveStateId(((NbtString) nameTag).getValue(), properties);
    }
}
