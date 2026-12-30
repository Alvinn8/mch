package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.repository.MchRepository;
import ca.bkaw.mch.repository.TrackedWorld;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;

import java.io.IOException;
import java.nio.file.Path;

public class MchViewerStandalone {
    public static final String DEFAULT_MINECRAFT_VERSION = "26.3";
    public static final int DEFAULT_PORT = 25565;

    /**
     * Start a server for viewing the commits of a repository. Does not return while the
     * server is running.
     *
     * @param repository The repository, with its configuration read.
     * @param worldName The name of the tracked world, or null to use the first one.
     * @param port The port to listen on.
     * @param minecraftVersion The Minecraft version that clients connect with.
     * @param minecraftDataPath The directory to store generated Minecraft data in.
     * @throws IOException If there is nothing to view or the server fails to start.
     */
    public static void start(MchRepository repository, String worldName, int port, String minecraftVersion, Path minecraftDataPath) throws IOException {
        TrackedWorld trackedWorld = worldName != null
            ? repository.getConfiguration().getTrackedWorld(worldName)
            : repository.getConfiguration().getTrackedWorlds().stream().findFirst().orElse(null);
        if (trackedWorld == null) {
            throw new IOException(worldName != null
                ? "The world " + worldName + " is not tracked in " + repository.getProjectDirectory()
                : "No worlds are tracked in " + repository.getProjectDirectory());
        }
        if (repository.getHeadCommit() == null) {
            throw new IOException("There are no commits in " + repository.getProjectDirectory());
        }
        MinecraftData data = MinecraftData.load(minecraftVersion, minecraftDataPath);
        new Server(port, data, new CommitMenu(repository, trackedWorld)).start();
    }
}
