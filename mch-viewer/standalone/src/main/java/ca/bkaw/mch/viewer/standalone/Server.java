package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

public class Server {
    private static final Logger LOGGER = LoggerFactory.getLogger(Server.class);

    private final ServerSocket serverSocket;
    private final MinecraftData data;
    private final ViewerMenu menu;
    private final List<PlayerConnection> connections = new ArrayList<>();

    public Server(int port, MinecraftData data, ViewerMenu menu) throws IOException {
        this.data = data;
        this.menu = menu;
        this.serverSocket = new ServerSocket(port);
    }

    public void start() {
        LOGGER.info("Server started on port " + this.serverSocket.getLocalPort());
        while (true) {
            try {
                PlayerConnection connection = new PlayerConnection(this, serverSocket.accept(), this.data);
                this.connections.add(connection);
            } catch (IOException e) {
                LOGGER.error("Failed to accept a connection", e);
            }
        }
    }

    public MinecraftData getData() {
        return this.data;
    }

    public ViewerMenu getMenu() {
        return this.menu;
    }

    public void removePlayerConnection(PlayerConnection connection) {
        this.connections.remove(connection);
    }
}
