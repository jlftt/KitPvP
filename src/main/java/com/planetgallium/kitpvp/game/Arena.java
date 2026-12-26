package com.planetgallium.kitpvp.game;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

import com.planetgallium.kitpvp.util.*;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scoreboard.Scoreboard;

import com.planetgallium.kitpvp.Game;

public class Arena {

	private final Game plugin;

	private final Resources resources;
	private final Resource config;

	private final Map<String, String> hitCache;
	private final Map<String, Long> hitTimes;

	private final Utilities utilities;
	private final Leaderboards leaderboards;
	private final Stats stats;
	private final Kits kits;
	private final Abilities abilities;
	private final KillStreaks killstreaks;
	private final Bounties bounties;
	private final Cooldowns cooldowns;
	private final Menus menus;

	public Arena(Game plugin, Resources resources) {
		this.plugin = plugin;

		this.resources = resources;
		this.config = resources.getConfig();

		this.hitCache = new HashMap<>();
		this.hitTimes = new HashMap<>();

		this.utilities = new Utilities(plugin, this);
		this.leaderboards = new Leaderboards(plugin);
		this.stats = new Stats(plugin, this);
		this.kits = new Kits(plugin, this);
		this.abilities = new Abilities(plugin);
		this.killstreaks = new KillStreaks(resources);
		this.bounties = new Bounties(plugin, this);
		this.cooldowns = new Cooldowns(plugin, this);
		this.menus = new Menus(resources);
	}
	
	// Game mode applied when a player joins or respawns in the arena (Arena.GameModeOnSpawn, SURVIVAL by default)
	public GameMode getSpawnGameMode() {
		if (config.contains("Arena.GameModeOnSpawn")) {
			try {
				return GameMode.valueOf(config.fetchString("Arena.GameModeOnSpawn").trim().toUpperCase());
			} catch (IllegalArgumentException ignored) {}
		}
		return GameMode.SURVIVAL;
	}

	public void addPlayer(Player p, boolean toSpawn, boolean giveItems) {
		cooldowns.clearPlayerAbilityCooldowns(p.getName());

		kits.resetPlayerKit(p.getName());

		if (config.getBoolean("Arena.ResetKillStreakOnLeave")) {
			killstreaks.setStreak(p, 0);
		}
		
		if (config.getBoolean("Arena.ClearPotionEffectsOnJoin")) {
			for (PotionEffect effect : p.getActivePotionEffects()) {
				p.removePotionEffect(effect.getType());
			}
		}
		
		if (p.getFireTicks() > 0) {
			p.setFireTicks(0);
		}

		p.setGameMode(getSpawnGameMode());

		if (config.getBoolean("Arena.ResetMaxHealthOnDeath")) {
			Toolkit.setMaxHealth(p, 20);
		}

		// Also on join: someone who left the fight almost dead came back to the spawn almost dead
		if (!p.isDead()) {
			p.setHealth(Toolkit.getMaxHealth(p));
		}
		
		p.setExp(0f);
		stats.updateExperienceBar(p);
		p.setFoodLevel(20);

		if (giveItems) {
			giveArenaItems(p);
		}

		if (toSpawn) {
			toSpawn(p, p.getWorld().getName());
		}

		if (resources.getScoreboard().getBoolean("Scoreboard.General.Enabled")) {
			updateScoreboards(p, false);
		}
	}
	
	public void removePlayer(Player p) {
		CacheManager.getPlayerAbilityCooldowns(p.getName()).clear();
		CacheManager.getPotionSwitcherUsers().remove(p.getName());

		for (PotionEffect effect : p.getActivePotionEffects()) {
			p.removePotionEffect(effect.getType());
		}
		
		kits.resetPlayerKit(p.getName());

		if (config.getBoolean("Arena.ResetKillStreakOnLeave")) {
			getKillStreaks().resetStreak(p);
		}
		
		p.setExp(0f);
		if (stats.isExperienceBarUsed()) {
			p.setLevel(0); // shows the KitPvP level only while in the arena
		}
		p.setFoodLevel(20);

		if (resources.getScoreboard().getBoolean("Scoreboard.General.Enabled")) {
			updateScoreboards(p, true);
		}

		stats.pushCachedStatsToDatabase(p.getName(), false); // cached stats are pushed to database on death
		hitCache.remove(p.getName());
		hitTimes.remove(p.getName());
	}
	
