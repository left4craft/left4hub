package me.sisko.left4hub.redis;

import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import redis.clients.jedis.ConnectionPoolConfig;
import redis.clients.jedis.DefaultJedisClientConfig;
import redis.clients.jedis.RedisClient;

/**
 * The plugin's one connection to Redis.
 *
 * <p>The old code built {@code new Jedis(host)} -- note the missing port, so it
 * always used 6379 whatever the config said -- authenticated, published one
 * message and dropped the socket, for every punishment broadcast and every
 * cosmetics grant. This holds a pooled client for the plugin's lifetime.
 *
 * <p>Failures are logged and swallowed: Redis being down should cost a Discord
 * relay, not a stack trace in the middle of a ban.
 */
public final class RedisBridge implements AutoCloseable {

    private final Logger logger;
    private final RedisClient client;

    /**
     * Connection details.
     *
     * @param host           hostname
     * @param port           port
     * @param username       ACL username, empty for the default user
     * @param password       password, empty if the server takes none
     * @param database       database index
     * @param timeoutMillis  socket timeout
     * @param maxConnections pool size
     */
    public record Settings(String host, int port, String username, String password,
                           int database, int timeoutMillis, int maxConnections) {
    }

    public RedisBridge(Logger logger, Settings settings) {
        this.logger = logger;

        DefaultJedisClientConfig.Builder config = DefaultJedisClientConfig.builder()
                .connectionTimeoutMillis(settings.timeoutMillis())
                .socketTimeoutMillis(settings.timeoutMillis())
                .database(settings.database())
                .clientName("left4hub");

        if (!settings.password().isEmpty()) {
            config.password(settings.password());
        }
        if (!settings.username().isEmpty()) {
            config.user(settings.username());
        }

        ConnectionPoolConfig pool = new ConnectionPoolConfig();
        pool.setMaxTotal(Math.max(2, settings.maxConnections()));
        pool.setMaxIdle(Math.max(2, settings.maxConnections()));
        pool.setMinIdle(1);
        pool.setTestOnBorrow(true);

        this.client = RedisClient.builder()
                .hostAndPort(settings.host(), settings.port())
                .clientConfig(config.build())
                .poolConfig(pool)
                .build();
    }

    /**
     * Publishes a message.
     *
     * @param channel the channel
     * @param message the payload
     */
    public void publish(String channel, String message) {
        run("publish to " + channel, redis -> redis.publish(channel, message));
    }

    private void run(String what, Consumer<RedisClient> action) {
        try {
            action.accept(client);
        } catch (Exception e) {
            logger.log(Level.WARNING, "Redis " + what + " failed", e);
        }
    }

    @Override
    public void close() {
        try {
            client.close();
        } catch (Exception e) {
            logger.log(Level.FINE, "Closing the Redis client failed", e);
        }
    }
}
