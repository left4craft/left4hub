package me.sisko.left4hub.donation;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.logging.Level;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import me.sisko.left4hub.Left4Hub;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.DeleteMessageRequest;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.ReceiveMessageRequest;

/**
 * Polls the SQS queue a Stripe webhook writes to, and runs whatever commands a
 * purchase carries.
 *
 * <p>Rebuilt on AWS SDK v2. The old code used v1, which reached end of support
 * in December 2025 and receives no further security fixes.
 *
 * <p>Two behavioural fixes came with it. Polling used the default wait time of
 * zero, so every poll was a billed empty round trip five times a second; this
 * uses long polling, which costs one request per twenty seconds and picks
 * messages up sooner. And a message that failed to parse used to be deleted
 * anyway, silently losing the purchase -- now only messages that were actually
 * handled are deleted.
 */
public final class DonationListener implements AutoCloseable {

    private static final int LONG_POLL_SECONDS = 20;

    private final Left4Hub plugin;
    private final SqsClient sqs;
    private final String queueUrl;

    private DonationListener(Left4Hub plugin, SqsClient sqs, String queueUrl) {
        this.plugin = plugin;
        this.sqs = sqs;
        this.queueUrl = queueUrl;
    }

    /**
     * Reads the credentials file and opens the client.
     *
     * @param plugin   the plugin
     * @param confFile the file inside the plugin folder
     * @return the listener
     * @throws IOException if the file is missing or malformed
     */
    public static DonationListener open(Left4Hub plugin, String confFile) throws IOException {
        Path path = plugin.getDataFolder().toPath().resolve(confFile);
        if (!Files.isReadable(path)) {
            throw new IOException(confFile + " is missing from the plugin folder");
        }

        JsonObject config;
        try {
            config = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (Exception e) {
            throw new IOException("could not parse " + confFile, e);
        }

        if (!config.has("aws")) {
            throw new IOException(confFile + " has no 'aws' block");
        }
        JsonObject aws = config.getAsJsonObject("aws");

        SqsClient sqs = SqsClient.builder()
                .region(Region.of(aws.has("region") ? aws.get("region").getAsString() : "us-east-2"))
                .httpClient(UrlConnectionHttpClient.create())
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(
                        aws.get("id").getAsString(),
                        aws.get("secret").getAsString())))
                .endpointOverride(queueEndpoint(aws.get("sqs_url").getAsString()))
                .build();

        return new DonationListener(plugin, sqs, aws.get("sqs_url").getAsString());
    }

    /**
     * Fetches and handles anything waiting on the queue. Blocks for up to
     * {@value #LONG_POLL_SECONDS} seconds; call from an async thread.
     */
    public void poll() {
        List<Message> messages;
        try {
            messages = sqs.receiveMessage(ReceiveMessageRequest.builder()
                    .queueUrl(queueUrl)
                    .maxNumberOfMessages(10)
                    .waitTimeSeconds(LONG_POLL_SECONDS)
                    .build()).messages();
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Could not poll the donation queue", e);
            return;
        }

        for (Message message : messages) {
            boolean handled;
            try {
                handled = handle(JsonParser.parseString(message.body()).getAsJsonObject());
            } catch (Exception e) {
                plugin.getLogger().log(Level.SEVERE,
                        "Could not handle a donation event; leaving it on the queue: "
                                + message.body(), e);
                continue;
            }

            if (!handled) {
                continue;
            }

            try {
                sqs.deleteMessage(DeleteMessageRequest.builder()
                        .queueUrl(queueUrl)
                        .receiptHandle(message.receiptHandle())
                        .build());
            } catch (Exception e) {
                plugin.getLogger().log(Level.WARNING,
                        "Handled a donation but could not delete it from the queue; "
                                + "it will be delivered again", e);
            }
        }
    }

    /**
     * @return whether the message was dealt with and can be deleted
     */
    private boolean handle(JsonObject event) {
        if (event.get("username") == null || event.get("username").isJsonNull()
                || event.get("uuid") == null || event.get("uuid").isJsonNull()) {
            plugin.getLogger().warning("Received a webhook with no commands to execute");
            // Nothing to do with it, and re-delivering will not help.
            return true;
        }

        String username = event.get("username").getAsString();
        boolean liveMode = event.has("livemode") && event.get("livemode").getAsBoolean();

        plugin.runOnMainThread(() -> {
            plugin.announce("&9» &a" + username + " &bjust made a purchase!");
            plugin.announce("&9» &bshop now at &aleft4craft.org/shop!");
        });

        JsonArray commands = JsonParser.parseString(event.get("commands").getAsString())
                .getAsJsonArray();

        for (JsonElement element : commands) {
            String command = element.getAsString();
            if (!liveMode) {
                plugin.getLogger().warning(
                        "Not executing '" + command + "': livemode is false for this event");
                continue;
            }
            plugin.getLogger().info("Running command: " + command);
            plugin.runOnMainThread(() -> plugin.getServer().dispatchCommand(
                    plugin.getServer().getConsoleSender(), command));
        }

        return true;
    }

    /**
     * SQS queue URLs already name their region and account, so the client is
     * pointed straight at the queue's host rather than the regional endpoint.
     */
    private static URI queueEndpoint(String queueUrl) {
        URI uri = URI.create(queueUrl);
        return URI.create(uri.getScheme() + "://" + uri.getAuthority());
    }

    @Override
    public void close() {
        sqs.close();
    }
}