	public void deletePlayer(Player p) {
		if (config.getBoolean("Arena.ClearInventoryOnLeave")) {
			p.getInventory().clear();
			p.getInventory().setArmorContents(null);
		}

		CacheManager.removePlayerAbilityCooldowns(p.getName());
		CacheManager.getPotionSwitcherUsers().remove(p.getName());
		kits.resetPlayerKit(p.getName());
		hitCache.remove(p.getName());
		hitTimes.remove(p.getName());
		stats.pushCachedStatsToDatabase(p.getName(), true);
	}
	
	public void giveArenaItems(Player p) {
		ConfigurationSection items = config.getConfigurationSection("Items");
		if (items == null) return;

		for (String identifier : items.getKeys(false)) {
			String itemPath = "Items." + identifier;

			if (config.getBoolean(itemPath + ".Enabled")) {
				ItemStack item = Toolkit.safeItemStack(config.fetchString(itemPath + ".Material"));
				ItemMeta meta = item.getItemMeta();

				meta.setDisplayName(config.fetchString(itemPath + ".Name"));
				meta.setLore(config.getStringList(itemPath + ".Lore"));

				item.setItemMeta(meta);

				p.getInventory().setItem(config.getInt(itemPath + ".Slot"), item);
			}
		}
	}

	/** One of the arena's spawns, at random; null when the arena is missing or has none. */
	public Location getRandomSpawnLocation(String arenaName) {
		String spawn = generateRandomArenaSpawn(arenaName);
		return spawn == null ? null : Toolkit.getLocationFromResource(config, "Arenas." + arenaName + "." + spawn);
	}

	public void toSpawn(Player p, String arenaName) {
		Location spawn = getRandomSpawnLocation(arenaName);
		if (spawn != null) {
			p.teleport(spawn);
		} else {
			p.sendMessage(resources.getMessages().fetchString("Messages.Error.Arena")
					.replace("%arena%", arenaName));
		}
	}
	
	public void updateScoreboards(Player p, boolean hide) {
		Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
		String scoreboardTitle = utilities.addPlaceholdersIfPossible(p,
				resources.getScoreboard().fetchString("Scoreboard.General.Title"));
		Infoboard scoreboard = new Infoboard(board, scoreboardTitle);
		
		if (!hide) {
			for (String line : resources.getScoreboard().getStringList("Scoreboard.Lines")) {
				scoreboard.add(utilities.addPlaceholdersIfPossible(p, line));
			}
		} else {
			scoreboard.hide();
		}

		scoreboard.update(p);
	}

	private String generateRandomArenaSpawn(String arenaName) {
		// null when the arena is missing or has no spawn left (an empty arena used to throw on nextInt(0))
		ConfigurationSection section = config.getConfigurationSection("Arenas." + arenaName);
		if (section == null) return null;
		List<String> spawnKeys = new ArrayList<>(section.getKeys(false));
		if (spawnKeys.isEmpty()) return null;

		return spawnKeys.get(ThreadLocalRandom.current().nextInt(spawnKeys.size()));
	}


	/** Remembers who last hit a player, for a death the game itself credits to nobody. */
	public void recordHit(String victimName, String attackerName) {
		hitCache.put(victimName, attackerName);
		hitTimes.put(victimName, System.currentTimeMillis());
	}

	/**
	 * Who last hit this player, while that hit still earns the kill: within Combat.KillCreditSeconds,
	 * or however long ago when that is 0 or less. Null otherwise.
	 */
	public String getRecentAttacker(String victimName) {
		String attackerName = hitCache.get(victimName);
		Long hitTime = hitTimes.get(victimName);
		if (attackerName == null || hitTime == null) {
			return attackerName;
		}

		int creditSeconds = config.contains("Combat.KillCreditSeconds") ?
				config.getInt("Combat.KillCreditSeconds") : 15;
		if (creditSeconds > 0 && System.currentTimeMillis() - hitTime > creditSeconds * 1000L) {
			return null;
		}
		return attackerName;
	}

	public Stats getStats() { return stats; }

	public Utilities getUtilities() { return utilities; }

	public Leaderboards getLeaderboards() { return leaderboards; }
	
	public Kits getKits() { return kits; }

	public Abilities getAbilities() { return abilities; }
	
	public KillStreaks getKillStreaks() { return killstreaks; }
	
	public Bounties getBounties() { return bounties; }

	public Cooldowns getCooldowns() { return cooldowns; }

	public Menus getMenus() { return menus; }
	
}
