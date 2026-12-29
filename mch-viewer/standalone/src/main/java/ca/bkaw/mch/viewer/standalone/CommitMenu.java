package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.object.Reference20;
import ca.bkaw.mch.object.commit.Commit;
import ca.bkaw.mch.object.dimension.Dimension;
import ca.bkaw.mch.repository.MchRepository;
import ca.bkaw.mch.repository.TrackedWorld;
import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Lets the player choose which commit of a world to view.
 */
public class CommitMenu implements ViewerMenu {
    private static final String TITLE = "mch viewer";
    private static final int COMMITS_PER_PAGE = 50;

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
            Reference20<Commit> reference = next;
            Commit commit = reference.resolve(this.repository);
            buttons.add(new Dialog.Button(
                WorldView.describe(commit),
                reference.getSha1().asHex(),
                () -> this.viewCommit(connection, reference, page)
            ));
            next = commit.getPreviousCommit();
        }
        if (next != null) {
            Reference20<Commit> older = next;
            buttons.add(new Dialog.Button("Older commits", null, () -> this.showCommits(connection, older, page)));
        }
        connection.showDialog(page);
    }

    private void viewCommit(PlayerConnection connection, Reference20<Commit> commit, Dialog page) throws IOException {
        WorldView view = WorldView.of(this.repository, this.trackedWorld, Dimension.OVERWORLD, commit);
        if (view == null) {
            connection.showDialog(new Dialog(
                TITLE,
                "This commit does not have the overworld of " + this.trackedWorld.getName(),
                List.of(new Dialog.Button("Back", null, () -> connection.showDialog(page)))
            ));
            return;
        }
        connection.view(view);
    }
}
