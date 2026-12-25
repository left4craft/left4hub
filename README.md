# Left4Hub

Lobby behaviour, donation processing and cosmetics for the Left4Craft hub. Runs
on the hub server only.

Rewritten for **Paper 26**, **PostgreSQL** and **AWS SDK v2**. The previous
version targeted Paper 1.21.11, MariaDB and AWS SDK v1.

## Building

Needs **JDK 25** — Paper's API class files are major version 69. `gradlew`
downloads the right Gradle.

```sh
./gradlew build
# -> build/libs/left4hub-2.0.0.jar
```

`libs/litebans-api-2.19.0.jar` is the `litebans.api` package lifted out of
LiteBans.jar, because LiteBans publishes no public Maven artifact. Regenerate it
after a LiteBans upgrade:

```sh
unzip -q LiteBans.jar 'litebans/api/*' -d /tmp/lb
(cd /tmp/lb && jar cf litebans-api-<version>.jar litebans)
```

`libs/procosmetics-api-2.0.6.jar` is the same thing for ProCosmetics; the
commands are in `build.gradle.kts`.

## What it does

- Lobby rules: spawn teleport, hotbar items, and the protections that stop
  players breaking, placing, dropping, starving or taking damage.
- Rotating announcements.
- `/givecosmetic <name> <amount> [tier]` — grants ProCosmetics coins or treasure
  chests. Console only.
- `/hubreload` — re-reads `config.yml` and `stripe.json` and reconnects. Console
  only.
- Relays LiteBans broadcasts to the Discord bot, and pokes it to re-sync roles
  when a ban or mute changes.
- Announces a player's first ever join to the network.
- Polls an SQS queue that a Stripe webhook writes to, and runs the commands a
  purchase carries.

## Requirements

| | |
|---|---|
| Server | Paper 26.3 |
| Java | 25 |
| Required | LiteBans, Left4Chat, Redis, PostgreSQL |
| Optional | ProCosmetics 2.0.6+ (needed for `/givecosmetic`) |

Left4Chat is required because `/announce`, which Left4Hub uses for announcements
and donation notices, belongs to it. Vault is no longer a dependency; the old
plugin declared it and never used it.

## Configuration

`config.yml` is generated on first start and is a new schema. Everything that was
compiled into the old jar is configurable: the spawn point, the hotbar items and
what they run, the announcements, the lobby protections, and the treasure tier
names.

The `remote` and `ssh` blocks are gone. They configured an SSH tunnel to a
WordPress and phpBB database on shared hosting, and the code that used them had
been commented out for years.

`stripe.json` holds the AWS credentials and the SQS queue URL. It is not created
automatically; copy it across from the old server. Donation polling logs a
warning and stays off if it is missing, rather than failing the plugin.

## Database

Left4Hub owns exactly one table:

```sql
CREATE TABLE joined_uuids (uuid UUID PRIMARY KEY)
```

Migrating it from the MariaDB dump means converting its `BINARY(16)` column the
same way `discord_users` needs converting; see the Left4Chat README.

It no longer touches ProCosmetics' tables. Under 2.0.3 every player was one row
with a JSON `data` column, so `/givecosmetic` could read it, add to a field and
write it back. 2.0.6 replaced that with `<prefix>_users`, `_cosmetics`,
`_gadget_ammo` and `_treasure_chests`, joined on an internal `SERIAL` id rather
than the UUID — there is no document left to edit. Grants now go through the
ProCosmetics API, which owns that schema.

### ProCosmetics needs a JDBC driver

ProCosmetics ships HikariCP but no driver, and asks HikariCP for
`org.postgresql.Driver` by name, so `storage.type: POSTGRESQL` fails at startup
with *"Failed to load driver class"* out of the box. The fix is one entry in
**its** `plugin.yml`, inside the jar:

```yaml
libraries:
  - org.postgresql:postgresql:42.7.13
```

Paper downloads that into `<server>/libraries` and puts it on ProCosmetics'
classpath. **Reapply it after every ProCosmetics update.**

