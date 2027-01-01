package ca.bkaw.mch.viewer.standalone.data;

import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Extracts which registries the server must send to the client, since the vanilla
 * data generator does not report this.
 * <p>
 * This is run in a separate JVM with the Minecraft server on the classpath, see
 * {@link MinecraftDataGenerator}. Minecraft is accessed using reflection, which
 * requires an unobfuscated version (26.1 or later). Only this class and Minecraft are
 * available there, so no other classes or libraries can be used.
 */
public final class SynchronizedRegistriesExtractor {
    private SynchronizedRegistriesExtractor() {}

    public static void main(String[] args) throws Exception {
        Path outputPath = Path.of(args[0]);

        // Minecraft must be bootstrapped before registry classes can be loaded.
        Class.forName("net.minecraft.SharedConstants").getMethod("tryDetectVersion").invoke(null);
        Class.forName("net.minecraft.server.Bootstrap").getMethod("bootStrap").invoke(null);

        List<?> registries = (List<?>) Class.forName("net.minecraft.resources.RegistryDataLoader")
            .getField("SYNCHRONIZED_REGISTRIES")
            .get(null);

        List<String> names = new ArrayList<>();
        for (Object registryData : registries) {
            Object resourceKey = invoke(registryData, "key");
            // Identifiers have no characters that must be escaped in json.
            names.add("\"" + invoke(resourceKey, "identifier") + "\"");
        }
        Files.writeString(outputPath, "[" + String.join(", ", names) + "]");
    }

    private static Object invoke(Object object, String methodName) throws ReflectiveOperationException {
        Method method = object.getClass().getMethod(methodName);
        return method.invoke(object);
    }
}
