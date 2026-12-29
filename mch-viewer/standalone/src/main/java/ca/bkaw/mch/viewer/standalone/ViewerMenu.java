package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;

import java.io.IOException;

/**
 * Lets the player choose what to view before entering the game.
 */
@FunctionalInterface
public interface ViewerMenu {
    /**
     * Called during the configuration phase. Should show dialogs until the player has made
     * a choice, and then call {@link PlayerConnection#enterGame(ChunkCache)}.
     */
    void open(PlayerConnection connection) throws IOException;
}
