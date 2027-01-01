package ca.bkaw.mch.viewer.standalone.data;

import org.json.JSONObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Downloads the Minecraft server and runs its data generator to produce the files
 * that {@link MinecraftData} reads.
 */
final class MinecraftDataGenerator {
    private static final URI VERSION_MANIFEST = URI.create("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json");
    private static final Logger LOGGER = LoggerFactory.getLogger(MinecraftDataGenerator.class);

    static final String SERVER_JAR = "server.jar";
    static final String REPORTS = "reports";
    static final String SYNCHRONIZED_REGISTRIES = "synchronized-registries.json";

    private MinecraftDataGenerator() {}

    /**
     * Generate data for a Minecraft version.
     *
     * @param version The Minecraft version id.
     * @param directory The directory to create. Only exists if generation succeeds.
     * @throws IOException If an I/O error occurs or if generation fails.
     */
    static void generate(String version, Path directory) throws IOException {
        // Use a separate directory while working, so that an interrupted generation is
        // never mistaken for a complete one. It is left behind on failure for debugging.
        Path work = directory.resolveSibling(directory.getFileName() + ".tmp").toAbsolutePath();
        deleteRecursively(work);
        Files.createDirectories(work);
        Path output = Files.createDirectory(work.resolve("output"));

        try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()) {
            downloadServer(client, version, work.resolve("bundler.jar"));

            LOGGER.info("Running the Minecraft data generator...");
            runJava(work, "data-generator.log", List.of(
                "-DbundlerMainClass=net.minecraft.data.Main",
                "-jar", "bundler.jar",
                "--reports",
                "--output", work.resolve("generated").toString()
            ));

            // Running the bundler also extracted the actual server and its libraries.
            Path serverJar = getOnlyJar(work.resolve("versions"));
            List<Path> classpath = new ArrayList<>();
            classpath.add(serverJar);
            classpath.addAll(findJars(work.resolve("libraries")));
            classpath.add(copyClass(SynchronizedRegistriesExtractor.class, work.resolve("extractor")));
            runJava(work, "registries-extractor.log", List.of(
                "-cp", classpath.stream().map(Path::toString).collect(Collectors.joining(File.pathSeparator)),
                SynchronizedRegistriesExtractor.class.getName(),
                output.resolve(SYNCHRONIZED_REGISTRIES).toString()
            ));

            Files.move(work.resolve("generated").resolve("reports"), output.resolve(REPORTS));
            Files.move(serverJar, output.resolve(SERVER_JAR));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while generating Minecraft data", e);
        }

        Files.move(output, directory, StandardCopyOption.ATOMIC_MOVE);
        deleteRecursively(work);
    }

    private static void downloadServer(HttpClient client, String version, Path path) throws IOException, InterruptedException {
        JSONObject versionEntry = null;
        for (Object entry : getJson(client, VERSION_MANIFEST).getJSONArray("versions")) {
            if (entry instanceof JSONObject json && json.getString("id").equals(version)) {
                versionEntry = json;
                break;
            }
        }
        if (versionEntry == null) {
            throw new IOException("Unknown Minecraft version: " + version);
        }

        JSONObject versionInfo = getJson(client, URI.create(versionEntry.getString("url")));
        int requiredJava = versionInfo.getJSONObject("javaVersion").getInt("majorVersion");
        if (Runtime.version().feature() < requiredJava) {
            throw new IOException("Minecraft " + version + " requires Java " + requiredJava
                + " but the current version is Java " + Runtime.version().feature());
        }

        JSONObject download = versionInfo.getJSONObject("downloads").getJSONObject("server");
        LOGGER.info("Downloading the Minecraft " + version + " server...");
        HttpResponse<Path> response = client.send(
            HttpRequest.newBuilder(URI.create(download.getString("url"))).build(),
            HttpResponse.BodyHandlers.ofFile(path)
        );
        checkStatus(response);
        String sha1 = sha1(path);
        if (!sha1.equals(download.getString("sha1"))) {
            throw new IOException("Downloaded Minecraft server has the wrong hash: " + sha1);
        }
    }

    private static JSONObject getJson(HttpClient client, URI uri) throws IOException, InterruptedException {
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(uri).build(),
            HttpResponse.BodyHandlers.ofString()
        );
        checkStatus(response);
        return new JSONObject(response.body());
    }

    private static void checkStatus(HttpResponse<?> response) throws IOException {
        if (response.statusCode() != 200) {
            throw new IOException("Got status " + response.statusCode() + " from " + response.uri());
        }
    }

    private static String sha1(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            try (DigestInputStream stream = new DigestInputStream(Files.newInputStream(path), digest)) {
                stream.transferTo(OutputStream.nullOutputStream());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void runJava(Path directory, String logName, List<String> arguments) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(arguments);
        Path log = directory.resolve(logName);
        Process process = new ProcessBuilder(command)
            .directory(directory.toFile())
            .redirectErrorStream(true)
            .redirectOutput(log.toFile())
            .start();
        int exitCode;
        try {
            exitCode = process.waitFor();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            throw e;
        }
        if (exitCode != 0) {
            throw new IOException("Process failed with exit code " + exitCode + ", see " + log);
        }
    }

    private static List<Path> findJars(Path directory) throws IOException {
        try (Stream<Path> stream = Files.walk(directory)) {
            return stream.filter(path -> path.toString().endsWith(".jar")).sorted().toList();
        }
    }

    private static Path getOnlyJar(Path directory) throws IOException {
        List<Path> jars = findJars(directory);
        if (jars.size() != 1) {
            throw new IOException("Expected one jar in " + directory + " but found " + jars);
        }
        return jars.getFirst();
    }

    /**
     * Copy a single class to a directory that can be used as a classpath. The jar with the
     * class can not be used directly, since it may be nested inside another jar.
     *
     * @return The directory.
     */
    private static Path copyClass(Class<?> clazz, Path directory) throws IOException {
        String name = clazz.getName().replace('.', '/') + ".class";
        Path path = directory.resolve(name);
        Files.createDirectories(path.getParent());
        try (InputStream stream = clazz.getResourceAsStream("/" + name)) {
            if (stream == null) {
                throw new IOException("Could not find the class file of " + clazz.getName());
            }
            Files.copy(stream, path);
        }
        return directory;
    }

    private static void deleteRecursively(Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return;
        }
        List<Path> paths;
        try (Stream<Path> stream = Files.walk(directory)) {
            paths = stream.sorted(Comparator.reverseOrder()).toList();
        }
        for (Path path : paths) {
            Files.delete(path);
        }
    }
}
