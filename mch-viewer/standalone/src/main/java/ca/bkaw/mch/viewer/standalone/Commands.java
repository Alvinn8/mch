package ca.bkaw.mch.viewer.standalone;

import ca.bkaw.mch.object.Reference20;
import ca.bkaw.mch.object.commit.Commit;
import ca.bkaw.mch.viewer.standalone.protocol.ClientboundPackets;
import ca.bkaw.mch.viewer.standalone.protocol.PlayerConnection;

import java.io.IOException;

/**
 * Handles commands sent by players. The commands are declared to the client in
 * {@link ClientboundPackets#sendCommands()}.
 */
public final class Commands {
    private static final String TP_USAGE = "Usage: /tp <x> <y> <z>";
    private static final String GAMEMODE_USAGE = "Usage: /gamemode <survival|creative|adventure|spectator>";
    private static final String COMMIT_USAGE = "Usage: /commit [older|newer]";
    // The same limits as vanilla.
    private static final double MAX_HORIZONTAL = 30_000_000;
    private static final double MAX_VERTICAL = 20_000_000;

    private Commands() {}

    /**
     * Run a command.
     *
     * @param player The player that sent the command.
     * @param command The command, without the leading slash.
     */
    public static void handle(Player player, String command) throws IOException {
        String[] parts = command.trim().split("\\s+");
        switch (parts[0]) {
            case "tp" -> teleport(player, parts);
            case "gamemode" -> changeGameMode(player, parts);
            case "commit" -> changeCommit(player, parts);
            default -> player.sendMessage("Unknown command: /" + parts[0]);
        }
    }

    private static void changeCommit(Player player, String[] parts) throws IOException {
        WorldView view = player.getView();
        if (parts.length == 1) {
            new CommitMenu(view.repository(), view.trackedWorld()).open(player.getConnection());
            return;
        }
        Reference20<Commit> commit;
        switch (parts.length == 2 ? parts[1] : "") {
            case "older" -> commit = view.commit().getPreviousCommit();
            case "newer" -> commit = view.findNewerCommit();
            default -> {
                player.sendMessage(COMMIT_USAGE);
                return;
            }
        }
        if (commit == null) {
            player.sendMessage("There is no " + parts[1] + " commit");
            return;
        }
        WorldView newView = view.atCommit(commit);
        if (newView == null) {
            player.sendMessage("The " + parts[1] + " commit does not have this world");
            return;
        }
        player.changeView(newView);
    }

    private static void changeGameMode(Player player, String[] parts) throws IOException {
        int gameModeId = switch (parts.length == 2 ? parts[1] : "") {
            case "0", "survival" -> 0;
            case "1", "creative" -> 1;
            case "2", "adventure" -> 2;
            case "3", "spectator" -> 3;
            default -> -1;
        };
        if (gameModeId == -1) {
            player.sendMessage(GAMEMODE_USAGE);
            return;
        }
        PlayerConnection connection = player.getConnection();
        connection.getOutgoingPackets().sendGameMode(connection.getUuid(), gameModeId);
        player.sendMessage("Game mode set to " + parts[1]);
    }

    private static void teleport(Player player, String[] parts) throws IOException {
        if (parts.length != 4) {
            player.sendMessage(TP_USAGE);
            return;
        }
        double x, y, z;
        try {
            x = parseCoordinate(parts[1], player.getX(), true);
            y = parseCoordinate(parts[2], player.getY(), false);
            z = parseCoordinate(parts[3], player.getZ(), true);
        } catch (NumberFormatException e) {
            player.sendMessage(TP_USAGE);
            return;
        }
        // NaN is rejected too.
        if (!(Math.abs(x) < MAX_HORIZONTAL && Math.abs(y) < MAX_VERTICAL && Math.abs(z) < MAX_HORIZONTAL)) {
            player.sendMessage("That position is outside of the world");
            return;
        }
        player.teleport(x, y, z);
        player.sendMessage("Teleported to " + x + ", " + y + ", " + z);
    }

    private static double parseCoordinate(String value, double current, boolean center) {
        if (value.startsWith("~")) {
            return value.length() == 1 ? current : current + Double.parseDouble(value.substring(1));
        }
        double coordinate = Double.parseDouble(value);
        return center && !value.contains(".") ? coordinate + 0.5 : coordinate;
    }
}
