package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.viewer.standalone.Dialog;
import ca.bkaw.mch.viewer.standalone.Player;
import ca.bkaw.mch.viewer.standalone.Server;
import ca.bkaw.mch.viewer.standalone.WorldView;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.Socket;
import java.util.UUID;

public class PlayerConnection {
    private static final int KEEP_ALIVE_INTERVAL_MILLIS = 15_000;
    private static final int READ_TIMEOUT_MILLIS = 30_000;

    private final Server server;
    private final Socket socket;
    private final MinecraftData data;
    private final Thread thread;
    private final Thread keepAliveThread;
    private final PacketInputStream input;
    private final PacketOutputStream output;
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
        this.input = new PacketInputStream(socket.getInputStream(), data);
        this.output = new PacketOutputStream(socket.getOutputStream(), data);
        this.incomingPackets = new ServerboundPackets(this, this.input);
        this.outgoingPackets = new ClientboundPackets(this, this.output);
        socket.setSoTimeout(READ_TIMEOUT_MILLIS);
        String address = socket.getInetAddress() + ":" + socket.getPort();
        this.keepAliveThread = Thread.ofVirtual().name("keep-alive-" + address).unstarted(this::runKeepAlive);
        this.thread = Thread.ofVirtual().name("connection-" + address).unstarted(() -> {
            try {
                while (true) {
                    this.handleInput();
                }
            } catch (IOException e) {
                System.out.println("PlayerConnection closed: " + address + " (" + e + ")");
            } finally {
                this.keepAliveThread.interrupt();
                this.server.removePlayerConnection(this);
                if (this.player != null) {
                    this.player.close();
                }
                try {
                    socket.close();
                } catch (IOException e) {
                    e.printStackTrace();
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
        int packetLength = this.input.readVarInt();
        int packetId = this.input.readVarInt();
        String packetName = this.data.getServerboundPacketName(this.state, packetId);
        // System.out.println("Received packet " + packetName + " with ID: " + packetId + " and length: " + packetLength);
        int contentLength = packetLength - this.input.byteSizeOfVarInt(packetId);
        if (packetName == null || !this.incomingPackets.handlePacket(packetName, contentLength)) {
            System.out.println("Unhandled packet: " + packetName + " with ID: " + packetId);
            this.input.skipNBytes(contentLength);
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
        System.out.println("The connection is now in the " + protocolState + " state.");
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
