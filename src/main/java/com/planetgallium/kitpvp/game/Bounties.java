package com.planetgallium.kitpvp.game;

import com.planetgallium.database.TopEntry;
import com.planetgallium.kitpvp.Game;
import com.planetgallium.kitpvp.util.Resource;
import com.planetgallium.kitpvp.util.Resources;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounties are worth level experience. One grows by itself on a player with a long enough killstreak, anyone can
 * add to it with their own experience, and whoever kills the player takes it all. A bounty stays until it is
 * claimed, through deaths without a killer, disconnections and restarts.
 */
public class Bounties {

	private final Game plugin;
	private final Infobase database;
	private final Resource config;
	private final Resource levels;
	private final Resource messages;

	// uuid -> name and amount; also read by placeholders, off the server thread
	private final Map<String, TopEntry> bounties = new ConcurrentHashMap<>();
	private final Object saveLock = new Object();

	public Bounties(Game plugin) {
		this.plugin = plugin;
		this.database = plugin.getDatabase();
		Resources resources = plugin.getResources();
		this.config = resources.getConfig();
		this.levels = resources.getLevels();
		this.messages = resources.getMessages();
		bounties.putAll(database.getBounties());
	}

	// A bounty is paid in experience: without levels there is nothing to pay it with
	public boolean isEnabled() {
		return config.getBoolean("Bounty.Enabled") && levels.getBoolean("Levels.Levels.Enabled");
	}

	public int getBounty(String username) {
		String uuid = database.usernameToUUID(username);
		TopEntry bounty = uuid == null ? null : bounties.get(uuid);
		return bounty == null ? 0 : bounty.getValue();
	}

	/** The highest bounties first. */
	public List<TopEntry> getRankings() {
		List<TopEntry> rankings = new ArrayList<>(bounties.values());
		Collections.sort(rankings);
		return rankings;
	}

	public TopEntry getTopN(int n) { // n = 1 is the highest bounty
		List<TopEntry> rankings = getRankings();
		return n >= 1 && n <= rankings.size() ? rankings.get(n - 1) : new TopEntry("N / A", 0);
	}

	/** Raises the bounty of a player who just got a kill, once their killstreak is long enough. */
	public void growWithStreak(Player p, int streak) {
		int startStreak = Math.max(1, config.getInt("Bounty.Killstreak.Start"));
		if (!isEnabled() || streak < startStreak) {
			return;
		}

		boolean starting = streak == startStreak;
		int before = getBounty(p.getName());
		int room = config.getInt("Bounty.Killstreak.Maximum") - before;
		int added = Math.min(room, config.getInt(starting ? "Bounty.Killstreak.Experience" :
				"Bounty.Killstreak.Experience-Per-Kill"));
		if (added > 0) {
			setBounty(p, before + added);
		}

		int announceEvery = config.getInt("Bounty.Killstreak.Announce-Every-Kills");
		if (starting || (announceEvery > 0 && (streak - startStreak) % announceEvery == 0)) {
			broadcast(messages.fetchString("Messages.Bounty.Killstreak")
					.replace("%player%", p.getName())
					.replace("%streak%", String.valueOf(streak))
					.replace("%bounty%", String.valueOf(before + Math.max(0, added))));
		}
	}

	/** Pays the victim's bounty to their killer. */
	public void claim(Player killer, Player victim) {
		int amount = getBounty(victim.getName());
		if (!isEnabled() || amount <= 0) {
			return;
		}

		setBounty(victim, 0);
		broadcast(messages.fetchString("Messages.Bounty.Claimed")
				.replace("%killer%", killer.getName())
				.replace("%victim%", victim.getName())
				.replace("%bounty%", String.valueOf(amount)));
		plugin.getArena().getStats().addExactExperience(killer, amount);
	}

	/** Adds to a player's bounty with the experience of another one, who was checked to have enough. */
	public void place(Player payer, Player target, int amount) {
		plugin.getArena().getStats().removeExperience(payer.getName(), amount);
		int total = getBounty(target.getName()) + amount;
		setBounty(target, total);
		broadcast(messages.fetchString("Messages.Bounty.Placed")
				.replace("%player%", payer.getName())
				.replace("%target%", target.getName())
				.replace("%amount%", String.valueOf(amount))
				.replace("%bounty%", String.valueOf(total)));
	}

	/** Called on join: a bounty follows its player through a name change. */
	public void updateUsername(Player p) {
		TopEntry bounty = bounties.get(p.getUniqueId().toString());
		if (bounty != null && !bounty.getIdentifier().equals(p.getName())) {
			setBounty(p, bounty.getValue());
		}
	}

	private void setBounty(Player p, int amount) {
		setBounty(p.getUniqueId().toString(), p.getName(), amount);
	}

	public void setBounty(String uuid, String username, int amount) {
		if (amount > 0) {
			bounties.put(uuid, new TopEntry(username, amount));
		} else {
			bounties.remove(uuid);
		}
		Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> save(uuid));
	}

	// Writes the bounty as it is at that moment, one save at a time: two saves in the wrong order end the same
	private void save(String uuid) {
		synchronized (saveLock) {
			TopEntry bounty = bounties.get(uuid);
			if (bounty == null) {
				database.deleteBounty(uuid);
			} else {
				database.setBounty(uuid, bounty.getIdentifier(), bounty.getValue());
			}
		}
	}

	/** On shutdown, in case a save was still waiting for its turn. */
	public void saveAll() {
		synchronized (saveLock) {
			for (String uuid : database.getBounties().keySet()) {
				if (!bounties.containsKey(uuid)) {
					database.deleteBounty(uuid);
				}
			}
			for (Map.Entry<String, TopEntry> bounty : bounties.entrySet()) {
				database.setBounty(bounty.getKey(), bounty.getValue().getIdentifier(), bounty.getValue().getValue());
			}
		}
	}

	private void broadcast(String message) {
		if (message.isEmpty()) return;

		for (Player online : Bukkit.getOnlinePlayers()) {
			online.sendMessage(message);
		}
	}

}
