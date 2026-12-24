package dev.mbcombat;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Персональні налаштування гравців (вимкнення плагіна, власна чутливість), зберігаються в players.yml. */
public final class PlayerData {
    private final MbCombat plugin;
    private final File file;
    private final Set<UUID> disabled = new HashSet<>();
    private final Map<UUID, Double> sensitivity = new HashMap<>();
    private Boolean enemyArrow;   // глобальне перевизначення адміном (null = за config.yml)

    public PlayerData(MbCombat plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "players.yml");
        load();
    }

    private void load() {
        if (!file.exists()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        if (yaml.contains("global.enemy-arrow")) enemyArrow = yaml.getBoolean("global.enemy-arrow");
        ConfigurationSection players = yaml.getConfigurationSection("players");
        if (players == null) return;
        for (String key : players.getKeys(false)) {
            UUID id;
            try {
                id = UUID.fromString(key);
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (players.getBoolean(key + ".disabled", false)) {
                disabled.add(id);
            }
            if (players.contains(key + ".sensitivity")) {
                sensitivity.put(id, players.getDouble(key + ".sensitivity"));
            }
        }
    }

    /** Чи показується стрілка напрямку удару ворога: команда адміна має пріоритет над config.yml. */
    public boolean enemyArrow(boolean configDefault) {
        return enemyArrow != null ? enemyArrow : configDefault;
    }

    public void setEnemyArrow(boolean value) {
        enemyArrow = value;
        save();
    }

    public boolean isDisabled(UUID id) {
        return disabled.contains(id);
    }

    public void setDisabled(UUID id, boolean value) {
        if (value) {
            disabled.add(id);
        } else {
            disabled.remove(id);
        }
        save();
    }

    /** Власна чутливість гравця або null, якщо використовується стандартна. */
    public Double sensitivity(UUID id) {
        return sensitivity.get(id);
    }

    public void setSensitivity(UUID id, Double value) {
        if (value == null) {
            sensitivity.remove(id);
        } else {
            sensitivity.put(id, value);
        }
        save();
    }

    public synchronized void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        if (enemyArrow != null) yaml.set("global.enemy-arrow", enemyArrow);
        Set<UUID> ids = new HashSet<>(disabled);
        ids.addAll(sensitivity.keySet());
        for (UUID id : ids) {
            String base = "players." + id;
            if (disabled.contains(id)) {
                yaml.set(base + ".disabled", true);
            }
            Double value = sensitivity.get(id);
            if (value != null) {
                yaml.set(base + ".sensitivity", value);
            }
        }
        try {
            plugin.getDataFolder().mkdirs();
            yaml.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Не вдалося зберегти players.yml: " + ex.getMessage());
        }
    }
}
