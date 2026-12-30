package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;

import java.io.IOException;

/**
 * Lets the player choose what to view, before entering the game or while in it.
 */
@FunctionalInterface
public interface ViewerMenu {
    /**
     * Should show dialogs until the player has made a choice, and then call
     * {@link PlayerConnection#view(WorldView)}.
     */
    void open(PlayerConnection connection) throws IOException;
}
