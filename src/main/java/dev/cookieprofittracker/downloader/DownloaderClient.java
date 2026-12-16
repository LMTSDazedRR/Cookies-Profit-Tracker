package dev.cookieprofittracker.downloader;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.metadata.ModMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipFile;

public final class DownloaderClient implements ClientModInitializer {
    private static final Logger LOGGER = LoggerFactory.getLogger("Cookie's Profit Tracker Downloader");
    private static final String MANIFEST_URL = "https://raw.githubusercontent.com/LMTSDazedRR/Cookies-Profit-Tracker/main/versions.json";
    private static final String RAW_BASE = "https://raw.githubusercontent.com/LMTSDazedRR/Cookies-Profit-Tracker/main/";
    private static final String TARGET_FILE = "cookies-profit-tracker-managed.jar";
    private static final String TARGET_MOD_ID = "cookiesprofittracker";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    @Override
    public void onInitializeClient() {
        CompletableFuture.runAsync(this::checkAndDownload)
                .exceptionally(error -> {
                    LOGGER.error("Downloader failed. Your existing mods were not intentionally changed.", error);
                    return null;
                });
    }

    private void checkAndDownload() {
        try {
            String gameVersion = getMinecraftVersion();
            LOGGER.info("Checking GitHub for Cookie's Profit Tracker for Minecraft {}...", gameVersion);

            HttpRequest manifestRequest = HttpRequest.newBuilder(URI.create(MANIFEST_URL))
                    .timeout(Duration.ofSeconds(20))
                    .header("User-Agent", "Cookies-Profit-Tracker-Downloader/1.0")
                    .GET().build();
            HttpResponse<String> manifestResponse = HTTP.send(manifestRequest, HttpResponse.BodyHandlers.ofString());
            if (manifestResponse.statusCode() != 200) {
                throw new IllegalStateException("GitHub manifest returned HTTP " + manifestResponse.statusCode());
            }

            JsonObject root = JsonParser.parseString(manifestResponse.body()).getAsJsonObject();
            if (root.get("schemaVersion").getAsInt() != 1 || !TARGET_MOD_ID.equals(root.get("modId").getAsString())) {
                throw new IllegalStateException("The GitHub manifest has an unsupported schema or mod ID.");
            }
            JsonObject versions = root.getAsJsonObject("versions");
            if (versions == null || !versions.has(gameVersion) || !versions.get(gameVersion).isJsonObject()) {
                LOGGER.warn("No Cookie's Profit Tracker build is published for Minecraft {}. Nothing was changed.", gameVersion);
                return;
            }
            JsonObject versionEntry = versions.getAsJsonObject(gameVersion);

            String relativeFile = versionEntry.get("file").getAsString();
            String expectedSha256 = versionEntry.get("sha256").getAsString().toLowerCase();
            if (!relativeFile.startsWith("mods/") || relativeFile.contains("..") || !expectedSha256.matches("[0-9a-f]{64}")) {
                throw new IllegalStateException("The GitHub manifest contains an invalid download entry.");
            }

            Path gameDir = FabricLoader.getInstance().getGameDir();
            Path modsDir = gameDir.resolve("mods");
            Files.createDirectories(modsDir);
            Path target = modsDir.resolve(TARGET_FILE);

            if (Files.isRegularFile(target) && expectedSha256.equals(sha256(target))) {
                LOGGER.info("Cookie's Profit Tracker is already up to date for Minecraft {}.", gameVersion);
                return;
            }

            URI downloadUri = URI.create(RAW_BASE + relativeFile);
            HttpRequest downloadRequest = HttpRequest.newBuilder(downloadUri)
                    .timeout(Duration.ofMinutes(2))
                    .header("User-Agent", "Cookies-Profit-Tracker-Downloader/1.0")
                    .GET().build();
            HttpResponse<InputStream> downloadResponse = HTTP.send(downloadRequest, HttpResponse.BodyHandlers.ofInputStream());
            if (downloadResponse.statusCode() != 200) {
                downloadResponse.body().close();
                throw new IllegalStateException("GitHub mod download returned HTTP " + downloadResponse.statusCode());
            }

            Path temp = modsDir.resolve(TARGET_FILE + ".download");
            try (InputStream body = downloadResponse.body()) {
                Files.copy(body, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!expectedSha256.equals(sha256(temp))) {
                Files.deleteIfExists(temp);
                throw new IllegalStateException("SHA-256 verification failed. The downloaded file was discarded.");
            }
            if (!containsExpectedModId(temp)) {
                Files.deleteIfExists(temp);
                throw new IllegalStateException("The downloaded JAR does not contain the expected Fabric mod ID.");
            }

            backupExistingTrackerJars(modsDir, temp);
            moveReplace(temp, target);
            LOGGER.info("Downloaded Cookie's Profit Tracker for Minecraft {}. Restart Minecraft to load it.", gameVersion);
        } catch (Exception e) {
            LOGGER.error("Could not update Cookie's Profit Tracker. Existing installed files were left in place where possible.", e);
        }
    }

    private static String getMinecraftVersion() {
        Optional<ModContainer> minecraft = FabricLoader.getInstance().getModContainer("minecraft");
        if (minecraft.isEmpty()) throw new IllegalStateException("Could not determine the Minecraft version.");
        ModMetadata metadata = minecraft.get().getMetadata();
        return metadata.getVersion().getFriendlyString();
    }

    private static void backupExistingTrackerJars(Path modsDir, Path downloadedTemp) throws Exception {
        Path backupDir = modsDir.resolve(".cookies-profit-tracker-backup");
        try (var files = Files.list(modsDir)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".jar")).toList()) {
                if (file.equals(downloadedTemp) || !containsExpectedModId(file)) continue;
                Files.createDirectories(backupDir);
                Path backup = backupDir.resolve(file.getFileName().toString());
                if (Files.exists(backup)) {
                    backup = backupDir.resolve(file.getFileName() + "." + System.currentTimeMillis() + ".bak");
                }
                Files.move(file, backup, StandardCopyOption.REPLACE_EXISTING);
                LOGGER.info("Moved previous Cookie's Profit Tracker JAR to {}", backup);
            }
        }
    }

    private static boolean containsExpectedModId(Path jar) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            var entry = zip.getEntry("fabric.mod.json");
            if (entry == null) return false;
            try (var reader = new java.io.InputStreamReader(zip.getInputStream(entry), java.nio.charset.StandardCharsets.UTF_8)) {
                return TARGET_MOD_ID.equals(JsonParser.parseReader(reader).getAsJsonObject().get("id").getAsString());
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String sha256(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) digest.update(buffer, 0, read);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void moveReplace(Path source, Path target) throws Exception {
        try {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException ignored) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
