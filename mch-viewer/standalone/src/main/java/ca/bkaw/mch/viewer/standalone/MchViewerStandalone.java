package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.data.MinecraftData;

import java.io.IOException;
import java.nio.file.Path;

public class MchViewerStandalone {
    private static final String DEFAULT_MINECRAFT_VERSION = "26.3";
    private static final Path MINECRAFT_DATA_PATH = Path.of("minecraft-data");

    public static void main(String[] args) {
        try {
            String version = args.length > 0 ? args[0] : DEFAULT_MINECRAFT_VERSION;
            MinecraftData data = MinecraftData.load(version, MINECRAFT_DATA_PATH);
            new Server(25565, data).start();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
