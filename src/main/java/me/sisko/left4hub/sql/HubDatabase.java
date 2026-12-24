package me.sisko.left4hub.sql;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * The hub's own table: who has joined the network before.
 *
 * <p>It moved from MariaDB to PostgreSQL and from concatenated SQL to prepared
 * statements.
 *
 * <p>This used to reach into ProCosmetics' table as well, to add coins and
 * treasure keys. ProCosmetics 2.0.6 replaced the single JSON {@code data} column
 * that made that possible with a relational schema keyed on an internal id, so
 * {@link me.sisko.left4hub.command.GiveCosmeticCommand} goes through the
 * ProCosmetics API instead and this class owns one table again.
 */
public final class HubDatabase implements AutoCloseable {

    private final Logger logger;
    private final HikariDataSource dataSource;
    private final String joinedTable;

    /**
     * Connection details.
     *
     * @param host           hostname
     * @param port           port
     * @param database       database name
     * @param user           role name
     * @param password       role password
     * @param sslMode        libpq ssl mode, normally {@code verify-full}
     * @param poolSize       maximum pooled connections
     * @param joinedTable    table recording first joins
     */
    public record Settings(String host, int port, String database, String user, String password,
                           String sslMode, int poolSize, String joinedTable) {
    }

    public HubDatabase(Logger logger, Settings settings) {
        this.logger = logger;
        this.joinedTable = settings.joinedTable();

        HikariConfig config = new HikariConfig();
        config.setPoolName("left4hub-postgres");
        config.setJdbcUrl("jdbc:postgresql://" + settings.host() + ":" + settings.port()
                + "/" + settings.database());
        config.setDriverClassName(org.postgresql.Driver.class.getName());
        config.setUsername(settings.user());
        config.setPassword(settings.password());
        config.setMaximumPoolSize(Math.max(1, settings.poolSize()));
        config.setMinimumIdle(1);
        config.setConnectionTimeout(5_000L);
        config.setMaxLifetime(1_800_000L);
        config.addDataSourceProperty("sslmode", settings.sslMode());
        // pgjdbc cannot read the OS trust store the way libpq's
        // "sslrootcert=system" does, so point it at the JVM's instead. Shadow
        // rewrites this to the relocated class name at build time.
        config.addDataSourceProperty("sslfactory",
                org.postgresql.ssl.DefaultJavaSSLFactory.class.getName());
        // PlanetScale's pooled endpoint (6432) is PgBouncer in transaction mode,
        // which hands a different backend to each transaction. Server-side named
        // statements do not survive that, so keep everything unprepared.
        config.addDataSourceProperty("prepareThreshold", "0");
        config.addDataSourceProperty("ApplicationName", "Left4Hub");

        this.dataSource = new HikariDataSource(config);
    }

    /**
     * Creates the first-join table if this is a fresh database.
     *
     * @throws SQLException if the database is unreachable or refuses the DDL
     */
    public void createTables() throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS " + joinedTable + " (uuid UUID PRIMARY KEY)")) {
            statement.execute();
        }
    }

    /**
     * Records a player's first join.
     *
     * <p>The old code read the row, then inserted if it was missing -- two
     * statements with a gap in between, so two servers seeing the same player at
     * once could both announce them. This is one statement, and the row either
     * appears or it does not.
     *
     * @param uuid the player
     * @return whether this was their first ever join
     */
    public boolean recordFirstJoin(UUID uuid) {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "INSERT INTO " + joinedTable + " (uuid) VALUES (?) ON CONFLICT DO NOTHING")) {
            statement.setObject(1, uuid);
            return statement.executeUpdate() > 0;
        } catch (SQLException e) {
            logger.log(Level.SEVERE, "Could not record the first join for " + uuid, e);
            return false;
        }
    }

    @Override
    public void close() {
        dataSource.close();
    }
}
