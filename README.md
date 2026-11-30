# ItemsAdder Bedrock Converter

A free, open-source Paper plugin prototype for preparing an ItemsAdder Java resource pack for use as a Bedrock resource-pack draft with Geyser.

## Current status: early prototype

Version 0.1.0 reads a Java resource-pack ZIP, extracts PNG textures under Java's `assets/<namespace>/textures/` layout, writes a Bedrock `manifest.json`, creates a basic texture index, and exports:

`plugins/Geyser/packs/itemsadder-bedrock.mcpack`

A `conversion-report.txt` is included in the generated pack.

## Important limitations

This is **not yet a complete Java-to-Bedrock converter**. This prototype does not convert Java 3D model geometry, attachables, custom item definitions, Java font providers/glyphs, or Geyser custom-item mappings. Copying a PNG and listing it in an atlas does not make it a working Bedrock custom item by itself. Rank glyphs rendered through ItemsAdder font images need a separate Bedrock UI/font implementation and are not automatically converted.

Do not deploy this prototype as a finished production pack. Review the conversion report and test with a Bedrock client.

## Build

Requires JDK 21 and Gradle 8+.

```bash
gradle build
```

The plugin JAR is generated in `build/libs/`.

## Install and use

1. Install the built JAR in the Paper server's `plugins` folder.
2. Ensure Geyser is installed and has a `plugins/Geyser/packs` directory.
3. Restart the server.
4. Put the ItemsAdder-generated Java resource-pack ZIP at `plugins/ItemsAdder/output/generated.zip`.
5. Run `/iac convert` as an operator.
6. Review `conversion-report.txt` inside the generated mcpack and validate it with a Bedrock client.

You can provide another ZIP path relative to the server working directory:

```
/iac convert plugins/ItemsAdder/output/my-pack.zip
```

## Commands

- `/iac help`
- `/iac convert [zip-path]`

Permission: `iac.admin` (default: op)

## Safety

The converter rejects archive path traversal and limits individual ZIP entries to 64 MiB and archives to 20,000 entries.
