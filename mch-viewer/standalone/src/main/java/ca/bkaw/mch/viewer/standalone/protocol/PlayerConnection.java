package ca.bkaw.mch.viewer.standalone.protocol;

import ca.bkaw.mch.viewer.standalone.data.MinecraftData;

import java.io.IOException;
import java.net.Socket;

public class PlayerConnection {
    private final Socket socket;
    private final MinecraftData data;
    private final Thread thread;
    private final PacketInputStream input;
    private final PacketOutputStream output;
    private final ServerboundPackets incomingPackets;
    private final ClientboundPackets outgoingPackets;
    private ProtocolState state = ProtocolState.HANDSHAKE;

    public PlayerConnection(Socket socket, MinecraftData data) throws IOException {
        this.socket = socket;
        this.data = data;
        this.input = new PacketInputStream(socket.getInputStream(), data);
        this.output = new PacketOutputStream(socket.getOutputStream(), data);
        this.incomingPackets = new ServerboundPackets(this, this.input);
        this.outgoingPackets = new ClientboundPackets(this, this.output);
        this.thread = new Thread(() -> {
            try {
                while (true) {
                    this.handleInput();
                }
            } catch (IOException e) {
                System.out.println("PlayerConnection closed: " + socket.getInetAddress() + ":" + socket.getPort());
            } finally {
                try {
                    socket.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        });
        this.thread.start();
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
}
