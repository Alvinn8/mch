package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.nbt.NbtString;
import ca.bkaw.mch.viewer.standalone.ChunkCache;
import ca.bkaw.mch.viewer.standalone.Chunk;
import ca.bkaw.mch.viewer.standalone.Dialog;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ClientboundPackets {
    private final int DEFAULT_GAMEMODE = 3; // 3 = spectator
    private final PlayerConnection connection;
    private final PacketFraming framing;
    private boolean finishingConfiguration;

    public ClientboundPackets(PlayerConnection connection, PacketFraming framing) {
        this.connection = connection;
        this.framing = framing;
    }

    @FunctionalInterface
    private interface PacketWriter {
        void write(PacketOutputStream out) throws IOException;
    }

    private synchronized void sendPacket(String packetName, PacketWriter writer) throws IOException {
        int packetId = this.connection.getData().getClientboundPacketId(this.connection.getState(), packetName);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PacketOutputStream buffer = new PacketOutputStream(bytes, this.connection.getData());
        buffer.writeVarInt(packetId);
        writer.write(buffer);

        this.framing.writePacket(bytes);
    }

    public void sendStatusResponse() throws IOException {
        JSONObject json = new JSONObject();
        JSONObject version = new JSONObject();
        version.put("name", this.connection.getData().getVersion());
        version.put("protocol", this.connection.getData().getProtocolVersion());
        json.put("version", version);
        JSONObject players = new JSONObject();
        players.put("max", 100);
        players.put("online", 0);
        json.put("players", players);
        JSONObject description = new JSONObject();
        description.put("text", "mch viewer");
        json.put("description", description);
        this.sendPacket("minecraft:status_response", out -> out.writeString(json.toString()));
    }

    public void sendStatusPong(long payload) throws IOException {
        this.sendPacket("minecraft:pong_response", out -> out.writeLong(payload));
    }

    /**
     * Enable compression. Everything that is sent and received after this packet uses it.
     */
    public synchronized void sendLoginCompression() throws IOException {
        this.sendPacket("minecraft:login_compression", out -> out.writeVarInt(PacketFraming.COMPRESSION_THRESHOLD));
        this.framing.enableCompression();
    }

    public void sendLoginSuccess(UUID uuid, String username) throws IOException {
        this.sendPacket("minecraft:login_finished", out -> {
            // Game profile
            out.writeUUID(uuid);
            out.writeString(username);
            out.writeVarInt(0); // Length of the Properties array
            // Session ID
            UUID sessionId = UUID.randomUUID();
            out.writeUUID(sessionId);
        });
    }

    public void sendLoginDisconnect(String reason) throws IOException {
        // Unlike in other states, the text component is json during login.
        this.sendPacket("minecraft:login_disconnect", out -> out.writeString(JSONObject.quote(reason)));
    }

    public void sendConfigurationDisconnect(String reason) throws IOException {
        this.sendPacket("minecraft:disconnect", out -> out.writeNbt(new NbtString(reason)));
    }

    public void sendSelectKnownPacks() throws IOException {
        this.sendPacket("minecraft:select_known_packs", out -> {
            out.writeVarInt(1);
            out.writeString("minecraft");
            out.writeString("core");
            out.writeString(this.connection.getData().getVersion());
        });
    }

    public void sendRegistries() throws IOException {
        MinecraftData data = this.connection.getData();
        for (Map.Entry<String, List<String>> registry : data.getSynchronizedRegistries().entrySet()) {
            this.sendPacket("minecraft:registry_data", out -> {
                out.writeString(registry.getKey());
                out.writeVarInt(registry.getValue().size());
                for (String entry : registry.getValue()) {
                    out.writeString(entry);
                    // No data, the client reads it from its vanilla data pack.
                    out.writeBoolean(false);
                }
            });
        }
    }

    public void sendTags() throws IOException {
        this.sendPacket("minecraft:update_tags", out -> {
            Map<String, Map<String, int[]>> registries = this.connection.getData().getTags();
            out.writeVarInt(registries.size());
            for (Map.Entry<String, Map<String, int[]>> registry : registries.entrySet()) {
                out.writeString(registry.getKey());
                out.writeVarInt(registry.getValue().size());
                for (Map.Entry<String, int[]> tag : registry.getValue().entrySet()) {
                    out.writeString(tag.getKey());
                    out.writeVarInt(tag.getValue().length);
                    for (int id : tag.getValue()) {
                        out.writeVarInt(id);
                    }
                }
            }
        });
    }

    /**
     * Send a keep alive, if the connection is in a state where that is possible.
     */
    public synchronized void sendKeepAlive() throws IOException {
        ProtocolState state = this.connection.getState();
        if (state == ProtocolState.PLAY
            || (state == ProtocolState.CONFIGURATION && !this.finishingConfiguration)) {
            this.sendPacket("minecraft:keep_alive", out -> out.writeLong(System.currentTimeMillis()));
        }
    }

    public synchronized void sendFinishConfiguration() throws IOException {
        // The client expects play packets after this, but we remain in the configuration
        // state until it acknowledges. No keep alives can be sent in between.
        this.finishingConfiguration = true;
        this.sendPacket("minecraft:finish_configuration", _ -> {
            // No content
        });
    }

    public void sendShowDialog(Dialog dialog) throws IOException {
        boolean inPlay = this.connection.getState() == ProtocolState.PLAY;
        this.sendPacket("minecraft:show_dialog", out -> {
            if (inPlay) {
                out.writeVarInt(0); // The dialog is sent inline, not as a registry id.
            }
            out.writeNbt(dialog.toNbt(inPlay));
        });
    }

    public void sendPlayLogin() throws IOException {
        this.sendPacket("minecraft:login", out -> {
            out.writeInt(1); // Entity ID of player
            out.writeBoolean(false); // Hardcore
            out.writeVarInt(1); // Length of dimensions array
            out.writeString("minecraft:overworld"); // Dimension name
            out.writeVarInt(1); // Max players (unused by client)
            out.writeVarInt(ChunkCache.VIEW_DISTANCE);
            out.writeVarInt(10); // Simulation distance
            out.writeBoolean(false); // Reduced debug info
            out.writeBoolean(true); // Show respawn screen
            out.writeBoolean(false); // Do limited crafting (unused by client)
            out.writeRegistryId("minecraft:dimension_type", "minecraft:overworld");
            out.writeString("minecraft:overworld"); // Dimension name of player
            out.writeLong(0); // Hashed seed. Is this important? Used for biome noise.
            out.writeVarInt(DEFAULT_GAMEMODE);
            out.writeVarInt(0); // Previous game mode. 0 = undefined.
            out.writeBoolean(false); // Is debug world
            out.writeBoolean(false); // Is flat world
            out.writeBoolean(false); // No death location provided.
            out.writeVarInt(0); // Portal cooldown
            out.writeVarInt(63); // Sea level
            out.writeBoolean(false); // Online mode
            out.writeBoolean(false); // Enforce secure chat.
        });
    }

    public void sendEntityEvent(int entityId, int eventId) throws IOException {
        this.sendPacket("minecraft:entity_event", out -> {
            out.writeInt(entityId);
            out.writeByte(eventId);
        });
    }

    public void sendPlayerInfo(UUID uuid, String username) throws IOException {
        this.sendPacket("minecraft:player_info_update", out -> {
            out.writeByte(0x01 | 0x04);
            out.writeVarInt(1); // Length of entries
            out.writeUUID(uuid);
            // Add player
            out.writeString(username);
            out.writeVarInt(0); // Length of the Properties array
            // Update game mode
            out.writeVarInt(DEFAULT_GAMEMODE);
        });
    }

    public void sendGameMode(UUID uuid, int gameModeId) throws IOException {
        this.sendPacket("minecraft:player_info_update", out -> {
            out.writeByte(0x04); // Actions. 0x04 = update game mode.
            out.writeVarInt(1); // Length of entries
            out.writeUUID(uuid);
            out.writeVarInt(gameModeId);
        });
        this.sendGameEvent((byte) 3, gameModeId); // 3 = change game mode
    }

    public void sendPlayerPosition(int teleportId, double x, double y, double z, float yaw, float pitch) throws IOException {
        this.sendPacket("minecraft:player_position", out -> {
            out.writeVarInt(teleportId);
            out.writeDouble(x);
            out.writeDouble(y);
            out.writeDouble(z);
            out.writeDouble(0); // Velocity X
            out.writeDouble(0); // Velocity Y
            out.writeDouble(0); // Velocity Z
            out.writeFloat(yaw);
            out.writeFloat(pitch);
            out.writeInt(0); // Flags. Only absolute values are used.
        });
    }

    public void sendCommands() throws IOException {
        this.sendPacket("minecraft:commands", out -> {
            out.writeVarInt(8); // Length of nodes
            // Node 0: root
            out.writeByte(0); // Flags. 0 = root node.
            out.writeVarInt(3); // Length of children
            out.writeVarInt(1);
            out.writeVarInt(3);
            out.writeVarInt(5);
            // Node 1: tp
            out.writeByte(1); // Flags. 1 = literal node.
            out.writeVarInt(1); // Length of children
            out.writeVarInt(2);
            out.writeString("tp");
            // Node 2: location
            out.writeByte(2 | 0x04); // Flags. 2 = argument node, 0x04 = executable.
            out.writeVarInt(0); // Length of children
            out.writeString("location");
            out.writeVarInt(this.connection.getData().getCommandArgumentTypeId("minecraft:vec3"));
            // Node 3: gamemode
            out.writeByte(1);
            out.writeVarInt(1); // Length of children
            out.writeVarInt(4);
            out.writeString("gamemode");
            // Node 4: gamemode argument
            out.writeByte(2 | 0x04);
            out.writeVarInt(0); // Length of children
            out.writeString("gamemode");
            out.writeVarInt(this.connection.getData().getCommandArgumentTypeId("minecraft:gamemode"));
            // Node 5: commit
            out.writeByte(1 | 0x04);
            out.writeVarInt(2); // Length of children
            out.writeVarInt(6);
            out.writeVarInt(7);
            out.writeString("commit");
            // Node 6: older
            out.writeByte(1 | 0x04);
            out.writeVarInt(0); // Length of children
            out.writeString("older");
            // Node 7: newer
            out.writeByte(1 | 0x04);
            out.writeVarInt(0); // Length of children
            out.writeString("newer");
            // End of nodes
            out.writeVarInt(0); // Index of the root node
        });
    }

    public void sendSystemChat(String message) throws IOException {
        this.sendPacket("minecraft:system_chat", out -> {
            out.writeNbt(new NbtString(message));
            out.writeBoolean(false); // actionbar = false
        });
    }

    public void sendGameEvent(byte event) throws IOException {
        this.sendGameEvent(event, 0);
    }

    public void sendGameEvent(byte event, float value) throws IOException {
        this.sendPacket("minecraft:game_event", out -> {
            out.writeByte(event);
            out.writeFloat(value);
        });
    }

    public void sendSetCenterChunk(int chunkX, int chunkZ) throws IOException {
        this.sendPacket("minecraft:set_chunk_cache_center", out -> {
            out.writeVarInt(chunkX);
            out.writeVarInt(chunkZ);
        });
    }

    /**
     * Tell the client to unload a chunk.
     */
    public void sendForgetChunk(int chunkX, int chunkZ) throws IOException {
        this.sendPacket("minecraft:forget_level_chunk", out -> {
            // The position is packed in a long, with z in the upper half.
            out.writeInt(chunkZ);
            out.writeInt(chunkX);
        });
    }

    public void sendChunkWithLight(Chunk chunk) throws IOException {
        ByteArrayOutputStream sections = new ByteArrayOutputStream();
        chunk.writeSections(new PacketOutputStream(sections, this.connection.getData()), this.connection.getData());
        this.sendPacket("minecraft:level_chunk_with_light", out -> {
            out.writeInt(chunk.chunkX());
            out.writeInt(chunk.chunkZ());
            out.writeVarInt(chunk.heightmaps().size()); // Length of heightmaps.
            for (Map.Entry<Chunk.HeightmapType, long[]> heightmap : chunk.heightmaps().entrySet()) {
                out.writeVarInt(heightmap.getKey().getId());
                out.writeVarInt(heightmap.getValue().length);
                for (long l : heightmap.getValue()) {
                    out.writeLong(l);
                }
            }
            out.writeVarInt(sections.size()); // Length of data.
            sections.writeTo(out);
            out.writeVarInt(0); // Length of block entities.
            chunk.light().write(out);
        });
    }
}
