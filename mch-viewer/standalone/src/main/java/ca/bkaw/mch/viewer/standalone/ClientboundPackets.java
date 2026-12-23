package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.nbt.NbtByte;
import ca.bkaw.mch.nbt.NbtCompound;
import ca.bkaw.mch.nbt.NbtList;
import ca.bkaw.mch.nbt.NbtString;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class ClientboundPackets {
    private final PlayerConnection connection;
    private final PacketOutputStream output;

    public ClientboundPackets(PlayerConnection connection, PacketOutputStream output) {
        this.connection = connection;
        this.output = output;
    }

    @FunctionalInterface
    private interface PacketWriter {
        void write(PacketOutputStream out) throws IOException;
    }

    private synchronized void sendPacket(String packetName, PacketWriter writer) throws IOException {
        int packetId = this.connection.getData().getClientboundPacketId(this.connection.getState(), packetName);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PacketOutputStream buffer = new PacketOutputStream(bytes);
        buffer.writeVarInt(packetId);
        writer.write(buffer);

        this.output.writeVarInt(bytes.size());
        bytes.writeTo(this.output);
        this.output.flush();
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
        description.put("text", "MCH Viewer");
        json.put("description", description);
        this.sendPacket("minecraft:status_response", out -> out.writeString(json.toString()));
    }

    public void sendStatusPong(long payload) throws IOException {
        this.sendPacket("minecraft:pong_response", out -> out.writeLong(payload));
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

    public void sendFinishConfiguration() throws IOException {
        this.sendPacket("minecraft:finish_configuration", _ -> {
            // No content
        });
    }

    public void sendShowDialog() throws IOException {
        this.sendPacket("minecraft:show_dialog", out -> {
            NbtCompound nbt = new NbtCompound();
            nbt.set("type", new NbtString("minecraft:multi_action"));
            nbt.set("title", new NbtString("MCH Viewer"));
            nbt.set("can_close_with_escape", new NbtByte((byte) 0));
            List<NbtCompound> actions = new ArrayList<>();
            NbtCompound action = new NbtCompound();
            action.set("label", new NbtString("Hello, world!"));
            NbtCompound actionValue = new NbtCompound();
            actionValue.set("type", new NbtString("custom"));
            actionValue.set("id", new NbtString("mch:hello_world"));
            action.set("action", actionValue);
            actions.add(action);
            nbt.set("actions", new NbtList(NbtCompound.ID, actions.toArray(NbtCompound[]::new)));
            out.writeNbt(nbt);
        });
    }

}
