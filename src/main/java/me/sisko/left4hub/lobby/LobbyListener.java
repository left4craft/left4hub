package me.sisko.left4hub.lobby;

import com.google.gson.JsonObject;

import me.sisko.left4hub.Left4Hub;
import me.sisko.left4hub.Left4HubConfig;
import me.sisko.left4hub.text.AmpersandColors;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.inventory.ItemStack;

/**
 * The lobby itself: spawn, hotbar, and the rules that make it a lobby.
 *
 * <p>Every protection is a config switch now rather than an unconditional
 * cancel, and the hotbar comes from config rather than three hardcoded
 * {@link ItemStack}s.
 */
public final class LobbyListener implements Listener {

    private final Left4Hub plugin;

    public LobbyListener(Left4Hub plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Left4HubConfig.Lobby lobby = plugin.config().lobby();

        if (lobby.teleportOnJoin()) {
            Left4HubConfig.Lobby.Spawn spawn = lobby.spawn();
            player.teleport(new Location(player.getWorld(), spawn.x(), spawn.y(), spawn.z(),
                    spawn.yaw(), spawn.pitch()));
        }

        player.getInventory().clear();
        for (Left4HubConfig.Lobby.Item item : lobby.items()) {
            player.getInventory().setItem(item.slot(), icon(item));
        }

        plugin.announceFirstJoin(player);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent event) {
        if (!plugin.config().lobby().protections().hunger()) {
            return;
        }
        if (event.getEntity() instanceof Player player) {
            event.setCancelled(true);
            player.setFoodLevel(20);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (plugin.config().lobby().protections().damage() && event.getEntity() instanceof Player) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!plugin.config().lobby().protections().inventoryClick()) {
            return;
        }
        if (event.getWhoClicked() instanceof Player player && !isBuilding(player)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent event) {
        if (plugin.config().lobby().protections().itemDrop() && !isBuilding(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onWeather(WeatherChangeEvent event) {
        // Only cancel the change to bad weather; cancelling every change would
        // also prevent rain ever stopping if it somehow started.
        if (plugin.config().lobby().protections().weather() && event.toWeatherState()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (plugin.config().lobby().protections().blockBreak() && !isBuilding(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (plugin.config().lobby().protections().blockPlace() && !isBuilding(event.getPlayer())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        Player player = event.getPlayer();

        if (plugin.config().lobby().protections().cropTrampling()
                && !isBuilding(player)
                && event.getAction() == Action.PHYSICAL) {
            event.setCancelled(true);
            return;
        }

        if (isBuilding(player) || !event.getAction().isRightClick()) {
            return;
        }

        // The old version keyed this off the open inventory being titled
        // "crafting", which is the vanilla player inventory's title in English
        // and something else entirely in every other language.
        ItemStack held = player.getInventory().getItemInMainHand();
        plugin.config().lobby().items().stream()
                .filter(item -> item.material() == held.getType())
                .filter(item -> !item.command().isEmpty())
                .findFirst()
                .ifPresent(item -> {
                    event.setCancelled(true);
                    plugin.getServer().dispatchCommand(player, item.command());
                });
    }

    private ItemStack icon(Left4HubConfig.Lobby.Item item) {
        ItemStack stack = ItemStack.of(item.material());
        stack.editMeta(meta -> meta.displayName(
                AmpersandColors.format(item.name()).decoration(TextDecoration.ITALIC, false)));
        return stack;
    }

    private boolean isBuilding(Player player) {
        return player.getGameMode() == GameMode.CREATIVE;
    }

    /**
     * Publishes the "joined for the first time" notice.
     *
     * @param username the player's name
     */
    public void publishFirstJoin(String username) {
        JsonObject payload = new JsonObject();
        payload.addProperty("type", "welcome");
        payload.addProperty("name", username);
        plugin.redis().publish(plugin.config().keys().chatChannel(), payload.toString());
    }
}
