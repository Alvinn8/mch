package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;

import java.io.IOException;

public class Player {
    private final PlayerConnection connection;
    private double x, y, z;
    private int chunkX, chunkZ;
    private float yaw, pitch;

    public Player(PlayerConnection connection) {
        this.connection = connection;
    }

    public void updatePosition(double x, double y, double z) throws IOException {
        this.x = x;
        this.y = y;
        this.z = z;
        int newChunkX = (int) Math.floor(x / 16);
        int newChunkZ = (int) Math.floor(z / 16);
        if (newChunkX != this.chunkX || newChunkZ != this.chunkZ) {
            this.chunkX = newChunkX;
            this.chunkZ = newChunkZ;
            this.connection.getOutgoingPackets().sendSetCenterChunk(this.chunkX, this.chunkZ);
            System.out.println("Player moved to chunk: " + this.chunkX + ", " + this.chunkZ);
        }
    }

    public void updateRotation(float yaw, float pitch) {
        this.yaw = yaw;
        this.pitch = pitch;
    }
}
