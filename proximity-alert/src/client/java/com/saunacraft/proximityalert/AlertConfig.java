package com.saunacraft.proximityalert;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

final class AlertConfig {
    private static final String FILE_NAME = "proximity-alert.properties";
    private static final int DEFAULT_RADIUS = 100;

    private final Path path;
    private final Set<String> whitelist = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private int radiusBlocks = DEFAULT_RADIUS;
    private long snoozedUntilEpochMs = 0L;

    AlertConfig() {
        this.path = FabricLoader.getInstance().getConfigDir().resolve(FILE_NAME);
        load();
    }

    synchronized void load() {
        whitelist.clear();
        radiusBlocks = DEFAULT_RADIUS;
        snoozedUntilEpochMs = 0L;

        if (!Files.exists(path)) {
            save();
            return;
        }

        Properties properties = new Properties();
        try (InputStream in = Files.newInputStream(path)) {
            properties.load(in);
        } catch (IOException e) {
            ProximityAlertClient.LOGGER.warn("Could not read {}", path, e);
            return;
        }

        try {
            radiusBlocks = Math.max(1, Integer.parseInt(properties.getProperty("radius", "100").trim()));
        } catch (NumberFormatException ignored) {
            radiusBlocks = DEFAULT_RADIUS;
        }

        try {
            snoozedUntilEpochMs = Math.max(0L, Long.parseLong(properties.getProperty("snoozedUntilEpochMs", "0").trim()));
        } catch (NumberFormatException ignored) {
            snoozedUntilEpochMs = 0L;
        }

        String trusted = properties.getProperty("whitelist", "");
        for (String name : trusted.split(",")) {
            String normalized = normalize(name);
            if (!normalized.isEmpty()) {
                whitelist.add(normalized);
            }
        }
    }

    synchronized void save() {
        Properties properties = new Properties();
        properties.setProperty("radius", Integer.toString(radiusBlocks));
        properties.setProperty("snoozedUntilEpochMs", Long.toString(snoozedUntilEpochMs));
        properties.setProperty("whitelist", String.join(",", whitelist));

        try {
            Files.createDirectories(path.getParent());
            try (OutputStream out = Files.newOutputStream(path)) {
                properties.store(out, "Proximity Alert - Minecraft Fabric 26.1.2");
            }
        } catch (IOException e) {
            ProximityAlertClient.LOGGER.warn("Could not save {}", path, e);
        }
    }

    synchronized boolean addTrusted(String playerName) {
        boolean changed = whitelist.add(normalize(playerName));
        if (changed) save();
        return changed;
    }

    synchronized boolean removeTrusted(String playerName) {
        boolean changed = whitelist.remove(normalize(playerName));
        if (changed) save();
        return changed;
    }

    synchronized boolean isTrusted(String playerName) {
        return whitelist.contains(normalize(playerName));
    }

    synchronized List<String> trustedPlayers() {
        List<String> result = new ArrayList<>(whitelist);
        Collections.sort(result, String.CASE_INSENSITIVE_ORDER);
        return result;
    }

    synchronized int radiusBlocks() {
        return radiusBlocks;
    }

    synchronized void setRadiusBlocks(int radiusBlocks) {
        this.radiusBlocks = Math.max(1, radiusBlocks);
        save();
    }

    synchronized void snoozeFor(long durationMs) {
        snoozedUntilEpochMs = System.currentTimeMillis() + Math.max(0L, durationMs);
        save();
    }

    synchronized void unsnooze() {
        snoozedUntilEpochMs = 0L;
        save();
    }

    synchronized boolean isSnoozed() {
        if (snoozedUntilEpochMs <= 0L) return false;
        if (System.currentTimeMillis() >= snoozedUntilEpochMs) {
            snoozedUntilEpochMs = 0L;
            save();
            return false;
        }
        return true;
    }

    synchronized long snoozeRemainingMs() {
        return Math.max(0L, snoozedUntilEpochMs - System.currentTimeMillis());
    }

    Path path() {
        return path;
    }

    private static String normalize(String playerName) {
        return playerName == null ? "" : playerName.trim().toLowerCase(Locale.ROOT);
    }
}
