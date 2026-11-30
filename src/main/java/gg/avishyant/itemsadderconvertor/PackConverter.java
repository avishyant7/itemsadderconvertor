package gg.avishyant.itemsadderconvertor;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.GsonBuilder;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;

final class PackConverter {
    private static final long MAX_ENTRY_SIZE = 64L * 1024 * 1024;
    private static final int MAX_ENTRIES = 20000;
    private static final int MAX_UNSAFE_SAMPLES = 10;
    private final JavaPlugin plugin;

    PackConverter(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    ConversionResult convert(File input) throws Exception {
        File geyserPacks = new File(plugin.getServer().getPluginsFolder(), "Geyser-Spigot/packs");
        if (!geyserPacks.exists() && !geyserPacks.mkdirs()) {
            throw new IOException("Could not create Geyser-Spigot/packs");
        }

        Path work = plugin.getDataFolder().toPath().resolve("work-" + UUID.randomUUID());
        Files.createDirectories(work);
        Path bedrockRoot = work.resolve("bedrock_pack");
        Files.createDirectories(bedrockRoot);

        int textures = 0;
        int models = 0;
        int unsafeEntries = 0;
        List<String> unsafeSamples = new ArrayList<>();
        List<String> report = new ArrayList<>();
        Map<String, String> textureNames = new TreeMap<>();

        try (ZipFile zip = new ZipFile(input)) {
            Enumeration<? extends ZipEntry> archiveEntries = zip.entries();
            int entries = 0;
            while (archiveEntries.hasMoreElements()) {
                ZipEntry entry = archiveEntries.nextElement();
                if (++entries > MAX_ENTRIES) throw new IOException("ZIP contains too many entries");
                if (entry.isDirectory()) continue;

                String name = entry.getName().replace('\\', '/');
                if (name.startsWith("/") || name.contains("../") || name.equals("..")) {
                    unsafeEntries++;
                    if (unsafeSamples.size() < MAX_UNSAFE_SAMPLES) unsafeSamples.add(name);
                    continue;
                }
                Path target = work.resolve(name).normalize();
                if (!target.startsWith(work)) {
                    unsafeEntries++;
                    if (unsafeSamples.size() < MAX_UNSAFE_SAMPLES) unsafeSamples.add(name);
                    continue;
                }
                Files.createDirectories(target.getParent());
                try (InputStream entryInput = zip.getInputStream(entry)) {
                    copyLimited(entryInput, target);
                }

                String normalized = "/" + name;
                int assetsAt = normalized.indexOf("/assets/");
                if (assetsAt >= 0 && name.toLowerCase(Locale.ROOT).endsWith(".png")) {
                    String relative = normalized.substring(assetsAt + "/assets/".length());
                    int namespaceEnd = relative.indexOf('/');
                    if (namespaceEnd > 0) {
                        String namespace = relative.substring(0, namespaceEnd);
                        String assetPath = relative.substring(namespaceEnd + 1);
                        if (assetPath.startsWith("textures/")) {
                            String bedrockPath = namespace + "/" + assetPath.substring("textures/".length());
                            Path destination = bedrockRoot.resolve("textures").resolve(bedrockPath).normalize();
                            if (destination.startsWith(bedrockRoot)) {
                                Files.createDirectories(destination.getParent());
                                Files.copy(target, destination, StandardCopyOption.REPLACE_EXISTING);
                                String key = bedrockPath.replace('\\', '/');
                                textureNames.put(key, key);
                                textures++;
                            }
                        }
                    }
                }
                if (name.contains("/models/") && name.endsWith(".json")) {
                    models++;
                    report.add("Java model needs Bedrock geometry conversion: " + name);
                }
                if (name.contains("/font/") && name.endsWith(".json")) {
                    report.add("Java font definition needs Bedrock glyph conversion: " + name);
                }
            }
        }

        if (unsafeEntries > 0) {
            report.add("Unsafe archive entries skipped: " + unsafeEntries);
            for (String sample : unsafeSamples) report.add("Unsafe entry sample: " + sample);
            if (unsafeEntries > unsafeSamples.size()) report.add("Additional unsafe entry names omitted.");
        }

        writeManifest(bedrockRoot);
        writeTextureIndex(bedrockRoot, textureNames.keySet());
        report.add(0, "ItemsAdder Bedrock Converter 0.1.1");
        report.add("Textures exported: " + textures);
        report.add("Java model JSON files found: " + models);
        report.add("This build exports textures and a Bedrock manifest. It does not yet translate Java model geometry, Java font providers/glyphs, item definitions, or Geyser custom-item mappings.");
        Path reportPath = bedrockRoot.resolve("conversion-report.txt");
        Files.write(reportPath, report, StandardCharsets.UTF_8);

        File output = new File(geyserPacks, "itemsadder-bedrock.mcpack");
        zipDirectory(bedrockRoot, output.toPath());
        Files.copy(reportPath, geyserPacks.toPath().resolve("conversion-report.txt"),
                StandardCopyOption.REPLACE_EXISTING);
        deleteTree(work);
        return new ConversionResult(output, textures, models);
    }

    private static long copyLimited(InputStream input, Path target) throws IOException {
        try (OutputStream output = Files.newOutputStream(target)) {
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) != -1) {
                total += read;
                if (total > MAX_ENTRY_SIZE) throw new IOException("ZIP entry exceeds 64 MiB: " + target.getFileName());
                output.write(buffer, 0, read);
            }
            return total;
        }
    }

    private static void writeManifest(Path root) throws Exception {
        JsonObject header = new JsonObject();
        header.addProperty("name", "ItemsAdder Converted Pack");
        header.addProperty("description", "Generated by ItemsAdder Bedrock Converter");
        header.addProperty("uuid", stableUuid("header"));
        header.addProperty("version", "1.0.0");
        header.addProperty("min_engine_version", "1.20.0");

        JsonObject module = new JsonObject();
        module.addProperty("type", "resources");
        module.addProperty("uuid", stableUuid("module"));
        module.addProperty("version", "1.0.0");

        JsonArray modules = new JsonArray();
        modules.add(module);
        JsonObject manifest = new JsonObject();
        manifest.addProperty("format_version", 2);
        manifest.add("header", header);
        manifest.add("modules", modules);
        Files.writeString(root.resolve("manifest.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(manifest), StandardCharsets.UTF_8);
    }

    private static void writeTextureIndex(Path root, Set<String> textures) throws IOException {
        JsonObject textureData = new JsonObject();
        textureData.addProperty("resource_pack_name", "itemsadder_converted");
        textureData.addProperty("texture_name", "atlas.items");
        JsonObject entries = new JsonObject();
        for (String path : textures) {
            if (!path.toLowerCase(Locale.ROOT).endsWith(".png")) continue;
            JsonObject item = new JsonObject();
            item.addProperty("textures", "textures/" + path);
            entries.add("iac:" + path.substring(0, path.length() - 4).replace('/', '.'), item);
        }
        textureData.add("texture_data", entries);
        Files.createDirectories(root.resolve("textures"));
        Files.writeString(root.resolve("textures/item_texture.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(textureData), StandardCharsets.UTF_8);
    }

    private static String stableUuid(String salt) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256")
                .digest(("itemsadder-bedrock-converter-" + salt).getBytes(StandardCharsets.UTF_8));
        bytes[6] = (byte) ((bytes[6] & 0x0f) | 0x50);
        bytes[8] = (byte) ((bytes[8] & 0x3f) | 0x80);
        return UUID.nameUUIDFromBytes(Arrays.copyOf(bytes, 16)).toString();
    }

    private static void zipDirectory(Path source, Path output) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(output)))) {
            try (var paths = Files.walk(source)) {
                for (Path path : paths.filter(Files::isRegularFile).toList()) {
                    String name = source.relativize(path).toString().replace('\\', '/');
                    zip.putNextEntry(new ZipEntry(name));
                    Files.copy(path, zip);
                    zip.closeEntry();
                }
            }
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    record ConversionResult(File output, int textureCount, int modelCount) {}
}