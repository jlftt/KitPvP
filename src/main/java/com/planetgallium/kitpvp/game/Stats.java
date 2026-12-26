package com.planetgallium.kitpvp.game;

import com.cryptomorin.xseries.XSound;
import com.planetgallium.database.TopEntry;
import com.planetgallium.kitpvp.Game;
import com.planetgallium.kitpvp.api.PlayerLevelUpEvent;
import com.planetgallium.kitpvp.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.List;

public class Stats {

    private final Game plugin;
    private final Infobase database;
    private final Resources resources;
    private final Resource levels;
    private final Leaderboards leaderboards;

    public Stats(Game plugin, Arena arena) {
        this.plugin = plugin;
        this.database = plugin.getDatabase();
        this.resources = plugin.getResources();
        this.levels = plugin.getResources().getLevels();
        this.leaderboards = arena.getLeaderboards();
    }

    public void createPlayer(Player p) {
        CacheManager.getUUIDCache().put(p.getName(), p.getUniqueId().toString());
        database.registerPlayerStats(p);
    }

    private boolean isPlayerRegistered(String username) {
        if (CacheManager.getStatsCache().containsKey(username)) { // try to use cache first to be faster
            return true;
        }
        return database.isPlayerRegistered(username);
    }

    public double getKDRatio(String username) {
        int deaths = getStat("deaths", username);
        if (deaths > 0) {
            return Toolkit.round((double) getStat("kills", username) / deaths, 2);
        }
        return 0.00;
    }

    public void removeExperience(String username, int amount) {
        if (amount > 0 && isLevelsEnabled()) {
            int currentExperience = getStat("experience", username);
            setStat("experience", username, Math.max(0, currentExperience - amount));
            updateExperienceBar(Bukkit.getPlayerExact(username));
        }
    }

    /**
     * Gives experience, times the kp.xpmultiplier of the player, and the levels it is enough for.
     * Returns what they really earned: 0 when levels are disabled or at the maximum level.
     */
    public int addExperience(Player p, int experienceToAdd) {
        return addExactExperience(p, applyPossibleXPMultiplier(p, experienceToAdd));
    }

    /** Same without the multiplier: for experience another player paid, or that was already announced. */
    public int addExactExperience(Player p, int experienceToAdd) {
        String username = p.getName();
        if (experienceToAdd <= 0 || !isLevelsEnabled() || isMaximumLevel(username)) {
            return 0;
        }

        setStat("experience", username, getStat("experience", username) + experienceToAdd);

        // What is left over counts for the next level, and a big reward can be worth several
        int needed = getRegularOrRelativeNeededExperience(username);
        while (needed > 0 && !isMaximumLevel(username) && getStat("experience", username) >= needed) {
            setStat("experience", username, getStat("experience", username) - needed);
            levelUp(p);
            needed = getRegularOrRelativeNeededExperience(username);
        }

        updateExperienceBar(p);
        return experienceToAdd;
    }

    public boolean isLevelsEnabled() {
        return levels.getBoolean("Levels.Levels.Enabled");
    }

    private boolean isMaximumLevel(String username) {
        return getStat("level", username) >= levels.getInt("Levels.Options.Maximum-Level");
    }

    private int applyPossibleXPMultiplier(Player p, int experience) {
        double xpMultiplier = Toolkit.getPermissionAmountDouble(p, "kp.xpmultiplier.", 1.0);
        return (int) (experience * xpMultiplier);
    }

