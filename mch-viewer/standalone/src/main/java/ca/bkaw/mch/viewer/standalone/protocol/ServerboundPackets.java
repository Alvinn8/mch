package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.viewer.standalone.Commands;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;

import java.io.IOException;
import java.util.UUID;

public class ServerboundPackets {
    private final PlayerConnection connection;
    private PacketInputStream input; // For the packet that is being handled
    private int clientProtocolVersion;

    public ServerboundPackets(PlayerConnection connection) {
        this.connection = connection;
    }

    /**
     * Handle a packet.
     *
     * @param packetName The name of the packet.
     * @param packet The packet, after the packet id.
     * @return Whether it is a packet that we handle.
     */
    public boolean handlePacket(String packetName, PacketInputStream packet) throws IOException {
        this.input = packet;
        int contentLength = packet.available(); // The entire packet is in memory.
        return switch (this.connection.getState()) {
            case HANDSHAKE -> this.handleHandshakePacket(packetName);
            case STATUS -> this.handleStatusPacket(packetName);
            case LOGIN -> this.handleLoginPacket(packetName);
            case CONFIGURATION -> this.handleConfigurationPacket(packetName, contentLength);
            case PLAY -> this.handlePlayPacket(packetName, contentLength);
            default -> false;
        };
    }

    private boolean handleHandshakePacket(String packetName) throws IOException {
        // Only has one packet
        if (packetName.equals("minecraft:intention")) {
            this.handleHandshake();
            return true;
        }
        return false;
    }

