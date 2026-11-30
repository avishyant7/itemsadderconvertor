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
        int geometries = 0;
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
                    String modelPath = name.substring(0, name.toLowerCase(Locale.ROOT).indexOf("/models/"));
                    String modelNamespace = modelPath.substring(modelPath.lastIndexOf('/') + 1);
                    String modelRelativePath = name.substring(name.indexOf("/models/") + "/models/".length());
                    if (!modelNamespace.equals("minecraft") && !modelNamespace.equals("_iainternal")) {
                        try {
                            if (convertJavaModel(target, bedrockRoot, modelNamespace, modelRelativePath, report)) {
                                geometries++;
                            }
                        } catch (Exception modelError) {
                            report.add("Model conversion failed: " + name + " | " + modelError.getMessage());
                        }
                    }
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
        report.add("Bedrock geometry files generated: " + geometries);
        report.add("Geometry conversion supports Java cuboid elements and per-element rotations. Parent-based generated item models, texture alias resolution, attachables, item definitions, font glyphs and Geyser custom-item mappings still require separate conversion.");
        Path reportPath = bedrockRoot.resolve("conversion-report.txt");
        Files.write(reportPath, report, StandardCharsets.UTF_8);

        File output = new File(geyserPacks, "itemsadder-bedrock.mcpack");
        zipDirectory(bedrockRoot, output.toPath());
        Files.copy(reportPath, geyserPacks.toPath().resolve("conversion-report.txt"),
                StandardCopyOption.REPLACE_EXISTING);
        deleteTree(work);
        return new ConversionResult(output, textures, models, geometries);
    }

    private static boolean convertJavaModel(Path source, Path bedrockRoot, String namespace,
                                            String relativeModelPath, List<String> report) throws Exception {
        JsonObject javaModel;
        try (Reader reader = Files.newBufferedReader(source, StandardCharsets.UTF_8)) {
            javaModel = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject();
        }
        if (!javaModel.has("elements") || !javaModel.get("elements").isJsonArray()
                || javaModel.getAsJsonArray("elements").isEmpty()) {
            report.add("No cuboid geometry exported (parent/generated model): " + namespace + "/" + relativeModelPath);
            return false;
        }

        int textureWidth = 16;
        int textureHeight = 16;
        if (javaModel.has("texture_size") && javaModel.get("texture_size").isJsonArray()) {
            JsonArray size = javaModel.getAsJsonArray("texture_size");
            if (size.size() >= 2) {
                textureWidth = Math.max(1, size.get(0).getAsInt());
                textureHeight = Math.max(1, size.get(1).getAsInt());
            }
        }

        JsonArray cubes = new JsonArray();
        JsonArray elements = javaModel.getAsJsonArray("elements");
        for (int i = 0; i < elements.size(); i++) {
            JsonObject element = elements.get(i).getAsJsonObject();
            JsonArray from = element.getAsJsonArray("from");
            JsonArray to = element.getAsJsonArray("to");
            if (from == null || to == null || from.size() < 3 || to.size() < 3) continue;

            double fx = from.get(0).getAsDouble();
            double fy = from.get(1).getAsDouble();
            double fz = from.get(2).getAsDouble();
            double tx = to.get(0).getAsDouble();
            double ty = to.get(1).getAsDouble();
            double tz = to.get(2).getAsDouble();

            JsonObject cube = new JsonObject();
            cube.add("origin", vector(fx - 8.0, fy, fz - 8.0));
            cube.add("size", vector(tx - fx, ty - fy, tz - fz));

            if (element.has("rotation")) {
                JsonObject javaRotation = element.getAsJsonObject("rotation");
                String axis = javaRotation.has("axis") ? javaRotation.get("axis").getAsString() : "y";
                double angle = javaRotation.has("angle") ? javaRotation.get("angle").getAsDouble() : 0.0;
                cube.add("rotation", vector(axis.equals("x") ? angle : 0.0,
                        axis.equals("y") ? angle : 0.0, axis.equals("z") ? angle : 0.0));
                JsonArray javaOrigin = javaRotation.getAsJsonArray("origin");
                if (javaOrigin != null && javaOrigin.size() >= 3) {
                    cube.add("pivot", vector(javaOrigin.get(0).getAsDouble() - 8.0,
                            javaOrigin.get(1).getAsDouble(), javaOrigin.get(2).getAsDouble() - 8.0));
                }
            }

            JsonObject faceUvs = new JsonObject();
            if (element.has("faces") && element.get("faces").isJsonObject()) {
                JsonObject faces = element.getAsJsonObject("faces");
                for (Map.Entry<String, com.google.gson.JsonElement> faceEntry : faces.entrySet()) {
                    if (!faceEntry.getValue().isJsonObject()) continue;
                    JsonObject face = faceEntry.getValue().getAsJsonObject();
                    if (!face.has("uv") || !face.get("uv").isJsonArray()) continue;
                    JsonArray uv = face.getAsJsonArray("uv");
                    if (uv.size() < 4) continue;
                    double u1 = uv.get(0).getAsDouble();
                    double v1 = uv.get(1).getAsDouble();
                    double u2 = uv.get(2).getAsDouble();
                    double v2 = uv.get(3).getAsDouble();
                    JsonObject faceUv = new JsonObject();
                    faceUv.add("uv", vector2(Math.min(u1, u2), Math.min(v1, v2)));
                    faceUv.add("uv_size", vector2(Math.abs(u2 - u1), Math.abs(v2 - v1)));
                    faceUvs.add(faceEntry.getKey(), faceUv);
                }
            }
            if (faceUvs.size() > 0) cube.add("uv", faceUvs);
            cubes.add(cube);
        }

        if (cubes.isEmpty()) return false;
        String modelName = relativeModelPath.replace('\\', '/').replaceAll("\\.json$", "");
        String identifier = "geometry.iac." + namespace.replaceAll("[^a-zA-Z0-9_]", "_")
                + "." + modelName.replace('/', '.').replaceAll("[^a-zA-Z0-9_.]", "_");
        JsonObject description = new JsonObject();
        description.addProperty("identifier", identifier);
        description.addProperty("texture_width", textureWidth);
        description.addProperty("texture_height", textureHeight);
        description.addProperty("visible_bounds_width", 4.0);
        description.addProperty("visible_bounds_height", 4.0);
        description.add("visible_bounds_offset", vector(0, 1, 0));

        JsonObject bone = new JsonObject();
        bone.addProperty("name", "root");
        bone.add("pivot", vector(0, 0, 0));
        bone.add("cubes", cubes);
        JsonArray bones = new JsonArray();
        bones.add(bone);

        JsonObject geometry = new JsonObject();
        geometry.addProperty("format_version", "1.12.0");
        JsonObject geometryEntry = new JsonObject();
        geometryEntry.add("description", description);
        geometryEntry.add("bones", bones);
        JsonArray geometryList = new JsonArray();
        geometryList.add(geometryEntry);
        geometry.add("minecraft:geometry", geometryList);

        Path output = bedrockRoot.resolve("models/entity").resolve(namespace)
                .resolve(modelName + ".geo.json").normalize();
        Path modelRoot = bedrockRoot.resolve("models/entity").normalize();
        if (!output.startsWith(modelRoot)) throw new IOException("Invalid model output path");
        Files.createDirectories(output.getParent());
        Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(geometry),
                StandardCharsets.UTF_8);
        report.add("Bedrock geometry exported: " + namespace + "/" + modelName
                + " | cubes: " + cubes.size() + " | identifier: " + identifier);
        return true;
    }

    private static JsonArray vector2(double x, double y) {
        JsonArray result = new JsonArray();
        result.add(x);
        result.add(y);
        return result;
    }

    private static JsonArray vector(double x, double y, double z) {
        JsonArray result = new JsonArray();
        result.add(x);
        result.add(y);
        result.add(z);
        return result;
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

    record ConversionResult(File output, int textureCount, int modelCount, int geometryCount) {}
}