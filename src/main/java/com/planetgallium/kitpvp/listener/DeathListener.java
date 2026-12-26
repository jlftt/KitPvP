package com.planetgallium.kitpvp.listener;

import com.cryptomorin.xseries.XSound;
import com.cryptomorin.xseries.messages.Titles;
import com.planetgallium.kitpvp.util.*;
import org.bukkit.Effect;
import org.bukkit.Material;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;

import com.planetgallium.kitpvp.Game;
import com.planetgallium.kitpvp.game.Arena;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class DeathListener implements Listener {

	private final Game plugin;
	private final Arena arena;
	private final Resources resources;
	private final Resource config;
	private final Map<String, RepeatedKills> repeatedKills = new HashMap<>();
	
	public DeathListener(Game plugin) {
		this.plugin = plugin;
		this.arena = plugin.getArena();
		this.resources = plugin.getResources();
		this.config = resources.getConfig();
	}

	@EventHandler
	public void onDeath(PlayerDeathEvent e) {
		// investigate possible memory leak when FancyDeath is enabled
		if (Toolkit.inArena(e.getEntity())) {

			Player victim = e.getEntity();
			e.setDeathMessage("");

			if (config.getBoolean("Arena.PreventDeathDrops")) {
				e.getDrops().clear();
			}

			if (arena.getStats().isExperienceBarUsed()) {
				e.setDroppedExp(0); // the bar holds their KitPvP level, not vanilla experience to drop
			}

			CacheManager.getPotionSwitcherUsers().remove(victim.getName());

			// Credit the kill and record the death before respawnPlayer, which clears the victim's hit cache
			// and pushes their stats to the database
			setDeathMessage(victim);

			arena.getStats().addToStat("deaths", victim.getName(), 1);
			arena.getStats().removeExperience(victim.getName(),
					resources.getLevels().getInt("Levels.Options.Experience-Taken-On-Death"));

			respawnPlayer(victim);

			if (config.getBoolean("Arena.DeathParticles")) {
				victim.getWorld().playEffect(victim.getLocation().add(0.0D, 1.0D, 0.0D), Effect.STEP_SOUND, Material.REDSTONE_BLOCK);
			}

			Toolkit.runCommands(victim, config.getStringList("Death.Commands"), "%victim%", victim.getName());

			broadcast(victim.getWorld(),
					config.fetchString("Death.Sound.Sound"),
					config.getInt("Death.Sound.Pitch"));
		}

	}

	/**
	 * The respawn itself puts the player on an arena spawn, rather than a teleport a tick after it, and the
	 * arena items come only once they are alive again. Both used to happen while the player was still dead
	 * (a tick after the death), then again after the respawn: a dead player moved around could come back
	 * where they died, as after a death by their own TNT.
	 */
	@EventHandler(priority = EventPriority.HIGHEST)
	public void onRespawn(PlayerRespawnEvent e) {
		Player p = e.getPlayer();
		if (!Toolkit.inArena(p) || config.getBoolean("Arena.FancyDeath")) {
			return;
		}

		String arenaName = p.getWorld().getName();
		Location spawn = arena.getRandomSpawnLocation(arenaName);
		if (spawn != null) {
			e.setRespawnLocation(spawn);
		}

		new BukkitRunnable() {
			@Override
			public void run() {
				if (!p.isOnline() || p.isDead()) {
					return;
				}
				doClearInventoryOnRespawnIfEnabled(p);
				arena.addPlayer(p, false, config.getBoolean("Arena.GiveItemsOnRespawn"));
				if (spawn == null) {
					arena.toSpawn(p, arenaName); // says the arena has no spawn
				}
				Toolkit.runCommands(p, config.getStringList("Respawn.Commands"), "none", "none");
			}
		}.runTaskLater(plugin, 1L);
	}

	private void respawnPlayer(Player victim) {
		if (!victim.isOnline()) {
			return;
		}

		if (config.getBoolean("Arena.FancyDeath")) {
			Location deathLocation = victim.getLocation();

			new BukkitRunnable() {
				@Override
				public void run() {
					victim.spigot().respawn();
					victim.teleport(deathLocation);
					victim.setGameMode(GameMode.SPECTATOR);
				}
			}.runTaskLater(plugin, 1L);

			arena.removePlayer(victim);
			
			new BukkitRunnable() {
				int time = config.getInt("Death.Title.Time");

				@Override
				public void run() {
					if (!victim.isOnline()) {
						cancel(); // left during the countdown: nobody to respawn
						return;
					}

					if (time != 0) {
						Titles.sendTitle(victim, 0, 21, 0,
								config.fetchString("Death.Title.Title"),
								config.fetchString("Death.Title.Subtitle")
										.replace("%seconds%", String.valueOf(time)));
						Toolkit.playSoundToPlayer(victim, "UI_BUTTON_CLICK", 1);
						time--;
					} else {
						doClearInventoryOnRespawnIfEnabled(victim);

						arena.addPlayer(victim, true, config.getBoolean("Arena.GiveItemsOnRespawn"));

						victim.sendMessage(config.fetchString("Death.Title.Message"));
						victim.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, 30, 0));
						Toolkit.playSoundToPlayer(victim, "ENTITY_EXPERIENCE_ORB_PICKUP", 1);

						Toolkit.runCommands(victim, config.getStringList("Respawn.Commands"), "none", "none");

						cancel();
					}
				}
			}.runTaskTimer(plugin, 0L, 20L);

		} else {
			// The rest happens once they respawn (onRespawn)
			arena.removePlayer(victim);
			doClearInventoryOnRespawnIfEnabled(victim);
		}
	}

	private void doClearInventoryOnRespawnIfEnabled(Player victim) {
		if (config.getBoolean("Arena.ClearInventoryOnRespawn")) {
			victim.getInventory().clear();
			victim.getInventory().setArmorContents(null);
			victim.setItemOnCursor(null);
			victim.getOpenInventory().getTopInventory().clear();
		}
	}

	private void setDeathMessage(Player victim) {
		if (victim.getLastDamageCause() == null) {
			broadcast(victim.getWorld(), getDeathMessage(victim, null, "Unknown"));
			return;
		}

		DamageCause cause = victim.getLastDamageCause().getCause();

		if (cause == DamageCause.PROJECTILE && getShooter(victim.getLastDamageCause()) instanceof Player) {
			Player killer = (Player) getShooter(victim.getLastDamageCause());

			broadcast(victim.getWorld(), getDeathMessage(victim, killer, "Shot"));
			creditWithKill(victim, killer);

//		} else if (cause == DamageCause.ENTITY_ATTACK) {
//
//			broadcast(victim.getWorld(), config.fetchString("Death.Messages.Player").replace("%victim%", victim.getName()).replace("%killer%", victim.getKiller().getName()));
//			creditWithKill(victim, victim.getKiller());

		} else if (victim.getKiller() != null) {
			Player killer = victim.getKiller();

			broadcast(victim.getWorld(), getDeathMessage(victim, killer, "Player"));
			creditWithKill(victim, killer);

		} else if (arena.getRecentAttacker(victim.getName()) != null) {
			String killerName = arena.getRecentAttacker(victim.getName());
			Player killer = Toolkit.getPlayer(victim.getWorld(), killerName);

			broadcast(victim.getWorld(), getDeathMessage(victim, killer, "Player"));
			creditWithKill(victim, killer);

		} else if ((cause == DamageCause.BLOCK_EXPLOSION || cause == DamageCause.ENTITY_EXPLOSION) &&
				getExplodedEntity(victim.getLastDamageCause()) != null &&
				getExplodedEntity(victim.getLastDamageCause()).getType() == EntityType.PRIMED_TNT) {
			String bomberName = getExplodedEntity(victim.getLastDamageCause()).getCustomName();
			Player killer = Toolkit.getPlayer(victim.getWorld(), bomberName);

			broadcast(victim.getWorld(), getDeathMessage(victim, killer, "Player"));
			creditWithKill(victim, killer);

		} else if (cause == DamageCause.VOID) {
			broadcast(victim.getWorld(), getDeathMessage(victim, null, "Void"));

		} else if (cause == DamageCause.FALL) {
			broadcast(victim.getWorld(), getDeathMessage(victim, null, "Fall"));

		} else if (cause == DamageCause.FIRE || cause == DamageCause.FIRE_TICK || cause == DamageCause.LAVA) {
			broadcast(victim.getWorld(), getDeathMessage(victim, null, "Fire"));

		} else if (cause == DamageCause.BLOCK_EXPLOSION || cause == DamageCause.ENTITY_EXPLOSION) {
			broadcast(victim.getWorld(), getDeathMessage(victim, null, "Explosion"));

		} else {
			broadcast(victim.getWorld(), getDeathMessage(victim, null, "Unknown"));

		}
	}

	// null when the projectile was fired by a dispenser or the damage did not come from a projectile
	private Entity getShooter(EntityDamageEvent e) {
		if (e instanceof EntityDamageByEntityEvent) {
			Entity damager = ((EntityDamageByEntityEvent) e).getDamager();
			if (damager instanceof Projectile && ((Projectile) damager).getShooter() instanceof Entity) {
				return (Entity) ((Projectile) damager).getShooter();
			}
		}
		return null;
	}

	// null for block explosions (beds, respawn anchors), which are not caused by an entity
	private Entity getExplodedEntity(EntityDamageEvent e) {
		if (e instanceof EntityDamageByEntityEvent) {
			return ((EntityDamageByEntityEvent) e).getDamager();
		}
		return null;
	}

	private void creditWithKill(Player victim, Player killer) {
		if (victim != null && killer != null) {
			if (!victim.getName().equals(killer.getName())) {
				arena.getStats().addToStat("kills", killer.getName(), 1);
				rewardKill(killer, victim);

				List<String> killCommands = config.getStringList("Kill.Commands");
				killCommands = Toolkit.replaceInList(killCommands, "%victim%", victim.getName());
				Toolkit.runCommands(killer, killCommands, "%killer%", killer.getName());

				if (resources.getScoreboard().getBoolean("Scoreboard.General.Enabled")) {
					new BukkitRunnable() {
						@Override
						public void run() {
							arena.updateScoreboards(killer, false);
						}
					}.runTaskLater(plugin, 20L);
				}
			}
		}
	}

	/** The killstreak, and everything a kill is worth in level experience: the kill, the streak and the bounty. */
	private void rewardKill(Player killer, Player victim) {
		int streak = arena.getKillStreaks().addKill(killer);
		boolean repeated = isRepeatedKill(killer, victim);

		if (!repeated) {
			int killExperience = arena.getStats().addExperience(killer,
					resources.getLevels().getInt("Levels.Options.Experience-Given-On-Kill"));
			sendExperienceMessage(killer, "Messages.Experience.Kill", killExperience, victim, streak);

			int streakExperience = arena.getStats().addExperience(killer,
					arena.getKillStreaks().getExperienceReward(streak));
			sendExperienceMessage(killer, "Messages.Experience.Killstreak", streakExperience, victim, streak);
		} else if (arena.getStats().isLevelsEnabled()) {
			killer.sendMessage(resources.getMessages().fetchString("Messages.Experience.Repeated")
					.replace("%victim%", victim.getName()));
		}

		if (arena.getBounties().complete(killer, victim) && !repeated) {
			int bountyExperience = arena.getStats().addExperience(killer, config.getInt("Bounty.Experience"));
			sendExperienceMessage(killer, "Messages.Experience.Bounty", bountyExperience, victim, streak);
		}
	}

	private void sendExperienceMessage(Player killer, String path, int experience, Player victim, int streak) {
		String message = resources.getMessages().fetchString(path);
		if (experience > 0 && !message.isEmpty()) {
			killer.sendMessage(message.replace("%experience%", String.valueOf(experience))
					.replace("%victim%", victim.getName())
					.replace("%streak%", String.valueOf(streak)));
		}
	}

	/** Killing the same player over and over earns nothing past a number of kills, until some time has passed. */
	private boolean isRepeatedKill(Player killer, Player victim) {
		int maximumKills = resources.getLevels().getInt("Levels.Options.Same-Victim.Maximum-Kills");
		if (maximumKills <= 0) {
			return false;
		}

		long now = System.currentTimeMillis();
		long duration = resources.getLevels().getInt("Levels.Options.Same-Victim.Minutes") * 60_000L;
		repeatedKills.values().removeIf(kills -> now - kills.since >= duration);

		RepeatedKills kills = repeatedKills.computeIfAbsent(killer.getUniqueId() + ">" + victim.getUniqueId(),
				key -> new RepeatedKills(now));
		kills.count++;
		return kills.count > maximumKills;
	}

	private static class RepeatedKills {
		private final long since;
		private int count;

		private RepeatedKills(long since) {
			this.since = since;
		}
	}

	private String getDeathMessage(Player victim, Player killer, String type) {
		String deathMessage = config.fetchString("Death.Messages." + type);

		if (victim != null && killer != null) {
			if (victim.getName().equals(killer.getName())) {
				deathMessage = config.fetchString("Death.Messages.Suicide");
			}
		}

		if (killer != null) {
			deathMessage = deathMessage.replace("%killer%", killer.getName())
					.replace("%killer_health%", String.valueOf(Toolkit.round(killer.getHealth(), 2)));
		} else if (deathMessage.contains("%killer%")) {
			// The killer is no longer here to be named (left the server or the world). Void, Fall, Fire and
			// Explosion name nobody and keep their own message.
			deathMessage = config.fetchString("Death.Messages.Unknown");
		}

		if (victim != null) {
			deathMessage = deathMessage.replace("%victim%", victim.getName());
		}

		return deathMessage;
	}

	private void broadcast(World world, String message) {
		if (config.getBoolean("Death.Messages.Enabled")) {
			for (Player all : world.getPlayers()) {
				all.sendMessage(Toolkit.translate(message));
			}
		}
	}

	private void broadcast(World world, String soundName, int pitch) {
		if (config.getBoolean("Death.Sound.Enabled")) {
			for (Player all : world.getPlayers()) {
				Toolkit.playSoundToPlayer(all, soundName, pitch);
			}
		}
	}

}
