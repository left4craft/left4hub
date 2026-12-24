package me.sisko.left4hub;

import java.util.Locale;
import java.util.Set;

import com.google.gson.JsonObject;

import litebans.api.Entry;
import litebans.api.Events$Listener;
import me.sisko.left4hub.text.AmpersandColors;

/**
 * Relays LiteBans activity to the Discord bot.
 *
 * <p>Two things go out. Every broadcast LiteBans makes in game is forwarded so
 * the bot can mirror it into a channel, and a ban or mute being added or
 * removed pokes {@code minecraft.punish} so the bot re-syncs its Discord roles.
 *
 * <p>The old listener decided whether to poke by reading
 * {@code message.split(" ")[1]} -- the second word of the broadcast, after the
 * colours had been stripped. A broadcast shorter than two words threw an
 * {@link ArrayIndexOutOfBoundsException} straight out of a LiteBans callback,
 * any second word merely containing "ban" or "mute" caused a needless resync,
 * and an <em>unban</em> never triggered one at all, because LiteBans announces
 * those with a different word order. Both signals now come from
 * {@link Entry#getType()}, which says what happened without guessing.
 *
 * <p>The odd {@code Events$Listener} spelling is deliberate. LiteBans ships its
 * API without an {@code InnerClasses} attribute, so the listener is not a nested
 * type as far as javac is concerned -- it is a top-level class whose name
 * happens to contain a dollar sign, and {@code Events.Listener} does not
 * resolve.
 */
public final class PunishmentBridge extends Events$Listener {

    /** Punishment types the bot mirrors as a Discord role. */
    private static final Set<String> ROLE_AFFECTING = Set.of("ban", "mute", "ipban");

    private final Left4Hub plugin;

    public PunishmentBridge(Left4Hub plugin) {
        this.plugin = plugin;
    }

    @Override
    public void broadcastSent(String message, String type) {
        if (!"broadcast".equals(type)) {
            return;
        }

        // LiteBans hands us section-sign text; the bot wants it plain.
        String plain = AmpersandColors.strip(message.replace('§', '&'));

        JsonObject payload = new JsonObject();
        payload.addProperty("type", "broadcast");
        payload.addProperty("message", plain);

        plugin.redis().publish(plugin.config().keys().broadcastChannel(), payload.toString());
    }

    @Override
    public void entryAdded(Entry entry) {
        pokeIfRoleAffecting(entry);
    }

    @Override
    public void entryRemoved(Entry entry) {
        pokeIfRoleAffecting(entry);
    }

    private void pokeIfRoleAffecting(Entry entry) {
        String type = entry.getType();
        if (type == null || !ROLE_AFFECTING.contains(type.toLowerCase(Locale.ROOT))) {
            return;
        }
        plugin.redis().publish(plugin.config().keys().punishChannel(), "update");
    }
}