## Changes from the old version

1. **AWS SDK v2.** v1 reached end of support in December 2025 and receives no
   further security fixes. Polling also switched to long polling: the old client
   used the default wait time of zero, so every poll was a billed empty round
   trip five times a second.

2. **A donation that fails to parse is no longer deleted.** The old code deleted
   every message it received whether or not handling succeeded, so a malformed
   event silently lost the purchase.

3. **`/givecosmetic` goes through the ProCosmetics API.** It used to edit
   ProCosmetics' table itself and then relay `pc give` to every server so their
   in-memory copy caught up. Against 2.0.6 that is both impossible and unsafe:
   the JSON column it edited is gone, and `pc add` writes to the shared
   database, so relaying it to four servers would grant the amount four times.
   `cosmetics.servers` is gone from the config, and `cosmetics.tiers` now holds
   ProCosmetics' own treasure-chest keys — `common`, `rare`, `legendary`, where
   the old names were `normal`, `mythical`, `legendary`.

   The command also no longer scans the player-data directory. It iterated
   `getOfflinePlayers()` — some fifteen hundred entries — on the main thread,
   comparing names, and called `getName()` without a null check, so one entry
   with no cached name threw and the command silently did nothing.

4. **The punishment relay reads the punishment, not the sentence.** It decided
   whether to poke the bot by reading `message.split(" ")[1]` — the second word
   of the broadcast text. A broadcast shorter than two words threw out of a
   LiteBans callback, any second word merely containing "ban" or "mute" caused a
   needless resync, and unbans never triggered one. Both signals now come from
   `Entry#getType()`.

5. **First join is one statement.** It used to read the row and then insert if
   missing, so two servers seeing the same player at once could both announce
   them.

6. **Hotbar items work in any language.** Right-clicking them was gated on the
   open inventory being titled `"crafting"`, which is the English name of the
   vanilla player inventory and something else in every other locale.

7. **Announcements rotate properly.** The old plugin ran one repeating task per
   message, each on a 90-minute period staggered by 30 minutes, which is a
   fragile way of writing "rotate every 30 minutes".

8. **Weather is only forced clear one way.** `WeatherChangeEvent` was cancelled
   unconditionally, which would also have prevented rain ever *stopping* had it
   somehow started.

9. **Lobby protections are switches**, not unconditional cancels, and the
    plugin no longer creates an unused `InventoryType.PLAYER` inventory on every
    join.

### API migration

| Old | New |
|---|---|
| `plugin.yml` + `CommandExecutor` | `paper-plugin.yml` + Brigadier `BasicCommand` |
| `net.md_5.bungee.api.ChatColor` | Adventure `Component` |
| `ItemMeta#setDisplayName(String)` | `ItemMeta#displayName(Component)` |
| `org.json` | Gson (provided by Paper) |
| Jedis 3.1.0-m3, `new Jedis(host)` per call | Jedis 8, pooled `RedisClient` |
| MariaDB Connector/J 2.7.3 + commons-dbcp2 | pgjdbc 42.7 + HikariCP |
| `com.amazonaws:amazon-sqs-java-messaging-lib` 1.0.8 | `software.amazon.awssdk:sqs` 2.52 |
| direct SQL against ProCosmetics' table | `se.filledev.procosmetics.api` |
| Maven, `maven-assembly-plugin` | Gradle 9, `com.gradleup.shadow` |

### Removed

- `UUIDFetcher` — an unused Mojang API scraper that parsed JSON by counting
  characters.
- The `remote` / `ssh` config blocks and the commented-out WordPress and phpBB
  integration.
- `AsyncKeepAlive`, `AsyncLoginReward`, `AsyncUpdateSubscriptions` — the three
  `.java.unused` files.

The shaded jar reports duplicate `META-INF/LICENSE` and `NOTICE` entries at build
time. That is expected: the Apache-2.0 dependencies each ship one and they are
kept rather than stripped, because the licence requires it.
