package ca.bkaw.mch.viewer.standalone.data;

import org.jetbrains.annotations.Nullable;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class BlocksData {
    /**
     * The block shown in place of block states that do not exist in this version.
     */
    private static final String FALLBACK_BLOCK = "minecraft:bedrock";

    // The data generator does not report which blocks are air or have fluids.
    private static final Set<String> AIR_BLOCKS = Set.of(
        "minecraft:air",
        "minecraft:cave_air",
        "minecraft:void_air"
    );

    /**
     * Blocks that always have a fluid, unlike those that can be waterlogged.
     */
    private static final Set<String> FLUID_BLOCKS = Set.of(
        "minecraft:water",
        "minecraft:lava",
        "minecraft:bubble_column",
        "minecraft:kelp",
        "minecraft:kelp_plant",
        "minecraft:seagrass",
        "minecraft:tall_seagrass"
    );

    private final Map<String, BlockData> blocks;
    private final int stateCount;
    private final BitSet airStates = new BitSet();
    private final BitSet fluidStates = new BitSet();

    public BlocksData(Map<String, BlockData> blocks) {
        this.blocks = blocks;
        this.stateCount = blocks.values().stream().mapToInt(block -> block.states.length).sum();
        blocks.forEach((blockId, block) -> {
            for (BlockData.State state : block.states) {
                this.airStates.set(state.id, AIR_BLOCKS.contains(blockId));
                this.fluidStates.set(state.id, FLUID_BLOCKS.contains(blockId) || state.isWaterlogged());
            }
        });
    }

    public static BlocksData load(Path path) throws IOException {
        Map<String, BlockData> blocks = new HashMap<>();
        JSONObject json = new JSONObject(Files.readString(path));
        for (String blockId : json.keySet()) {
            JSONObject blockJson = json.getJSONObject(blockId);
            BlockData blockData = BlockData.load(blockJson);
            blocks.put(blockId, blockData);
        }
        return new BlocksData(blocks);
    }

    @Nullable
    public BlockData getBlockData(String blockId) {
        return this.blocks.get(blockId);
    }

    /**
     * Get the total number of block states of all blocks.
     */
    public int getStateCount() {
        return this.stateCount;
    }

    /**
     * Check whether the block state with a global id is a type of air.
     */
    public boolean isAir(int stateId) {
        return this.airStates.get(stateId);
    }

    /**
     * Check whether the block state with a global id has a fluid, including waterlogged
     * blocks.
     */
    public boolean hasFluid(int stateId) {
        return this.fluidStates.get(stateId);
    }

    /**
     * Find a block state.
     *
     * @param blockId The block identifier.
     * @param properties The property values by name. Properties that are left out have
     *                   their default value.
     * @return The block state, or null if it does not exist in this version.
     */
    @Nullable
    public BlockData.State findState(String blockId, Map<String, String> properties) {
        BlockData blockData = this.getBlockData(blockId);
        return blockData != null ? blockData.findBlockStateByName(properties) : null;
    }

    /**
     * Get the global id of the block state to show in place of those that do not exist.
     */
    public int getFallbackStateId() {
        return this.blocks.get(FALLBACK_BLOCK).getDefaultId();
    }

    public static class BlockData {
        private final Property[] properties;
        private final State[] states;
        private final State defaultState;

        public BlockData(Property[] properties, State[] states, State defaultState) {
            this.properties = properties;
            this.states = states;
            this.defaultState = defaultState;
        }

        public static BlockData load(JSONObject json) {
            List<Property> properties = new ArrayList<>();
            List<State> states = new ArrayList<>();
            State defaultState = null;

            if (json.has("properties")) {
                JSONObject propertiesJson = json.getJSONObject("properties");
                for (String propertyName : propertiesJson.keySet()) {
                    JSONArray propertyValues = propertiesJson.getJSONArray(propertyName);
                    String[] values = new String[propertyValues.length()];
                    for (int i = 0; i < propertyValues.length(); i++) {
                        values[i] = propertyValues.getString(i);
                    }
                    Property property = new Property(propertyName, values);
                    properties.add(property);
                }
            }

            JSONArray statesJson = json.getJSONArray("states");
            for (int i = 0; i < statesJson.length(); i++) {
                JSONObject stateJson = statesJson.getJSONObject(i);
                int id = stateJson.getInt("id");
                Map<Property, String> propertyValues = new HashMap<>();
                if (stateJson.has("properties")) {
                    JSONObject propertyValuesJson = stateJson.getJSONObject("properties");
                    for (String propertyName : propertyValuesJson.keySet()) {
                        String value = propertyValuesJson.getString(propertyName).intern();
                        Property property = properties.stream().filter(p -> p.name.equals(propertyName)).findFirst().orElseThrow();
                        propertyValues.put(property, value);
                    }
                }
                State state = new State(id, propertyValues);
                states.add(state);
                if (stateJson.optBoolean("default", false)) {
                    defaultState = state;
                }
            }
            return new BlockData(properties.toArray(new Property[0]), states.toArray(new State[0]), defaultState);
        }

        public State getDefaultState() {
            return this.defaultState;
        }

        public int getDefaultId() {
            return this.defaultState.getId();
        }

        @Nullable
        public Property getProperty(String propertyName) {
            for (Property property : this.properties) {
                if (property.name.equals(propertyName)) {
                    return property;
                }
            }
            return null;
        }

        /**
         * Find the state with the given property values by name, using the default value
         * for properties that are left out.
         *
         * @return The state, or null if a property or value does not exist.
         */
        @Nullable
        public State findBlockStateByName(Map<String, String> properties) {
            if (properties.isEmpty()) {
                return this.defaultState;
            }
            Map<Property, String> propertyValues = new HashMap<>(this.defaultState.getPropertyValues());
            for (Map.Entry<String, String> entry : properties.entrySet()) {
                Property property = this.getProperty(entry.getKey());
                if (property == null || !property.hasValue(entry.getValue())) {
                    return null;
                }
                propertyValues.put(property, entry.getValue());
            }
            return this.findExactBlockState(propertyValues);
        }

        @Nullable
        public State findExactBlockState(Map<Property, String> propertyValues) {
            for (State state : this.states) {
                if (state.getPropertyValues().equals(propertyValues)) {
                    return state;
                }
            }
            return null;
        }

        public static class Property {
            private final String name;
            private final String[] values;

            public Property(String name, String[] values) {
                this.name = name;
                this.values = new String[values.length];
                for (int i = 0; i < values.length; i++) {
                    this.values[i] = values[i].intern();
                }
            }

            public boolean hasValue(String value) {
                for (String v : this.values) {
                    if (v.equals(value)) {
                        return true;
                    }
                }
                return false;
            }
        }

        public static class State {
            private final int id;
            private final Map<Property, String> propertyValues;

            public State(int id, Map<Property, String> propertyValues) {
                this.id = id;
                this.propertyValues = propertyValues;
            }

            public int getId() {
                return this.id;
            }

            private boolean isWaterlogged() {
                for (Map.Entry<Property, String> entry : this.propertyValues.entrySet()) {
                    if (entry.getKey().name.equals("waterlogged")) {
                        return entry.getValue().equals("true");
                    }
                }
                return false;
            }

            public Map<Property, String> getPropertyValues() {
                return Collections.unmodifiableMap(this.propertyValues);
            }
        }
    }
}
