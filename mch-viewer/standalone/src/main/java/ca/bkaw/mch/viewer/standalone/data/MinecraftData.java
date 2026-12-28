package ca.bkaw.mch.viewer.standalone.data;

import ca.bkaw.mch.viewer.standalone.protocol.ProtocolState;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Data that is specific to a Minecraft version, like packet ids and registries.
 */
public final class MinecraftData {
    private static final String NAMESPACE = "minecraft:";

    private final String version;
    private final int protocolVersion;
    private final Map<ProtocolState, Map<String, Integer>> clientboundPackets = new EnumMap<>(ProtocolState.class);
    private final Map<ProtocolState, Map<Integer, String>> serverboundPackets = new EnumMap<>(ProtocolState.class);
    private final Map<String, List<String>> synchronizedRegistries = new LinkedHashMap<>();
    private final Map<String, Map<String, int[]>> tags = new TreeMap<>();
    private final Map<String, Integer> commandArgumentTypes = new HashMap<>();
    private final BlocksData blocksData;

    /**
     * Load data for a Minecraft version, generating it first if that has not been done.
     *
     * @param version The Minecraft version id.
     * @param cacheDirectory The directory to store data for all versions in.
     * @return The data.
     * @throws IOException If an I/O error occurs or if generation fails.
     */
    public static MinecraftData load(String version, Path cacheDirectory) throws IOException {
        Path directory = cacheDirectory.resolve(version);
        if (!Files.isDirectory(directory)) {
            MinecraftDataGenerator.generate(version, directory);
        }
        return new MinecraftData(directory);
    }

    private MinecraftData(Path directory) throws IOException {
        Path reports = directory.resolve(MinecraftDataGenerator.REPORTS);
        this.readPackets(readJson(reports.resolve("packets.json")));

        try (FileSystem jar = FileSystems.newFileSystem(directory.resolve(MinecraftDataGenerator.SERVER_JAR))) {
            JSONObject versionJson = readJson(jar.getPath("version.json"));
            this.version = versionJson.getString("id");
            this.protocolVersion = versionJson.getInt("protocol_version");

            Path data = jar.getPath("data", "minecraft");
            JSONArray synchronizedNames = new JSONArray(
                Files.readString(directory.resolve(MinecraftDataGenerator.SYNCHRONIZED_REGISTRIES))
            );
            for (Object name : synchronizedNames) {
                String registry = name.toString();
                this.synchronizedRegistries.put(registry, listIds(data.resolve(stripNamespace(registry))));
            }

            JSONObject staticRegistries = readJson(reports.resolve("registries.json"));
            this.readTags(data.resolve("tags"), staticRegistries);
            readProtocolIds(
                staticRegistries.getJSONObject("minecraft:command_argument_type").getJSONObject("entries"),
                this.commandArgumentTypes
            );

            this.blocksData = BlocksData.load(reports.resolve("blocks.json"));
        }
    }

    private void readPackets(JSONObject json) {
        for (ProtocolState state : ProtocolState.values()) {
            JSONObject directions = json.getJSONObject(state.name().toLowerCase(Locale.ROOT));

            Map<String, Integer> clientbound = new HashMap<>();
            readProtocolIds(directions.optJSONObject("clientbound", new JSONObject()), clientbound);
            this.clientboundPackets.put(state, clientbound);

            Map<String, Integer> serverbound = new HashMap<>();
            readProtocolIds(directions.optJSONObject("serverbound", new JSONObject()), serverbound);
            Map<Integer, String> serverboundNames = new HashMap<>();
            serverbound.forEach((name, id) -> serverboundNames.put(id, name));
            this.serverboundPackets.put(state, serverboundNames);
        }
    }

    private void readTags(Path tagsDirectory, JSONObject staticRegistries) throws IOException {
        // The client only accepts tags for registries it has: the ones built into the
        // game and the synchronized ones.
        Map<String, Map<String, Integer>> registryIds = new HashMap<>();
        for (String registry : staticRegistries.keySet()) {
            Map<String, Integer> ids = new HashMap<>();
            readProtocolIds(staticRegistries.getJSONObject(registry).getJSONObject("entries"), ids);
            registryIds.put(registry, ids);
        }
        this.synchronizedRegistries.forEach((registry, entries) -> {
            // Ids are determined by the order the entries are sent in.
            Map<String, Integer> ids = new HashMap<>();
            for (int i = 0; i < entries.size(); i++) {
                ids.put(entries.get(i), i);
            }
            registryIds.put(registry, ids);
        });

        for (Map.Entry<String, Map<String, Integer>> entry : registryIds.entrySet()) {
            Path directory = tagsDirectory.resolve(stripNamespace(entry.getKey()));
            Map<String, int[]> registryTags = new LinkedHashMap<>();
            for (String tag : listIds(directory)) {
                Set<Integer> ids = new LinkedHashSet<>();
                resolveTag(directory, tag, entry.getValue(), new HashSet<>(), ids);
                registryTags.put(tag, ids.stream().mapToInt(Integer::intValue).toArray());
            }
            if (!registryTags.isEmpty()) {
                this.tags.put(entry.getKey(), registryTags);
            }
        }
    }

