package me.sisko.left4hub;

import java.util.List;
import java.util.UUID;
import java.util.logging.Level;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import litebans.api.Events;
import me.sisko.left4hub.command.GiveCosmeticCommand;
import me.sisko.left4hub.command.HubReloadCommand;
import me.sisko.left4hub.lobby.LobbyListener;
import me.sisko.left4hub.redis.RedisBridge;
import me.sisko.left4hub.sql.HubDatabase;
import me.sisko.left4hub.text.AmpersandColors;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Lobby behaviour and cosmetics for the Left4Craft hub.
 *
 * <p>The Paper 26.2 rewrite. Beyond the API upgrade, two things are
 * structurally different: the database is PostgreSQL rather than MariaDB, and
 * the plugin no longer opens an SSH tunnel to a WordPress database on shared
 * hosting -- that code had been commented out for years and its credentials are
 * gone from the config.
 */
public final class Left4Hub extends JavaPlugin {

    private Left4HubConfig config;
    private RedisBridge redis;
    private HubDatabase database;
    private LobbyListener lobby;
    private PunishmentBridge punishments;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        try {
            start();
        } catch (Exception e) {
            getLogger().log(Level.SEVERE, "Left4Hub could not start", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        lobby = new LobbyListener(this);
        getServer().getPluginManager().registerEvents(lobby, this);

        punishments = new PunishmentBridge(this);
        Events.get().register(punishments);

        registerCommands();
    }

    @Override
    public void onDisable() {
        if (punishments != null) {
            Events.get().unregister(punishments);
        }
        stop();
    }

    /**
     * Re-reads config.yml and rebuilds every connection.
     *
     * @throws Exception if the new settings are unusable
     */
    public void reloadLeft4Hub() throws Exception {
        reloadConfig();
        stop();
        start();
    }

    private void start() throws Exception {
        config = Left4HubConfig.from(getConfig());

        redis = new RedisBridge(getLogger(), config.redis());
        database = new HubDatabase(getLogger(), config.database());
        database.createTables();

        getLogger().info("Redis " + config.redis().host() + ":" + config.redis().port()
                + ", Postgres " + config.database().host() + ":" + config.database().port()
                + "/" + config.database().database());
    }

    private void stop() {
        if (redis != null) {
            redis.close();
            redis = null;
        }
        if (database != null) {
            database.close();
            database = null;
        }
    }

    private void registerCommands() {
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> {
            var commands = event.registrar();
            // GiveCosmeticCommand names ProCosmetics API types directly, and
            // ProCosmetics is an optional dependency -- if it is missing, its
            // classes are not on our classpath and loading the command class
            // would fail, taking /hubreload down with it.
            if (getServer().getPluginManager().isPluginEnabled("ProCosmetics")) {
                commands.register("givecosmetic", "Give a player cosmetic coins or keys", List.of(),
                        new GiveCosmeticCommand(this));
            } else {
                getLogger().warning("ProCosmetics is not loaded; /givecosmetic is unavailable.");
            }
            commands.register("hubreload", "Reload Left4Hub", List.of(),
                    new HubReloadCommand(this));
        });
    }

    /**
     * Publishes the network-wide "first time here" notice if this really is the
     * player's first join.
     *
     * @param player the joining player
     */
    public void announceFirstJoin(Player player) {
        UUID uuid = player.getUniqueId();
        String username = player.getName();

        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            if (database.recordFirstJoin(uuid)) {
                lobby.publishFirstJoin(username);
            } else {
                getLogger().fine(uuid + " has joined before.");
            }
        });
    }

    /**
     * The current settings.
     *
     * @return the config snapshot
     */
    public Left4HubConfig config() {
        return config;
    }

    /**
     * The Redis connection.
     *
     * @return the bridge
     */
    public RedisBridge redis() {
        return redis;
    }

    /**
     * The hub's tables.
     *
     * @return the database
     */
    public HubDatabase database() {
        return database;
    }

    /**
     * Renders ampersand markup. Exposed so commands share one parser.
     *
     * @param markup the markup
     * @return the rendered component
     */
    public net.kyori.adventure.text.Component render(String markup) {
        return AmpersandColors.format(markup);
    }
}
