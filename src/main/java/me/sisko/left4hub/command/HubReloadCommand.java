package me.sisko.left4hub.command;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import me.sisko.left4hub.Left4Hub;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /hubreload} -- console only, re-reads config.yml, stripe.json and the
 * connections.
 */
public final class HubReloadCommand implements BasicCommand {

    private final Left4Hub plugin;

    public HubReloadCommand(Left4Hub plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();

        if (sender instanceof Player) {
            sender.sendMessage(Component.text("No permission.", NamedTextColor.RED));
            return;
        }

        try {
            plugin.reloadLeft4Hub();
            sender.sendMessage(Component.text("Left4Hub reloaded.", NamedTextColor.GREEN));
        } catch (Exception e) {
            sender.sendMessage(Component.text(
                    "Reload failed: " + e.getMessage() + ". Check the console.", NamedTextColor.RED));
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Reload failed", e);
        }
    }
}
