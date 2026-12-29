package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.object.Reference20;
import ca.bkaw.mch.object.commit.Commit;
import ca.bkaw.mch.object.dimension.Dimension;
import ca.bkaw.mch.object.world.World;
import ca.bkaw.mch.repository.MchRepository;
import ca.bkaw.mch.repository.TrackedWorld;
import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * Lets the player choose which commit of a world to view.
 */
public class CommitMenu implements ViewerMenu {
    private static final String TITLE = "mch viewer";
    private static final int COMMITS_PER_PAGE = 50;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        .withZone(ZoneId.systemDefault());

    private final MchRepository repository;
    private final TrackedWorld trackedWorld;

    public CommitMenu(MchRepository repository, TrackedWorld trackedWorld) {
        this.repository = repository;
        this.trackedWorld = trackedWorld;
    }

    @Override
    public void open(PlayerConnection connection) throws IOException {
        this.showCommits(connection, this.repository.getHeadCommit(), null);
    }

    /**
     * Show a page of commits.
     *
     * @param first The newest commit on the page.
     * @param newerPage The page with newer commits, or null if this is the first page.
     */
    private void showCommits(PlayerConnection connection, Reference20<Commit> first, @Nullable Dialog newerPage) throws IOException {
        List<Dialog.Button> buttons = new ArrayList<>();
        Dialog page = new Dialog(TITLE, "Choose a commit of " + this.trackedWorld.getName(), buttons);
        if (newerPage != null) {
            buttons.add(new Dialog.Button("Newer commits", null, () -> connection.showDialog(newerPage)));
        }
        Reference20<Commit> next = first;
        for (int i = 0; i < COMMITS_PER_PAGE && next != null; i++) {
            Commit commit = next.resolve(this.repository);
            buttons.add(new Dialog.Button(
                TIME_FORMAT.format(Instant.ofEpochMilli(commit.getTime())) + " " + commit.getMessage(),
                next.getSha1().asHex(),
                () -> this.viewCommit(connection, commit, page)
            ));
            next = commit.getPreviousCommit();
        }
        if (next != null) {
            Reference20<Commit> older = next;
            buttons.add(new Dialog.Button("Older commits", null, () -> this.showCommits(connection, older, page)));
        }
        connection.showDialog(page);
    }

    private void viewCommit(PlayerConnection connection, Commit commit, Dialog page) throws IOException {
        Reference20<World> world = commit.getWorldContainer().resolve(this.repository).getWorld(this.trackedWorld.getId());
        Reference20<Dimension> dimension = world != null
            ? world.resolve(this.repository).getDimension(Dimension.OVERWORLD)
            : null;
        if (dimension == null) {
            // For example if the world was added to the repository after this commit.
            connection.showDialog(new Dialog(
                TITLE,
                "This commit does not have the overworld of " + this.trackedWorld.getName(),
                List.of(new Dialog.Button("Back", null, () -> connection.showDialog(page)))
            ));
            return;
        }
        connection.enterGame(new ChunkCache(
            this.repository, this.trackedWorld, Dimension.OVERWORLD, dimension.resolve(this.repository), connection.getData()
        ));
    }
}