    private void levelUp(Player p) {
        String username = p.getName();
        int newLevel = getStat("level", username) + 1;
        setStat("level", username, newLevel);
        if (isMaximumLevel(username)) {
            setStat("experience", username, 0); // nothing left to fill
        }

        List<String> levelUpCommands = levels.getStringList("Levels.Commands-On-Level-Up");
        Toolkit.runCommands(p, levelUpCommands, "%level%", String.valueOf(newLevel));

        if (levels.contains("Levels.Levels." + newLevel + ".Commands")) {
            List<String> commandsList = levels.getStringList("Levels.Levels." + newLevel + ".Commands");
            Toolkit.runCommands(p, commandsList, "%level%", String.valueOf(newLevel));
        }

        p.sendMessage(resources.getMessages().fetchString("Messages.Other.Level")
                              .replace("%level%", String.valueOf(newLevel)));
        Toolkit.playSoundToPlayer(p, "ENTITY_PLAYER_LEVELUP", 1);

        int announceEvery = levels.getInt("Levels.Options.Announce-Every-Levels");
        if (announceEvery > 0 && newLevel % announceEvery == 0) {
            String announcement = resources.getMessages().fetchString("Messages.Other.LevelAnnounce")
                    .replace("%player%", username)
                    .replace("%level%", String.valueOf(newLevel));
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (!online.equals(p) && !announcement.isEmpty()) {
                    online.sendMessage(announcement);
                }
            }
        }

        Bukkit.getPluginManager().callEvent(new PlayerLevelUpEvent(p, newLevel));
    }

    /** Whether the experience bar of the players in the arena shows their KitPvP level instead of the vanilla one. */
    public boolean isExperienceBarUsed() {
        return isLevelsEnabled() && levels.getBoolean("Levels.Options.Show-In-Experience-Bar");
    }

    public void updateExperienceBar(Player p) {
        if (p == null || !isExperienceBarUsed() || !Toolkit.inArena(p) || !isPlayerRegistered(p.getName())) {
            return;
        }

        int needed = getRegularOrRelativeNeededExperience(p.getName());
        float progress = needed <= 0 || isMaximumLevel(p.getName()) ? 1f :
                (float) getStat("experience", p.getName()) / needed;
        p.setLevel(Math.max(0, getStat("level", p.getName())));
        p.setExp(Math.max(0f, Math.min(1f, progress)));
    }

    public void addToStat(String identifier, String username, int amount) {
        int updatedAmount = getStat(identifier, username) + amount;
        setStat(identifier, username, updatedAmount);
    }

    public void setStat(String identifier, String username, int data) {
        if (!isPlayerRegistered(username)) {
            return;
        }

        getOrCreateStatsCache(username).setData(identifier, data);
        leaderboards.updateRankings(identifier, new TopEntry(username, data));
    }

    public void pushCachedStatsToDatabase(String username, boolean removeFromCacheAfter) {
        PlayerData cachedStats = CacheManager.getStatsCache().get(username);
        if (cachedStats == null) {
            return; // nothing to push if stats cache is empty
        }

        // Copied here, on the server thread: the save runs on another one while the player goes on playing
        PlayerData statsToSave = cachedStats.copy();

        new BukkitRunnable() {
            @Override
            public void run() {
                database.setStatsData(username, statsToSave);
                if (removeFromCacheAfter) {
                    // Unless replaced since: a player who rejoined meanwhile has their stats cached again
                    CacheManager.getStatsCache().remove(username, cachedStats);
                }
            }
        }.runTaskAsynchronously(plugin);
    }

    public int getStat(String identifier, String username) {
        if (!isPlayerRegistered(username)) {
            return -1;
        }

        return getOrCreateStatsCache(username).getData(identifier);
    }

    public PlayerData getOrCreateStatsCache(String username) {
        if (!isPlayerRegistered(username)) {
            return new PlayerData(-1, -1, -1, -1);
        }

        PlayerData cached = CacheManager.getStatsCache().get(username);
        if (cached == null) {
            cached = database.getStatsData(username);
            CacheManager.getStatsCache().put(username, cached);
        }
        return cached;
    }

    public int getRegularOrRelativeNeededExperience(String username) {
        int level = getStat("level", username);

        if (levels.contains("Levels.Levels." + level + ".Experience-To-Level-Up")) {
            return levels.getInt("Levels.Levels." + level + ".Experience-To-Level-Up");
        }
        return levels.getInt("Levels.Options.Experience-To-Level-Up") +
                Math.max(0, level) * levels.getInt("Levels.Options.Experience-Added-Per-Level");
    }

}
