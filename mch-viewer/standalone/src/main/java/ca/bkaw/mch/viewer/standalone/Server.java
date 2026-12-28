package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.data.MinecraftData;
import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class Server {
    private final ServerSocket serverSocket;
    private final MinecraftData data;
    private final Function<MinecraftData, ChunkCache> chunkCacheFactory;
    private final List<PlayerConnection> connections = new ArrayList<>();

    public Server(int port, MinecraftData data, Function<MinecraftData, ChunkCache> chunkCacheFactory) throws IOException {
        this.data = data;
        this.chunkCacheFactory = chunkCacheFactory;
        this.serverSocket = new ServerSocket(port);
    }

    public void start() {
        System.out.println("Server started on port " + this.serverSocket.getLocalPort());
        while (true) {
            try {
                PlayerConnection connection = new PlayerConnection(this, serverSocket.accept(), this.data);
                this.connections.add(connection);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    public MinecraftData getData() {
        return this.data;
    }

    public void removePlayerConnection(PlayerConnection connection) {
        this.connections.remove(connection);
    }

    public Player createPlayer(PlayerConnection connection) {
        return new Player(connection, this.chunkCacheFactory.apply(this.data));
    }
}
