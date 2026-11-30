package gg.avishyant.itemsadderconvertor;

import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.concurrent.CompletableFuture;

public final class ItemsAdderBedrockConverter extends JavaPlugin {
    private PackConverter converter;

    @Override
    public void onEnable() {
        converter = new PackConverter(this);
        getLogger().info("ItemsAdder Bedrock Converter enabled. Use /iac help.");
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!command.getName().equalsIgnoreCase("iac")) return false;
        if (!sender.hasPermission("iac.admin")) {
            sender.sendMessage("§cYou do not have permission.");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            sender.sendMessage("§6ItemsAdder Bedrock Converter");
            sender.sendMessage("§e/iac convert [path-to-java-pack.zip]");
            sender.sendMessage("§7Default input: plugins/ItemsAdder/output/generated.zip");
            sender.sendMessage("§7Pack output: plugins/Geyser-Spigot/packs/itemsadder-bedrock.mcpack");
            sender.sendMessage("§7Report: plugins/Geyser-Spigot/packs/conversion-report.txt");
            return true;
        }
        if (!args[0].equalsIgnoreCase("convert")) {
            sender.sendMessage("§cUnknown subcommand. Use /iac help.");
            return true;
        }

        File input = args.length >= 2
                ? new File(getServer().getWorldContainer(), args[1])
                : new File(getServer().getPluginsFolder(), "ItemsAdder/output/generated.zip");
        if (!input.isFile()) {
            sender.sendMessage("§cInput ZIP not found: " + input.getPath());
            return true;
        }

        sender.sendMessage("§eStarting pack analysis and Bedrock texture export...");
        CompletableFuture.runAsync(() -> {
            try {
                PackConverter.ConversionResult result = converter.convert(input);
                getServer().getScheduler().runTask(this, () -> {
                    sender.sendMessage("§aPack export finished: §f" + result.output().getPath());
                    sender.sendMessage("§7Textures copied: §f" + result.textureCount()
                            + " §7| Java models scanned: §f" + result.modelCount());
                    sender.sendMessage("§7Bedrock geometry files generated: §f" + result.geometryCount());
                    sender.sendMessage("§7Report saved to: §fplugins/Geyser-Spigot/packs/conversion-report.txt");
                    sender.sendMessage("§eTexture bindings, attachables, font glyphs and Geyser item mappings still need conversion.");
                });
            } catch (Exception exception) {
                getLogger().severe("Pack conversion failed: " + exception.getMessage());
                getServer().getScheduler().runTask(this,
                        () -> sender.sendMessage("§cConversion failed: " + exception.getMessage()));
            }
        });
        return true;
    }
}