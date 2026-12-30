package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.viewer.standalone.Dialog;
import ca.bkaw.mch.viewer.standalone.Player;
import ca.bkaw.mch.viewer.standalone.Server;
import ca.bkaw.mch.viewer.standalone.WorldView;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.Socket;
import java.util.UUID;

public class PlayerConnection {
    private static final Logger LOGGER = LoggerFactory.getLogger(PlayerConnection.class);
    private static final int KEEP_ALIVE_INTERVAL_MILLIS = 15_000;
    private static final int READ_TIMEOUT_MILLIS = 30_000;

    private final Server server;
    private final Socket socket;
    private final MinecraftData data;
    private final Thread thread;
    private final Thread keepAliveThread;
    private final PacketFraming framing;
    private final ServerboundPackets incomingPackets;
    private final ClientboundPackets outgoingPackets;
    private volatile ProtocolState state = ProtocolState.HANDSHAKE;
    private @Nullable UUID uuid;
    private @Nullable String username;
    private @Nullable Dialog dialog;
    private @Nullable Player player;

    public PlayerConnection(Server server, Socket socket, MinecraftData data) throws IOException {
        this.server = server;
        this.socket = socket;
        this.data = data;
        this.framing = new PacketFraming(socket.getInputStream(), socket.getOutputStream(), data);
        this.incomingPackets = new ServerboundPackets(this);
        this.outgoingPackets = new ClientboundPackets(this, this.framing);
        socket.setSoTimeout(READ_TIMEOUT_MILLIS);
        String address = socket.getInetAddress() + ":" + socket.getPort();
        this.keepAliveThread = Thread.ofVirtual().name("keep-alive-" + address).unstarted(this::runKeepAlive);
        this.thread = Thread.ofVirtual().name("connection-" + address).unstarted(() -> {
            try {
                while (true) {
                    this.handleInput();
                }
            } catch (IOException e) {
                LOGGER.info("Connection closed: {} ({})", address, e.toString());
            } finally {
                this.keepAliveThread.interrupt();
                this.server.removePlayerConnection(this);
                if (this.player != null) {
                    this.player.close();
                }
                try {
                    socket.close();
                } catch (IOException e) {
                    LOGGER.warn("Failed to close the connection {}", address, e);
                }
            }
        });
        this.keepAliveThread.start();
        this.thread.start();
    }

    private void runKeepAlive() {
        try {
            while (true) {
                Thread.sleep(KEEP_ALIVE_INTERVAL_MILLIS);
                this.outgoingPackets.sendKeepAlive();
            }
        } catch (InterruptedException | IOException e) {
            // The connection was closed, which the connection thread handles.
        }
    }

    private void handleInput() throws IOException {
        PacketInputStream packet = this.framing.readPacket();
        int packetId = packet.readVarInt();
        String packetName = this.data.getServerboundPacketName(this.state, packetId);
        LOGGER.trace("Received packet {} with id {} and length {}", packetName, packetId, packet.available());
        if (packetName == null || !this.incomingPackets.handlePacket(packetName, packet)) {
            LOGGER.debug("Unhandled packet {} with id {}", packetName, packetId);
        }
    }

    public void close() throws IOException {
        this.socket.close();
    }

    public MinecraftData getData() {
        return this.data;
    }

    public ProtocolState getState() {
        return this.state;
    }

    public void setState(ProtocolState protocolState) {
        this.state = protocolState;
        LOGGER.debug("The connection is now in the {} state", protocolState);
    }

    public ServerboundPackets getIncomingPackets() {
        return this.incomingPackets;
    }

    public ClientboundPackets getOutgoingPackets() {
        return this.outgoingPackets;
    }

    public void setProfile(@NotNull UUID uuid, @NotNull String username) {
        this.uuid = uuid;
        this.username = username;
    }

    public @NotNull UUID getUuid() {
        if (this.uuid == null) {
            throw new IllegalStateException("The player has not logged in yet. Currently in state: " + this.state);
        }
        return this.uuid;
    }

    public @NotNull String getUsername() {
        if (this.username == null) {
            throw new IllegalStateException("The player has not logged in yet. Currently in state: " + this.state);
        }
        return this.username;
    }

    /**
     * Let the player choose what to view.
     */
    public void openMenu() throws IOException {
        this.server.getMenu().open(this);
    }

    public void showDialog(Dialog dialog) throws IOException {
        this.dialog = dialog;
        this.outgoingPackets.sendShowDialog(dialog);
    }

    public void handleDialogClick(String clickActionId) throws IOException {
        Dialog.Button button = this.dialog != null ? this.dialog.getClickedButton(clickActionId) : null;
        if (button != null) {
            // The client closes the dialog when a button is clicked.
            this.dialog = null;
            button.action().run();
        }
    }

    /**
     * Show a world to the player. Enters the game if the player is not already in it.
     */
    public void view(WorldView view) throws IOException {
        if (this.player != null) {
            this.player.changeView(view);
            return;
        }
        this.player = new Player(this, view);
        // Registries can only be sent before entering the game. They are sent after the
        // player has chosen, so that they can depend on what is viewed.
        this.outgoingPackets.sendRegistries();
        this.outgoingPackets.sendTags();
        this.outgoingPackets.sendFinishConfiguration();
    }

    public @NotNull Player getPlayer() {
        if (this.player == null) {
            throw new IllegalStateException("Player has not been created yet. Currently in state: " + this.state);
        }
        return player;
    }
}
