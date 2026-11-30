# ItemsAdder Bedrock Converter

A free, open-source Paper plugin prototype for preparing an ItemsAdder Java resource pack for use as a Bedrock resource-pack draft with Geyser.

## Current status: early prototype

The current build reads a Java resource-pack ZIP, extracts PNG textures under Java's `assets/<namespace>/textures/` layout, writes a Bedrock `manifest.json`, creates a texture index, and exports Java cuboid model geometry as Bedrock `.geo.json` files under `models/entity/<namespace>/`. Geometry conversion includes element dimensions, per-element rotation pivots, and face UV rectangles.

`plugins/Geyser-Spigot/packs/itemsadder-bedrock.mcpack`

The conversion report is included inside the mcpack and is also written separately to:

`plugins/Geyser-Spigot/packs/conversion-report.txt`

Unsafe archive entries are skipped and summarized in the report instead of producing hundreds of repeated lines.

## Important limitations

This is **not yet a complete Java-to-Bedrock converter**. Generated geometry is an intermediate asset and is not automatically connected to Bedrock items. Parent-based generated item models, Java texture-variable alias resolution (for example `ia:52`), Bedrock attachables, custom item definitions, Java font providers/glyphs, and Geyser custom-item mappings are not yet converted. UV orientation and model transforms should be validated in a Bedrock client before production use. Rank glyphs rendered through ItemsAdder font images need a separate Bedrock UI/font implementation.

Do not deploy this prototype as a finished production pack. Review the conversion report and test with a Bedrock client.

## Build

Requires JDK 21 and Gradle 8+.

```bash
gradle build
```

The plugin JAR is generated in `build/libs/`.

## Install and use

1. Install the built JAR in the Paper server's `plugins` folder.
2. Ensure Geyser-Spigot is installed and has a `plugins/Geyser-Spigot/packs` directory.
3. Restart the server.
4. Put the ItemsAdder-generated Java resource-pack ZIP at `plugins/ItemsAdder/output/generated.zip`.
5. Run `/iac convert` as an operator.
6. Find the mcpack and report in `plugins/Geyser-Spigot/packs/`.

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
