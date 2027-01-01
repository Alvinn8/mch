package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class Server implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger(Server.class);

    private final ServerSocket serverSocket;
    private final MinecraftData data;
    private final ViewerMenu menu;
    private final Set<PlayerConnection> connections = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    public Server(int port, MinecraftData data, ViewerMenu menu) throws IOException {
        this.data = data;
        this.menu = menu;
        this.serverSocket = new ServerSocket(port);
    }

    /**
     * Accept connections. Does not return until the server is closed.
     */
    public void start() {
        LOGGER.info("Server started on port {}", this.serverSocket.getLocalPort());
        while (!this.closed) {
            try {
                PlayerConnection connection = new PlayerConnection(this, serverSocket.accept(), this.data);
                this.connections.add(connection);
                if (this.closed) {
                    // Closed while accepting, so close() may have missed this connection.
                    connection.close();
                }
            } catch (IOException e) {
                if (!this.closed) {
                    LOGGER.error("Failed to accept a connection", e);
                }
            }
        }
    }

    /**
     * Stop accepting connections and disconnect all players.
     */
    @Override
    public void close() throws IOException {
        this.closed = true;
        this.serverSocket.close();
        for (PlayerConnection connection : this.connections) {
            connection.close();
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
