package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.object.Reference20;
import ca.bkaw.mch.object.commit.Commit;
import ca.bkaw.mch.object.dimension.Dimension;
import ca.bkaw.mch.object.world.World;
import ca.bkaw.mch.repository.MchRepository;
import ca.bkaw.mch.repository.TrackedWorld;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * What a player is viewing: a dimension of a world, as it was in a commit.
 */
public record WorldView(
    MchRepository repository,
    TrackedWorld trackedWorld,
    String dimensionKey,
    Reference20<Commit> commitReference,
    Commit commit,
    Dimension dimension
) {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault());

    /**
     * Get the view of a commit, or null if the dimension does not exist in the commit. For
     * example if the world was added to the repository after the commit.
     */
    public static @Nullable WorldView of(MchRepository repository, TrackedWorld trackedWorld, String dimensionKey, Reference20<Commit> commitReference) throws IOException {
        Commit commit = commitReference.resolve(repository);
        Reference20<World> world = commit.getWorldContainer().resolve(repository).getWorld(trackedWorld.getId());
        Reference20<Dimension> dimension = world != null ? world.resolve(repository).getDimension(dimensionKey) : null;
        if (dimension == null) {
            return null;
        }
        return new WorldView(repository, trackedWorld, dimensionKey, commitReference, commit, dimension.resolve(repository));
    }

    /**
     * Get the same dimension in another commit, or null if it does not exist there.
     */
    public @Nullable WorldView atCommit(Reference20<Commit> commitReference) throws IOException {
        return of(this.repository, this.trackedWorld, this.dimensionKey, commitReference);
    }

    /**
     * Find the commit made after this one, or null if this is the latest commit.
     */
    public @Nullable Reference20<Commit> findNewerCommit() throws IOException {
        // Commits only know the previous commit, so search from the latest one.
        Reference20<Commit> newer = null;
        Reference20<Commit> current = this.repository.getHeadCommit();
        while (current != null) {
            if (current.getSha1().equals(this.commitReference.getSha1())) {
                return newer;
            }
            newer = current;
            current = current.resolve(this.repository).getPreviousCommit();
        }
        return null;
    }

    /**
     * Get a short text to show for a commit.
     */
    public static String describe(Commit commit) {
        String time = TIME_FORMAT.format(Instant.ofEpochMilli(commit.getTime()));
        if (!commit.getMessage().isEmpty()) {
            return time + " \"" + commit.getMessage().split("\n")[0] + "\"";
        }
        return time;
    }
}