    private static void resolveTag(Path directory, String tag, Map<String, Integer> registryIds, Set<String> visited, Set<Integer> result) throws IOException {
        if (!visited.add(tag)) {
            return;
        }
        for (Object value : readJson(directory.resolve(stripNamespace(tag) + ".json")).getJSONArray("values")) {
            // Entries are either an id or an object with an id and whether it is required.
            String id = value instanceof JSONObject json ? json.getString("id") : (String) value;
            boolean required = !(value instanceof JSONObject json) || json.optBoolean("required", true);
            if (id.startsWith("#")) {
                String nestedTag = id.substring(1);
                if (required || Files.exists(directory.resolve(stripNamespace(nestedTag) + ".json"))) {
                    resolveTag(directory, nestedTag, registryIds, visited, result);
                }
                continue;
            }
            Integer numericId = registryIds.get(id);
            if (numericId != null) {
                result.add(numericId);
            } else if (required) {
                throw new IOException("Tag " + tag + " in " + directory + " references unknown entry " + id);
            }
        }
    }

    private static void readProtocolIds(JSONObject json, Map<String, Integer> result) {
        for (String name : json.keySet()) {
            result.put(name, json.getJSONObject(name).getInt("protocol_id"));
        }
    }

    /**
     * List the ids of all json files in a directory, sorted to have a stable order.
     */
    private static List<String> listIds(Path directory) throws IOException {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        List<String> ids = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(directory)) {
            for (Path path : (Iterable<Path>) stream::iterator) {
                String name = directory.relativize(path).toString();
                if (name.endsWith(".json")) {
                    ids.add(NAMESPACE + name.substring(0, name.length() - ".json".length()));
                }
            }
        }
        Collections.sort(ids);
        return ids;
    }

    private static String stripNamespace(String id) {
        if (!id.startsWith(NAMESPACE)) {
            throw new IllegalArgumentException("Expected a vanilla id but got " + id);
        }
        return id.substring(NAMESPACE.length());
    }

    private static JSONObject readJson(Path path) throws IOException {
        return new JSONObject(Files.readString(path));
    }

    public String getVersion() {
        return this.version;
    }

    public int getProtocolVersion() {
        return this.protocolVersion;
    }

    /**
     * Get the numeric id of a packet sent to the client.
     */
    public int getClientboundPacketId(ProtocolState state, String name) {
        Integer id = this.clientboundPackets.get(state).get(name);
        if (id == null) {
            throw new IllegalArgumentException("Minecraft " + this.version + " has no clientbound packet "
                + name + " in the " + state + " state");
        }
        return id;
    }

    /**
     * Get the name of a packet received from the client, or null if there is no such packet.
     */
    public String getServerboundPacketName(ProtocolState state, int id) {
        return this.serverboundPackets.get(state).get(id);
    }

    /**
     * Get the registries to send to the client, mapped to the ids of their entries. The
     * index of an entry is its numeric id.
     */
    public Map<String, List<String>> getSynchronizedRegistries() {
        return this.synchronizedRegistries;
    }

    /**
     * Get tags by registry, mapped to the numeric ids of the entries in the tag.
     */
    public Map<String, Map<String, int[]>> getTags() {
        return this.tags;
    }

    /**
     * Get the id used by the protocol for a type of command argument.
     *
     * @throws IllegalArgumentException If the argument type does not exist.
     */
    public int getCommandArgumentTypeId(String name) {
        Integer id = this.commandArgumentTypes.get(name);
        if (id == null) {
            throw new IllegalArgumentException("Minecraft " + this.version + " has no command argument type " + name);
        }
        return id;
    }

    public BlocksData getBlocksData() {
        return this.blocksData;
    }

    /**
     * Get the id used by the protocol for an entry in a synchronized registry.
     *
     * @param registry The registry identifier.
     * @param entry The entry identifier.
     * @return The numeric id of the entry in the registry.
     * @throws IllegalArgumentException If the registry or entry does not exist.
     */
    public int getRegistryId(String registry, String entry) {
        List<String> entries = this.synchronizedRegistries.get(registry);
        if (entries == null) {
            throw new IllegalArgumentException("No synchronized registry " + registry);
        }
        int index = entries.indexOf(entry);
        if (index == -1) {
            throw new IllegalArgumentException("No entry " + entry + " in the synchronized registry " + registry);
        }
        return index;
    }
}
