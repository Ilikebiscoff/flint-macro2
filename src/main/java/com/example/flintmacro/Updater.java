package com.example.flintmacro;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.SemanticVersion;
import net.fabricmc.loader.api.Version;
import net.fabricmc.loader.api.VersionParsingException;
import net.fabricmc.loader.api.metadata.ModOrigin;
import net.fabricmc.loader.api.metadata.version.VersionPredicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Checks GitHub releases in the background and installs a verified update after the game closes. */
public final class Updater {
    private static final Logger LOG = LoggerFactory.getLogger("flintmacro-updater");
    private static final String ID = "flintmacro";
    /** Used when the config leaves "repo" blank. */
    static final String DEFAULT_REPO = "Ilikebiscoff/flint-macro2";
    private static final int MAX_JAR = 20 * 1024 * 1024, MAX_JSON = 2 * 1024 * 1024;
    private static final Pattern REPO = Pattern.compile("[A-Za-z0-9][A-Za-z0-9-]{0,38}/(?!\\.{1,2}$)[A-Za-z0-9._-]{1,100}");
    private static final Pattern NOT_MOD_JAR = Pattern.compile("[-.](sources|dev|javadoc)\\b");
    private static final Pattern DIGEST = Pattern.compile("sha256:[0-9a-fA-F]{64}");

    record Asset(String name, String url, String sha256) {}

    /** The callback may run on a background thread. */
    public static void start(Consumer<String> notify) {
        try {
            Thread.ofPlatform().daemon().name("flintmacro-updater").start(() -> {
                try {
                    run(notify);
                } catch (Throwable t) {
                    LOG.warn("Update check failed", t);
                }
            });
        } catch (Throwable t) {
            LOG.warn("Could not start the updater", t);
        }
    }

    private static void run(Consumer<String> notify) throws Exception {
        FabricLoader loader = FabricLoader.getInstance();
        Path config = loader.getConfigDir(), dir = config.resolve("flintmacro_update").toAbsolutePath();
        ModContainer mod = loader.getModContainer(ID).orElseThrow();
        Path target = runningJar(mod);
        cleanUp(dir, target);

        String repo = readRepo(config.resolve("flintmacro_updater.json"));
        if (repo == null) return;
        if (target == null) {
            LOG.info("Not running from a single mod jar, skipping the update check");
            return;
        }

        Version installed = mod.getMetadata().getVersion();
        Version minecraft = loader.getModContainer("minecraft").orElseThrow().getMetadata().getVersion();
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        byte[] jar;
        try {
            byte[] json = get(http, "https://api.github.com/repos/" + repo + "/releases/latest",
                    "application/vnd.github+json", MAX_JSON, 30);
            Asset asset = selectUpdate(new String(json, StandardCharsets.UTF_8), installed);
            if (asset == null) {
                LOG.info("Flint Macro {} is up to date", installed);
                return;
            }
            LOG.info("Downloading {}", asset.name());
            jar = get(http, asset.url(), "application/octet-stream", MAX_JAR, 300);
            verifyDigest(jar, asset.sha256());
        } finally {
            http.shutdownNow();
        }

        Files.createDirectories(dir);
        Path staged = dir.resolve("staged.jar");
        String version;
        try {
            Files.write(staged, jar);
            version = validateJar(staged, installed, minecraft);
            Runtime.getRuntime().addShutdownHook(new Thread(() -> launchSwap(staged, target), "flintmacro-swap"));
        } catch (Throwable t) {
            Files.deleteIfExists(staged);
            throw t;
        }
        LOG.info("Version {} will replace {} when the game closes", version, target);
        notify.accept("Update " + version + " downloaded, installs when you close the game");
    }

    private static Path runningJar(ModContainer mod) {
        ModOrigin origin = mod.getOrigin();
        if (origin.getKind() != ModOrigin.Kind.PATH || origin.getPaths().size() != 1) return null;
        Path p = origin.getPaths().getFirst().toAbsolutePath();
        return Files.isRegularFile(p) && p.toString().toLowerCase(Locale.ROOT).endsWith(".jar") ? p : null;
    }

    private static void cleanUp(Path dir, Path target) {
        try {
            Files.deleteIfExists(dir.resolve("staged.jar"));
            if (target != null) {
                Path real = target.toRealPath();
                Files.deleteIfExists(UpdateSwap.sibling(real, UpdateSwap.TEMP));
                Files.deleteIfExists(UpdateSwap.sibling(real, UpdateSwap.BACKUP));
            }
        } catch (IOException e) {
            LOG.warn("Could not clean up old update files", e);
        }
    }

