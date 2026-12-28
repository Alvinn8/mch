package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.object.Reference20;
import ca.bkaw.mch.object.commit.Commit;
import ca.bkaw.mch.object.dimension.Dimension;
import ca.bkaw.mch.object.world.World;
import ca.bkaw.mch.repository.MchRepository;
import ca.bkaw.mch.repository.TrackedWorld;
import ca.bkaw.mch.viewer.standalone.data.MinecraftData;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.Supplier;

public class MchViewerStandalone {
    private static final String DEFAULT_MINECRAFT_VERSION = "26.3";
    private static final Path MINECRAFT_DATA_PATH = Path.of("minecraft-data");

    /**
     * Arguments: {@code [minecraft version] [repository path] [world name]}
     */
    public static void main(String[] args) {
        try {
            String version = args.length > 0 ? args[0] : DEFAULT_MINECRAFT_VERSION;
            Path repositoryPath = Path.of(args.length > 1 ? args[1] : ".").toAbsolutePath().normalize();
            String worldName = args.length > 2 ? args[2] : null;
            Supplier<ChunkCache> chunkCacheFactory = openWorld(repositoryPath, worldName);
            MinecraftData data = MinecraftData.load(version, MINECRAFT_DATA_PATH);
            new Server(25565, data, chunkCacheFactory).start();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Open the overworld in the latest commit of a repository.
     *
     * @param repositoryPath The path to the repository.
     * @param worldName The name of the tracked world, or null to use the first one.
     * @return A supplier of new chunk caches for the overworld.
     */
    private static Supplier<ChunkCache> openWorld(Path repositoryPath, String worldName) throws IOException {
        MchRepository repository = MchRepository.of(repositoryPath);
        if (!repository.exists()) {
            throw new IOException("There is no mch repository in " + repositoryPath);
        }
        repository.readConfiguration();
        TrackedWorld trackedWorld = worldName != null
            ? repository.getConfiguration().getTrackedWorld(worldName)
            : repository.getConfiguration().getTrackedWorlds().stream().findFirst().orElse(null);
        if (trackedWorld == null) {
            throw new IOException(worldName != null
                ? "The world " + worldName + " is not tracked in " + repositoryPath
                : "No worlds are tracked in " + repositoryPath);
        }
        Reference20<Commit> commit = repository.getHeadCommit();
        if (commit == null) {
            throw new IOException("There are no commits in " + repositoryPath);
        }
        Reference20<World> world = commit.resolve(repository).getWorldContainer().resolve(repository).getWorld(trackedWorld.getId());
        Reference20<Dimension> dimensionReference = world != null ? world.resolve(repository).getDimension(Dimension.OVERWORLD) : null;
        if (dimensionReference == null) {
            throw new IOException("The latest commit does not have the overworld of " + trackedWorld.getName());
        }
        Dimension dimension = dimensionReference.resolve(repository);
        return () -> new ChunkCache(repository, trackedWorld, Dimension.OVERWORLD, dimension);
    }
}
