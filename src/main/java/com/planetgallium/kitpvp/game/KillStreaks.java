package com.planetgallium.kitpvp.game;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import com.cryptomorin.xseries.messages.Titles;
import com.planetgallium.kitpvp.util.*;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

public class KillStreaks implements Listener {

	private final Resources resources;
	private final Resource killConfig;
	private final Map<String, Integer> kills;
	
	public KillStreaks(Resources resources) {
		this.resources = resources;
		this.killConfig = resources.getKillStreaks();
		// Also read by placeholders, which other plugins may request off the server thread
		this.kills = Collections.synchronizedMap(new HashMap<>());
	}
	
	/** Ends the streak of whoever dies in the arena; the killer's one grows in addKill. */
	@EventHandler
	public void onDeath(PlayerDeathEvent e) {
		if (Toolkit.inArena(e.getEntity())) {
			resetStreak(e.getEntity());
		}
	}

	/** Counts one more kill for a player, announces it if it is a step of killstreaks.yml, and returns the streak. */
	public int addKill(Player killer) {
		int streak = getStreak(killer.getName()) + 1;
		kills.put(killer.getName(), streak);
		runStreakCase("KillStreaks", killer);
		return streak;
	}

	/** The level experience killstreaks.yml gives for reaching this streak, 0 for none. */
	public int getExperienceReward(int streak) {
		return killConfig.getInt("KillStreaks." + streak + ".Experience");
	}
	
	@EventHandler
	public void createStreak(PlayerJoinEvent e) {
		kills.putIfAbsent(e.getPlayer().getName(), 0);
	}
	
	@EventHandler
	public void removeStreak(PlayerQuitEvent e) {
		if (resources.getConfig().getBoolean("Arena.ResetKillStreakOnLeave")) {
			kills.remove(e.getPlayer().getName()); // an absent streak reads as 0
		}
	}
	
	public void runStreakCase(String streakType, Player p) {
		String username = p.getName();
		int streakNumber = getStreak(username);
		World world = p.getWorld();

		String pathPrefix = streakType + "." + streakNumber;

		if (killConfig.contains(pathPrefix)) {

			// TITLE
			if (killConfig.contains(pathPrefix + ".Title")) {
				String title = killConfig.fetchString(pathPrefix + ".Title.Title")
						.replace("%player%", username)
						.replace("%streak%", String.valueOf(streakNumber));
				String subtitle = killConfig.fetchString(pathPrefix + ".Title.Subtitle")
						.replace("%player%", username)
						.replace("%streak%", String.valueOf(streakNumber));

				for (Player local : world.getPlayers()) {
					Titles.sendTitle(local, 20, 60, 20, title, subtitle);
				}
			}

			// SOUND
			if (killConfig.contains(pathPrefix + ".Sound")) {
				Sound sound = Toolkit.safeSound(killConfig.fetchString(pathPrefix + ".Sound.Sound"));
				int pitch = killConfig.getInt(pathPrefix + ".Sound.Pitch");

				for (Player local : world.getPlayers()) {
					local.playSound(local.getLocation(), sound, 1, pitch);
				}
			}

			// MESSAGE
			if (killConfig.contains(pathPrefix + ".Message")) {
				String message = killConfig.fetchString(pathPrefix + ".Message.Message")
						.replace("%streak%", String.valueOf(streakNumber))
						.replace("%player%", username);

				for (Player local : world.getPlayers()) {
					local.sendMessage(message);
				}
			}

			// COMMANDS
			if (killConfig.contains(pathPrefix + ".Commands")) {
				Toolkit.runCommands(p, killConfig.getStringList(pathPrefix + ".Commands"),
						"none", "none");
			}

		}
		
	}
	
	public int getStreak(String username) {
		// reading no longer stores a 0 for every name asked (placeholders ask for offline names too)
		return kills.getOrDefault(username, 0);
	}
	
	public void resetStreak(Player p) {
		if (getStreak(p.getName()) > 0) {
			runStreakCase("EndStreaks", p);
			kills.put(p.getName(), 0);
		}
	}

	public void setStreak(Player p, int streak) {
		kills.put(p.getName(), streak);
	}

}