    /** Returns the configured repo, or null when there is nothing to do. */
    static String readRepo(Path file) throws IOException {
        if (Files.notExists(file)) {
            Files.createDirectories(file.getParent());
            Files.writeString(file, "{\n  \"enabled\": true,\n  \"repo\": \"\"\n}\n");
        }
        JsonObject o = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
        if (o.has("enabled") && !o.get("enabled").getAsBoolean()) {
            LOG.info("Updater is disabled");
            return null;
        }
        String repo = string(o, "repo").strip();
        if (repo.isEmpty()) return DEFAULT_REPO;
        if (!REPO.matcher(repo).matches()) {
            LOG.warn("Ignoring invalid update repo, expected \"owner/name\"");
            return null;
        }
        return repo;
    }

    private static byte[] get(HttpClient http, String url, String accept, int max, int seconds) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(30))
                .header("User-Agent", "flint-macro-updater").header("Accept", accept).build();
        HttpResponse<byte[]> r = http.sendAsync(request, BodyHandlers.limiting(BodyHandlers.ofByteArray(), max))
                .get(seconds, TimeUnit.SECONDS);
        if (r.statusCode() != 200) throw new IOException("HTTP " + r.statusCode() + " from " + request.uri().getHost());
        return r.body();
    }

    /** Returns the asset to install, or null when the release is not newer. */
    static Asset selectUpdate(String json, Version installed) throws IOException, VersionParsingException {
        JsonObject release = JsonParser.parseString(json).getAsJsonObject();
        if (!isNewer(string(release, "tag_name").replaceFirst("^[vV]", ""), installed)) return null;
        JsonArray assets = release.getAsJsonArray("assets");
        if (assets != null) for (JsonElement e : assets) {
            JsonObject a = e.getAsJsonObject();
            String name = string(a, "name"), lower = name.toLowerCase(Locale.ROOT);
            if (!lower.endsWith(".jar") || NOT_MOD_JAR.matcher(lower).find()) continue;
            String url = string(a, "browser_download_url"), digest = string(a, "digest");
            if (!url.startsWith("https://")) throw new IOException("Release download is not HTTPS");
            if (!DIGEST.matcher(digest).matches()) throw new IOException("Release asset has no sha256 digest");
            if (a.has("size") && a.get("size").getAsLong() > MAX_JAR) throw new IOException("Release asset is too large");
            return new Asset(name, url, digest.substring(7));
        }
        throw new IOException("Release has no mod jar");
    }

    static void verifyDigest(byte[] data, String sha256) throws Exception {
        byte[] actual = MessageDigest.getInstance("SHA-256").digest(data);
        if (!MessageDigest.isEqual(actual, HexFormat.of().parseHex(sha256))) throw new IOException("Digest mismatch");
    }

    /** Returns the version of the jar, or throws if it must not be installed. */
    static String validateJar(Path jar, Version installed, Version minecraft) throws IOException, VersionParsingException {
        JsonObject meta;
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry("fabric.mod.json");
            if (entry == null || zip.getEntry("com/example/flintmacro/UpdateSwap.class") == null)
                throw new IOException("Not a usable Flint Macro jar");
            try (var in = zip.getInputStream(entry)) {
                meta = JsonParser.parseString(new String(in.readNBytes(MAX_JSON), StandardCharsets.UTF_8)).getAsJsonObject();
            }
        }
        if (!string(meta, "id").equals(ID)) throw new IOException("Wrong mod id");
        String version = string(meta, "version");
        if (!isNewer(version, installed)) throw new IOException("Jar version " + version + " is not newer");
        JsonObject depends = meta.getAsJsonObject("depends");
        JsonElement mc = depends == null ? null : depends.get("minecraft");
        if (mc == null) throw new IOException("Jar does not declare a Minecraft version");
        List<String> ranges = new ArrayList<>();
        if (mc.isJsonArray()) mc.getAsJsonArray().forEach(e -> ranges.add(e.getAsString()));
        else ranges.add(mc.getAsString());
        for (String range : ranges) if (VersionPredicate.parse(range).test(minecraft)) return version;
        throw new IOException("Update " + version + " does not support Minecraft " + minecraft);
    }

    private static boolean isNewer(String version, Version installed) throws VersionParsingException {
        return SemanticVersion.parse(version).compareTo(installed) > 0;
    }

    private static String string(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private static void launchSwap(Path staged, Path target) {
        try {
            Path bin = Path.of(System.getProperty("java.home"), "bin"), java = bin.resolve("javaw.exe");
            if (Files.notExists(java)) java = bin.resolve("java");
            String exe = Files.exists(java) ? java.toString() : ProcessHandle.current().info().command().orElseThrow();
            ProcessBuilder pb = new ProcessBuilder(exe, "-cp", staged.toString(), "com.example.flintmacro.UpdateSwap",
                    Long.toString(ProcessHandle.current().pid()), staged.toString(), target.toString());
            // Inherited agents or debug ports would clash with the game's own.
            pb.environment().keySet().removeAll(List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS"));
            pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start().getOutputStream().close();
        } catch (Throwable t) {
            LOG.warn("Could not start the update helper", t);
        }
    }
}
