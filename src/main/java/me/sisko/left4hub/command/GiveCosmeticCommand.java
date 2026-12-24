package me.sisko.left4hub.command;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.function.IntSupplier;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import me.sisko.left4hub.Left4Hub;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import se.filledev.procosmetics.api.ProCosmetics;
import se.filledev.procosmetics.api.ProCosmeticsProvider;
import se.filledev.procosmetics.api.treasure.TreasureChest;
import se.filledev.procosmetics.api.user.User;

/**
 * {@code /givecosmetic <name> <amount> [tier]} -- console only.
 *
 * <p>Without a tier the amount is cosmetic coins; with one it is treasure chests
 * of that tier. Both go through the ProCosmetics API, which resolves the target
 * from its own tables whether or not they are online, writes the balance, and
 * updates any copy of the player it already has loaded.
 *
 * <h2>Why this no longer writes to the database itself</h2>
 *
 * <p>Under ProCosmetics 2.0.3 every player was one row with a JSON {@code data}
 * column, so adding coins was a read-modify-write this plugin could do on its
 * own and the grant was then relayed to the other servers as {@code pc give} so
 * their in-memory copy caught up.
 *
 * <p>2.0.6 replaced that with a relational schema -- {@code <prefix>_users},
 * {@code _cosmetics}, {@code _gadget_ammo}, {@code _treasure_chests} -- joined
 * on an internal {@code SERIAL} id rather than the UUID. There is no {@code data}
 * column left to edit, and the relay would now be actively wrong: {@code pc add}
 * writes to the shared database, so relaying it to four servers would grant the
 * amount four times.
 *
 * <p>The old command also found its target by iterating
 * {@link org.bukkit.Server#getOfflinePlayers()} -- the entire player-data
 * directory, some fifteen hundred entries on this network -- on the main thread.
 */
public final class GiveCosmeticCommand implements BasicCommand {

    private final Left4Hub plugin;

    public GiveCosmeticCommand(Left4Hub plugin) {
        this.plugin = plugin;
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();

        if (sender instanceof Player) {
            sender.sendMessage(Component.text("No permission.", NamedTextColor.RED));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(Component.text(
                    "Usage: /givecosmetic <name> <amount> [tier]", NamedTextColor.RED));
            return;
        }

        int amount;
        try {
            amount = Integer.parseInt(args[1]);
        } catch (NumberFormatException e) {
            sender.sendMessage(Component.text("Amount must be a number.", NamedTextColor.RED));
            return;
        }

        List<String> tiers = plugin.config().cosmetics().tiers();
        Integer tier = null;
        if (args.length > 2) {
            try {
                tier = Integer.parseInt(args[2]);
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("Tier must be a number.", NamedTextColor.RED));
                return;
            }
            if (tier < 0 || tier >= tiers.size()) {
                sender.sendMessage(Component.text(
                        "Tier must be between 0 and " + (tiers.size() - 1) + ".", NamedTextColor.RED));
                return;
            }
        }

        ProCosmetics api = cosmetics();
        if (api == null) {
            sender.sendMessage(Component.text(
                    "ProCosmetics is not loaded; nothing was granted.", NamedTextColor.RED));
            return;
        }

        String name = args[0];
        Integer resolvedTier = tier;

        // getAsync loads the player from ProCosmetics' own tables, so this
        // works for someone who is offline or on another server.
        api.getUserManager().getAsync(name)
                .thenAccept(user -> {
                    if (user == null) {
                        sender.sendMessage(Component.text(
                                name + " has no ProCosmetics record yet; they need to join once first.",
                                NamedTextColor.RED));
                        return;
                    }
                    if (resolvedTier == null) {
                        giveCoins(api, sender, user, amount);
                    } else {
                        giveTreasure(api, sender, user, amount, tiers.get(resolvedTier));
                    }
                })
                .exceptionally(error -> {
                    plugin.getLogger().log(java.util.logging.Level.WARNING,
                            "Could not grant cosmetics to " + name, error);
                    sender.sendMessage(Component.text(
                            "Granting cosmetics to " + name + " failed; see the console.",
                            NamedTextColor.RED));
                    return null;
                });
    }

    private void giveCoins(ProCosmetics api, CommandSender sender, User user, int amount) {
        api.getEconomyManager().getEconomyProvider().addCoinsAsync(user, amount)
                .thenAccept(ok -> {
                    if (Boolean.TRUE.equals(ok)) {
                        report(sender, amount + " cosmetic coins", user, user::getCoins);
                    } else {
                        failed(sender, user, "coins");
                    }
                });
    }

    private void giveTreasure(ProCosmetics api, CommandSender sender, User user,
                              int amount, String key) {
        TreasureChest chest = api.getTreasureChestManager().getTreasureChest(key);
        if (chest == null) {
            sender.sendMessage(Component.text(
                    "ProCosmetics has no treasure chest called '" + key
                            + "'. Check cosmetics.tiers against treasure_chests.yml.",
                    NamedTextColor.RED));
            return;
        }

        // The pair this returns carries the new total, but reading it would mean
        // compiling fastutil into the jar; the User is updated in place, so ask
        // it instead.
        api.getDatabase().addTreasureChestsAsync(user, chest, amount)
                .thenRun(() -> report(sender, amount + " " + key + " treasure chests",
                        user, () -> user.getTreasureChests(chest)));
    }

    private void report(CommandSender sender, String what, User user, IntSupplier balance) {
        String line = "Added " + what + " to " + user.getName()
                + ". New balance: " + balance.getAsInt();
        plugin.getLogger().info(line + " (" + user.getUniqueId() + ")");
        sender.sendMessage(Component.text(line, NamedTextColor.GREEN));
    }

    private void failed(CommandSender sender, User user, String what) {
        sender.sendMessage(Component.text(
                "ProCosmetics refused to add " + what + " to " + user.getName() + ".",
                NamedTextColor.RED));
    }

    /**
     * The ProCosmetics API, or null when the plugin is not installed.
     *
     * <p>It is an optional dependency: the hub can run without cosmetics, and
     * {@code ProCosmeticsProvider.get()} throws rather than returning null when
     * nothing has registered.
     */
    private ProCosmetics cosmetics() {
        if (!plugin.getServer().getPluginManager().isPluginEnabled("ProCosmetics")) {
            return null;
        }
        try {
            return ProCosmeticsProvider.get();
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        if (args.length <= 1) {
            String prefix = (args.length == 0 ? "" : args[0]).toLowerCase(Locale.ROOT);
            return plugin.getServer().getOnlinePlayers().stream()
                    .map(Player::getName)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .toList();
        }
        if (args.length == 3) {
            List<String> tiers = plugin.config().cosmetics().tiers();
            return java.util.stream.IntStream.range(0, tiers.size())
                    .mapToObj(String::valueOf)
                    .toList();
        }
        return List.of();
    }
}