    private boolean handleStatusPacket(String packetName) throws IOException {
        switch (packetName) {
            case "minecraft:status_request" -> this.handleStatusRequest();
            case "minecraft:ping_request" -> this.handleStatusPing();
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean handleLoginPacket(String packetName) throws IOException {
        switch (packetName) {
            case "minecraft:hello" -> this.handleLoginStart();
            case "minecraft:login_acknowledged" -> this.handleLoginAck();
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean handleConfigurationPacket(String packetName, int contentLength) throws IOException {
        switch (packetName) {
            case "minecraft:client_information" -> this.handleClientInformation();
            case "minecraft:custom_payload" -> this.handleCustomPayload(contentLength);
            case "minecraft:keep_alive" -> this.handleKeepAlive();
            case "minecraft:select_known_packs" -> this.handleSelectKnownPacks();
            case "minecraft:finish_configuration" -> this.handleFinishConfigurationAck();
            case "minecraft:custom_click_action" -> this.handleClickAction();
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean handlePlayPacket(String packetName, int contentLength) throws IOException {
        switch (packetName) {
            case "minecraft:custom_payload" -> this.handleCustomPayload(contentLength);
            case "minecraft:keep_alive" -> this.handleKeepAlive();
            case "minecraft:client_tick_end" -> this.handleClientTickEnd();
            case "minecraft:move_player_pos" -> this.handleMovePlayerPos();
            case "minecraft:move_player_rot" -> this.handleMovePlayerRot();
            case "minecraft:move_player_pos_rot" -> this.handleMovePlayerPosRot();
            case "minecraft:accept_teleportation" -> this.handleAcceptTeleportation(contentLength);
            case "minecraft:chat_command" -> this.handleChatCommand();
            case "minecraft:custom_click_action" -> this.handleClickAction();
            case "minecraft:change_game_mode" -> this.handleChangeGameMode();
            case "minecraft:player_input" -> this.handlePlayerInput();
            default -> {
                return false;
            }
        }
        return true;
    }

    // ==========================
    //        HANDSHAKE
    // ==========================

    public void handleHandshake() throws IOException {
        int protocolVersion = this.input.readVarInt();
        this.clientProtocolVersion = protocolVersion;
        String serverAddress = this.input.readString();
        int serverPort = this.input.readUnsignedShort();
        int intent = this.input.readVarInt();

        System.out.println("Handshake packet received:");
        System.out.println("Protocol Version: " + protocolVersion);
        System.out.println("Server Address: " + serverAddress);
        System.out.println("Server Port: " + serverPort);
        System.out.println("Intent: " + intent);

        // Update the connection state based on the next state
        if (intent == 1) {
            this.connection.setState(ProtocolState.STATUS);
        } else if (intent == 2) {
            this.connection.setState(ProtocolState.LOGIN);
        } else {
            System.out.println("Unknown next state: " + intent);
        }
    }

    // ==========================
    //          STATUS
    // ==========================

    private void handleStatusRequest() throws IOException {
        // No input. Reply with status.
        this.connection.getOutgoingPackets().sendStatusResponse();
    }

    private void handleStatusPing() throws IOException {
        long payload = this.input.readLong();
        this.connection.getOutgoingPackets().sendStatusPong(payload);
    }

    // ==========================
    //          LOGIN
    // ==========================

    private void handleLoginStart() throws IOException {
        String username = this.input.readString();
        UUID uuid = this.input.readUUID();
        MinecraftData data = this.connection.getData();
        if (this.clientProtocolVersion != data.getProtocolVersion()) {
            // Packet ids and registries only match for the exact protocol version.
            this.connection.getOutgoingPackets().sendLoginDisconnect("Please connect using Minecraft " + data.getVersion());
            this.connection.close();
            return;
        }
        this.connection.setProfile(uuid, username);
        this.connection.getOutgoingPackets().sendLoginCompression();
        this.connection.getOutgoingPackets().sendLoginSuccess(uuid, username);
    }

    private void handleLoginAck() throws IOException {
        // No input. Change to configuration state.
        this.connection.setState(ProtocolState.CONFIGURATION);
        this.connection.getOutgoingPackets().sendSelectKnownPacks();
    }

    // ==========================
    //       CONFIGURATION
    // ==========================

    private void handleSelectKnownPacks() throws IOException {
        MinecraftData data = this.connection.getData();
        boolean hasVanillaPack = false;
        int count = this.input.readVarInt();
        for (int i = 0; i < count; i++) {
            String namespace = this.input.readString();
            String id = this.input.readString();
            String version = this.input.readString();
            if (namespace.equals("minecraft") && id.equals("core") && version.equals(data.getVersion())) {
                hasVanillaPack = true;
            }
        }
        if (!hasVanillaPack) {
            // We only send the ids of registry entries, so the client must have the contents.
            this.connection.getOutgoingPackets().sendConfigurationDisconnect("Your client is missing the vanilla data for Minecraft " + data.getVersion());
            this.connection.close();
            return;
        }
        this.connection.openMenu();
    }

    private void handleClientInformation() throws IOException {
        String locale = this.input.readString();
        int viewDistance = this.input.readVarInt();
        int chatMode = this.input.readVarInt();
        boolean chatColors = this.input.readBoolean();
        int skinParts = this.input.readUnsignedByte();
        int mainHand = this.input.readVarInt();
        boolean enableTextFiltering = this.input.readBoolean();
        boolean allowServerListings = this.input.readBoolean();
        int particleStatus = this.input.readVarInt();

        System.out.println("Client Information packet received:");
        System.out.println("Language: " + locale);
        System.out.println("View Distance: " + viewDistance);
        System.out.println("Chat Mode: " + chatMode);
        System.out.println("Chat Colors: " + chatColors);
        System.out.println("Skin Parts: " + skinParts);
        System.out.println("Main Hand: " + mainHand);
        System.out.println("Enable Text Filtering: " + enableTextFiltering);
        System.out.println("Allow Server Listings: " + allowServerListings);
        System.out.println("Particle Status: " + particleStatus);
    }

    private void handleCustomPayload(int contentLength) throws IOException {
        String channel = this.input.readString();
        if (channel.equals("minecraft:brand")) {
            String brand = this.input.readString();
            System.out.println("Client Brand: " + brand);
            return;
        }
        byte[] data = new byte[contentLength - this.input.byteSizeOfString(channel)];
        this.input.readFully(data);

        System.out.println("Plugin Message packet received:");
        System.out.println("Channel: " + channel);
        System.out.println("Data Length: " + data.length);
    }

    private void handleKeepAlive() throws IOException {
        this.input.readLong();
    }

    private void handleClickAction() throws IOException {
        String id = this.input.readString();
        int payloadLength = this.input.readVarInt();
        byte[] payload = new byte[payloadLength];
        this.input.readFully(payload);
        System.out.println("Click Action packet received:");
        System.out.println("ID: " + id);
        System.out.println("Payload Length: " + payloadLength);
        this.connection.handleDialogClick(id);
    }

    private void handleFinishConfigurationAck() throws IOException {
        this.connection.setState(ProtocolState.PLAY);
        this.connection.getOutgoingPackets().sendPlayLogin();
        this.connection.getOutgoingPackets().sendEntityEvent(1, 26); // 1 = player entity id, 26 = op permission level 2
        this.connection.getOutgoingPackets().sendPlayerInfo(this.connection.getUuid(), this.connection.getUsername());
        this.connection.getOutgoingPackets().sendCommands();
        this.connection.getPlayer().teleport(0, 64, 0);
        this.connection.getOutgoingPackets().sendGameEvent((byte) 13); // Start waiting for chunks
        this.connection.getPlayer().startSendingChunks();
    }

    // ==========================
    //            PLAY
    // ==========================

    private void handleClientTickEnd() {
        // No input. Do nothing.
    }

    private void handleMovePlayerPos() throws IOException {
        double x = this.input.readDouble();
        double y = this.input.readDouble();
        double z = this.input.readDouble();
        byte flags = this.input.readByte();
        this.connection.getPlayer().handleMove(x, y, z);
    }

    private void handleMovePlayerRot() throws IOException {
        float yaw = this.input.readFloat();
        float pitch = this.input.readFloat();
        byte flags = this.input.readByte();
        this.connection.getPlayer().updateRotation(yaw, pitch);
    }

    private void handleMovePlayerPosRot() throws IOException {
        double x = this.input.readDouble();
        double y = this.input.readDouble();
        double z = this.input.readDouble();
        float yaw = this.input.readFloat();
        float pitch = this.input.readFloat();
        byte flags = this.input.readByte();
        this.connection.getPlayer().handleMove(x, y, z);
        this.connection.getPlayer().updateRotation(yaw, pitch);

    }

    private void handleAcceptTeleportation(int contentLength) throws IOException {
        int teleportId = this.input.readVarInt();
        // Newer versions also send the position, which we already know. Trust the client.
        this.input.skipNBytes(contentLength - this.input.byteSizeOfVarInt(teleportId));
        this.connection.getPlayer().handleTeleportConfirmed(teleportId);
    }

    private void handleChatCommand() throws IOException {
        String command = this.input.readString();
        Commands.handle(this.connection.getPlayer(), command);
    }

    /**
     * Sent when the player picks a game mode in the game mode switcher (F3 + F4).
     */
    private void handleChangeGameMode() throws IOException {
        int gameModeId = this.input.readVarInt();
        this.connection.getOutgoingPackets().sendGameMode(this.connection.getUuid(), gameModeId);
    }

    private void handlePlayerInput() throws IOException {
        byte flags = this.input.readByte();
    }
}
