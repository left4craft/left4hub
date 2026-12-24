package me.sisko.left4hub;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import me.sisko.left4hub.redis.RedisBridge;
import me.sisko.left4hub.sql.HubDatabase;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;

/**
 * An immutable snapshot of {@code config.yml}.
 *
 * <p>The spawn point, the hotbar items, the three rotating announcements, the
 * treasure-chest tiers and every lobby protection
 * were compiled into the old jar. The unused {@code remote} and {@code ssh}
 * blocks -- an SSH tunnel to a WordPress database on shared hosting, whose code
 * had been commented out for years -- are gone.
 *
 * @param redis         Redis connection details
 * @param keys          Redis keys and channels
 * @param database      Postgres connection details
 * @param lobby         lobby behaviour
 * @param announcements the rotating announcements
 * @param cosmetics     treasure-chest tier names
 * @param donations     Stripe donation polling
 */
public record Left4HubConfig(
        RedisBridge.Settings redis,
        Keys keys,
        HubDatabase.Settings database,
        Lobby lobby,
        Announcements announcements,
        Cosmetics cosmetics,
        Donations donations) {

    /**
     * @param chatChannel          cross-server chat, where the first-join notice goes
     * @param broadcastChannel     punishment broadcasts relayed to Discord
     * @param punishChannel        told to refresh when a ban or mute changes
     * @param consoleChannelFormat console relay, with {@code {server}} substituted
     */
    public record Keys(String chatChannel, String broadcastChannel, String punishChannel,
                       String consoleChannelFormat) {

        /**
         * The console relay channel for a given server.
         *
         * @param server the server name
         * @return the channel
         */
        public String consoleChannel(String server) {
            return consoleChannelFormat.replace("{server}", server);
        }
    }

    /**
     * @param teleportOnJoin whether joining players are moved to the spawn point
     * @param spawn          the spawn point, in the player's current world
     * @param items          the hotbar
     * @param protections    what the lobby forbids
     */
    public record Lobby(boolean teleportOnJoin, Spawn spawn, List<Item> items, Protections protections) {

        /**
         * @param x     x coordinate
         * @param y     y coordinate
         * @param z     z coordinate
         * @param yaw   facing
         * @param pitch tilt
         */
        public record Spawn(double x, double y, double z, float yaw, float pitch) {
        }

        /**
         * @param slot     hotbar slot
         * @param material the item
         * @param name     display markup
         * @param command  what right-clicking it runs, without the slash
         */
        public record Item(int slot, Material material, String name, String command) {
        }

        /**
         * @param damage         cancel all damage to players
         * @param hunger         keep players fed
         * @param blockBreak     forbid breaking blocks outside creative
         * @param blockPlace     forbid placing blocks outside creative
         * @param itemDrop       forbid dropping items outside creative
         * @param inventoryClick forbid moving items outside creative
         * @param weather        keep the weather clear
         * @param cropTrampling  stop farmland being trampled
         */
        public record Protections(boolean damage, boolean hunger, boolean blockBreak,
                                  boolean blockPlace, boolean itemDrop, boolean inventoryClick,
                                  boolean weather, boolean cropTrampling) {
        }
    }

    /**
     * @param intervalSeconds gap between announcements
     * @param messages        the rotation
     */
    public record Announcements(int intervalSeconds, List<String> messages) {
    }

    /**
     * @param tiers ProCosmetics treasure-chest keys, indexed by the tier argument
     */
    public record Cosmetics(List<String> tiers) {
    }

    /**
     * @param enabled     whether to poll the queue at all
     * @param pollSeconds gap between polls
     * @param configFile  the Stripe/AWS credentials file in the plugin folder
     */
    public record Donations(boolean enabled, int pollSeconds, String configFile) {
    }

    /**
     * Reads the settings out of a loaded config.
     *
     * @param config the plugin config
     * @return the snapshot
     */
    public static Left4HubConfig from(FileConfiguration config) {
        ConfigurationSection redis = section(config, "redis");
        ConfigurationSection keys = section(config, "redis.keys");
        ConfigurationSection database = section(config, "database");
        ConfigurationSection lobby = section(config, "lobby");
        ConfigurationSection spawn = section(config, "lobby.spawn");
        ConfigurationSection protections = section(config, "lobby.protections");
        ConfigurationSection announcements = section(config, "announcements");
        ConfigurationSection cosmetics = section(config, "cosmetics");
        ConfigurationSection donations = section(config, "donations");

        return new Left4HubConfig(
                new RedisBridge.Settings(
                        redis.getString("host", "127.0.0.1"),
                        redis.getInt("port", 6379),
                        redis.getString("username", ""),
                        redis.getString("password", ""),
                        redis.getInt("database", 0),
                        redis.getInt("timeout-millis", 2000),
                        redis.getInt("max-connections", 4)),
                new Keys(
                        keys.getString("chat-channel", "minecraft.chat"),
                        keys.getString("broadcast-channel", "minecraft.chat.global.out"),
                        keys.getString("punish-channel", "minecraft.punish"),
                        keys.getString("console-channel-format", "minecraft.console.{server}.in")),
                new HubDatabase.Settings(
                        database.getString("host", "localhost"),
                        database.getInt("port", 5432),
                        database.getString("database", "postgres"),
                        database.getString("user", "postgres"),
                        database.getString("password", ""),
                        database.getString("ssl-mode", "verify-full"),
                        database.getInt("pool-size", 2),
                        database.getString("joined-table", "joined_uuids")),
                new Lobby(
                        lobby.getBoolean("teleport-on-join", true),
                        new Lobby.Spawn(
                                spawn.getDouble("x", 0.5),
                                spawn.getDouble("y", 64),
                                spawn.getDouble("z", 0.5),
                                (float) spawn.getDouble("yaw", -90),
                                (float) spawn.getDouble("pitch", 0)),
                        items(lobby),
                        new Lobby.Protections(
                                protections.getBoolean("damage", true),
                                protections.getBoolean("hunger", true),
                                protections.getBoolean("block-break", true),
                                protections.getBoolean("block-place", true),
                                protections.getBoolean("item-drop", true),
                                protections.getBoolean("inventory-click", true),
                                protections.getBoolean("weather", true),
                                protections.getBoolean("crop-trampling", true))),
                new Announcements(
                        announcements.getInt("interval-seconds", 1800),
                        List.copyOf(announcements.getStringList("messages"))),
                new Cosmetics(List.copyOf(cosmetics.getStringList("tiers"))),
                new Donations(
                        donations.getBoolean("enabled", true),
                        donations.getInt("poll-seconds", 10),
                        donations.getString("config-file", "stripe.json")));
    }

    private static List<Lobby.Item> items(ConfigurationSection lobby) {
        List<Lobby.Item> items = new ArrayList<>();

        for (java.util.Map<?, ?> row : lobby.getMapList("items")) {
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> raw = (java.util.Map<String, Object>) row;

            String material = String.valueOf(raw.get("material")).toUpperCase(Locale.ROOT);
            Material icon = Material.matchMaterial(material);
            if (icon == null) {
                throw new IllegalArgumentException("lobby item has an unknown material: " + material);
            }
            items.add(new Lobby.Item(
                    ((Number) raw.getOrDefault("slot", 0)).intValue(),
                    icon,
                    String.valueOf(raw.getOrDefault("name", material)),
                    String.valueOf(raw.getOrDefault("command", ""))));
        }

        return List.copyOf(items);
    }

    private static ConfigurationSection section(FileConfiguration config, String path) {
        ConfigurationSection section = config.getConfigurationSection(path);
        if (section == null) {
            throw new IllegalStateException(
                    "config.yml is missing the '" + path + "' section. Delete it to regenerate the defaults.");
        }
        return section;
    }
}
