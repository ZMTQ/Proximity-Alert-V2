package com.saunacraft.proximityalert;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class ProximityAlertClient implements ClientModInitializer {
    public static final String MOD_ID = "proximity_alert";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    // Scan frequently enough for the close-range alarm to become genuinely urgent.
    private static final int SCAN_INTERVAL_TICKS = 2;
    private static final int RESET_BUFFER_BLOCKS = 5;

    private final AlertConfig config = new AlertConfig();
    private final Set<UUID> playersAlreadyInside = new HashSet<>();
    private final Map<UUID, Long> lastWarningTimes = new HashMap<>();
    private int tickCounter = 0;

    @Override
    public void onInitializeClient() {
        registerCommands();
        ClientTickEvents.END_CLIENT_TICK.register(this::onEndClientTick);
        LOGGER.info("Proximity Alert initialized. Config: {}", config.path());
    }

    private void onEndClientTick(Minecraft client) {
        if (client.player == null || client.level == null) {
            playersAlreadyInside.clear();
            lastWarningTimes.clear();
            return;
        }

        tickCounter++;
        if (tickCounter < SCAN_INTERVAL_TICKS) return;
        tickCounter = 0;

        int radius = config.radiusBlocks();
        double enterDistanceSq = (double) radius * radius;
        double resetRadius = radius + RESET_BUFFER_BLOCKS;
        double resetDistanceSq = resetRadius * resetRadius;
        boolean snoozed = config.isSnoozed();

        Set<UUID> currentlyRelevant = new HashSet<>();

        for (var other : client.level.players()) {
            if (other == client.player) continue;

            String name = other.getName().getString();
            UUID uuid = other.getUUID();

            if (config.isTrusted(name)) {
                playersAlreadyInside.remove(uuid);
                lastWarningTimes.remove(uuid);
                continue;
            }

            double distanceSq = client.player.distanceToSqr(other);

            if (distanceSq <= enterDistanceSq) {
                currentlyRelevant.add(uuid);
                double distance = Math.sqrt(distanceSq);

                // Chat notification happens only once per approach.
                if (playersAlreadyInside.add(uuid) && !snoozed) {
                    alert(client, name, distance);
                }

                // Audible warning continues while the untrusted player remains nearby,
                // getting faster and higher-pitched as the distance closes.
                if (!snoozed) {
                    proximityWarning(client, uuid, distance);
                }
            } else if (distanceSq > resetDistanceSq) {
                playersAlreadyInside.remove(uuid);
                lastWarningTimes.remove(uuid);
            } else if (playersAlreadyInside.contains(uuid)) {
                currentlyRelevant.add(uuid);
            }
        }

        playersAlreadyInside.removeIf(uuid -> !currentlyRelevant.contains(uuid));
        lastWarningTimes.keySet().removeIf(uuid -> !currentlyRelevant.contains(uuid));
    }

    private void alert(Minecraft client, String playerName, double distance) {
        client.player.sendSystemMessage(
                Component.literal(String.format(Locale.ROOT,
                        "[Proximity Alert] %s entered range (%.0f blocks)", playerName, distance))
        );
    }

    private void proximityWarning(Minecraft client, UUID uuid, double distance) {
        long now = System.currentTimeMillis();

        /*
         * Absolute-distance bands are intentional. Some servers do not send
         * other players to the client until they are much closer than the
         * configured 100-block radius (for example, around 37 blocks). In that
         * situation the alarm still starts at the correct urgency for the
         * player's ACTUAL distance as soon as the client can see them.
         */
        long intervalMs;
        float pitch;

        if (distance > 35.0) {
            intervalMs = 1_600L;
            pitch = 0.70F;
        } else if (distance > 25.0) {
            intervalMs = 1_100L;
            pitch = 0.85F;
        } else if (distance > 15.0) {
            intervalMs = 700L;
            pitch = 1.05F;
        } else if (distance > 8.0) {
            intervalMs = 400L;
            pitch = 1.30F;
        } else if (distance > 4.0) {
            intervalMs = 250L;
            pitch = 1.55F;
        } else {
            intervalMs = 150L;
            pitch = 1.85F;
        }

        long lastWarning = lastWarningTimes.getOrDefault(uuid, 0L);
        if (now - lastWarning < intervalMs) {
            return;
        }

        lastWarningTimes.put(uuid, now);
        client.getSoundManager().play(
                SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, pitch)
        );
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> dispatcher.register(
                ClientCommands.literal("alert")
                        .executes(context -> {
                            send(context.getSource(), "Use /alert status, whitelist, snooze, unsnooze, or radius.");
                            return 1;
                        })
                        .then(ClientCommands.literal("status")
                                .executes(context -> {
                                    String snooze = config.isSnoozed()
                                            ? "snoozed for " + formatDuration(config.snoozeRemainingMs())
                                            : "active";
                                    send(context.getSource(), "Radius: " + config.radiusBlocks() + " blocks; " + snooze
                                            + "; trusted players: " + config.trustedPlayers().size());
                                    return 1;
                                }))
                        .then(ClientCommands.literal("whitelist")
                                .then(ClientCommands.literal("add")
                                        .then(ClientCommands.argument("player", StringArgumentType.word())
                                                .executes(context -> {
                                                    String player = StringArgumentType.getString(context, "player");
                                                    if (config.addTrusted(player)) {
                                                        send(context.getSource(), "Added " + player + " to the trusted-player whitelist.");
                                                    } else {
                                                        send(context.getSource(), player + " is already whitelisted.");
                                                    }
                                                    return 1;
                                                })))
                                .then(ClientCommands.literal("remove")
                                        .then(ClientCommands.argument("player", StringArgumentType.word())
                                                .executes(context -> {
                                                    String player = StringArgumentType.getString(context, "player");
                                                    if (config.removeTrusted(player)) {
                                                        send(context.getSource(), "Removed " + player + " from the trusted-player whitelist.");
                                                    } else {
                                                        send(context.getSource(), player + " was not whitelisted.");
                                                    }
                                                    return 1;
                                                })))
                                .then(ClientCommands.literal("list")
                                        .executes(context -> {
                                            var players = config.trustedPlayers();
                                            send(context.getSource(), players.isEmpty()
                                                    ? "Trusted-player whitelist is empty."
                                                    : "Trusted players: " + String.join(", ", players));
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("snooze")
                                .then(ClientCommands.argument("time", StringArgumentType.word())
                                        .executes(context -> {
                                            String raw = StringArgumentType.getString(context, "time");
                                            long durationMs = parseDuration(raw);
                                            if (durationMs <= 0L) {
                                                send(context.getSource(), "Invalid time. Examples: 30s, 10m, 2h, 1d");
                                                return 0;
                                            }
                                            config.snoozeFor(durationMs);
                                            lastWarningTimes.clear();
                                            send(context.getSource(), "Alerts snoozed for " + formatDuration(durationMs) + ".");
                                            return 1;
                                        })))
                        .then(ClientCommands.literal("unsnooze")
                                .executes(context -> {
                                    config.unsnooze();
                                    playersAlreadyInside.clear();
                                    lastWarningTimes.clear();
                                    send(context.getSource(), "Proximity alerts are active again.");
                                    return 1;
                                }))
                        .then(ClientCommands.literal("radius")
                                .then(ClientCommands.argument("blocks", IntegerArgumentType.integer(1, 512))
                                        .executes(context -> {
                                            int blocks = IntegerArgumentType.getInteger(context, "blocks");
                                            config.setRadiusBlocks(blocks);
                                            playersAlreadyInside.clear();
                                            lastWarningTimes.clear();
                                            send(context.getSource(), "Alert radius set to " + blocks + " blocks.");
                                            return 1;
                                        })))
        ));
    }

    private static void send(FabricClientCommandSource source, String message) {
        source.sendFeedback(Component.literal("[Proximity Alert] " + message));
    }

    private static long parseDuration(String raw) {
        if (raw == null || raw.length() < 2) return -1L;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        char unit = value.charAt(value.length() - 1);
        long multiplier = switch (unit) {
            case 's' -> 1_000L;
            case 'm' -> 60_000L;
            case 'h' -> 3_600_000L;
            case 'd' -> 86_400_000L;
            default -> -1L;
        };
        if (multiplier < 0L) return -1L;

        try {
            long amount = Long.parseLong(value.substring(0, value.length() - 1));
            if (amount <= 0L) return -1L;
            return Math.multiplyExact(amount, multiplier);
        } catch (NumberFormatException | ArithmeticException e) {
            return -1L;
        }
    }

    private static String formatDuration(long durationMs) {
        long seconds = Math.max(1L, durationMs / 1000L);
        if (seconds % 86_400L == 0) return (seconds / 86_400L) + "d";
        if (seconds % 3_600L == 0) return (seconds / 3_600L) + "h";
        if (seconds % 60L == 0) return (seconds / 60L) + "m";
        return seconds + "s";
    }
}
