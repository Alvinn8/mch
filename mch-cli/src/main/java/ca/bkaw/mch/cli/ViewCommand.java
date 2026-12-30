package ca.bkaw.mch.cli;

import ca.bkaw.mch.repository.MchRepository;
import ca.bkaw.mch.viewer.standalone.MchViewerStandalone;
import com.google.inject.Inject;
import picocli.CommandLine.Command;
import picocli.CommandLine.ExitCode;
import picocli.CommandLine.Option;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Callable;

@Command(name = "view", description = "Start a Minecraft server for viewing world of the repository.")
public class ViewCommand implements Callable<Integer> {
    /**
     * Shared between repositories, since the data only depends on the Minecraft version.
     */
    private static final Path MINECRAFT_DATA_PATH = Path.of(
        System.getProperty("user.home"), ".local", "share", "mch", "minecraft-data"
    );

    @Inject
    MchRepository repository;

    @Option(
        names = { "--port", "-p" },
        defaultValue = "" + MchViewerStandalone.DEFAULT_PORT,
        description = "The port to listen on. Default: ${DEFAULT-VALUE}"
    )
    int port;

    @Option(
        names = "--minecraft-version",
        defaultValue = MchViewerStandalone.DEFAULT_MINECRAFT_VERSION,
        description = "The Minecraft version to join with. Default: ${DEFAULT-VALUE}"
    )
    String minecraftVersion;

    @Override
    public Integer call() {
        if (this.port < 0 || this.port > 65535) {
            System.err.println("The port must be between 0 and 65535.");
            return ExitCode.USAGE;
        }
        try {
            MchViewerStandalone.start(this.repository, null, this.port, this.minecraftVersion, MINECRAFT_DATA_PATH);
            return ExitCode.OK;
        } catch (IOException e) {
            System.err.println("Failed to start mch-viewer: " + e.getMessage());
            return ExitCode.SOFTWARE;
        }
    }
}
