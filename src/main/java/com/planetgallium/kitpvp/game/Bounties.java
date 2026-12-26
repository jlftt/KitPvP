package com.planetgallium.kitpvp.game;

import com.planetgallium.kitpvp.Game;
import com.planetgallium.kitpvp.util.Resource;
import com.planetgallium.kitpvp.util.Toolkit;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Every player with a kit has a bounty: another player to kill, whom the compass in their last hotbar slot points
 * to. Killing them gives level experience and a new bounty. A bounty is kept through the hunter's own deaths.
 */
public class Bounties implements Listener {

	private static final int COMPASS_SLOT = 8;

	private final Arena arena;
	private final Resource config;
	private final Resource messages;
	private final NamespacedKey compassKey;

	// hunter's name -> their target; also read by placeholders, off the server thread
	private final Map<String, Target> targets = new ConcurrentHashMap<>();

	public Bounties(Game plugin, Arena arena) {
		this.arena = arena;
		this.config = plugin.getResources().getConfig();
		this.messages = plugin.getResources().getMessages();
		this.compassKey = new NamespacedKey(plugin, "bounty_compass");
		Bukkit.getScheduler().runTaskTimer(plugin, this::updateAll, 20L, 20L);
	}

	public boolean isEnabled() {
		return config.getBoolean("Bounty.Enabled");
	}

	/** The name of the player to kill, null for none. */
	public String getTargetName(String hunterName) {
		Target target = targets.get(hunterName);
		return target == null ? null : target.name;
	}

	/** Takes the last hotbar slot, before the kit is given: a kit item meant for it goes to another slot. */
	public void giveCompass(Player hunter) {
		if (!isEnabled()) {
			return;
		}

		ItemStack compass = new ItemStack(Material.COMPASS);
		ItemMeta meta = compass.getItemMeta();
		meta.setDisplayName(config.fetchString("Bounty.Compass.None"));
		meta.getPersistentDataContainer().set(compassKey, PersistentDataType.BYTE, (byte) 1);
		compass.setItemMeta(meta);
		hunter.getInventory().setItem(COMPASS_SLOT, compass);
	}

	/** Once the kit is given: tells the player who to kill, the same as before if they had not killed them yet. */
	public void start(Player hunter) {
		if (!isEnabled()) {
			return;
		}
		if (!isCompass(hunter.getInventory().getItem(COMPASS_SLOT))) {
			giveCompass(hunter); // the kit replaced it
		}

		if (findTarget(hunter) != null) {
			announce(hunter);
		} else {
			assign(hunter, null);
		}
		updateCompass(hunter);
	}

	/** Whether this victim was the bounty of their killer, who then gets a new one. */
	public boolean complete(Player hunter, Player victim) {
		if (!isEnabled() || !victim.getName().equals(getTargetName(hunter.getName()))) {
			return false;
		}
		Toolkit.playSoundToPlayer(hunter, "ENTITY_EXPERIENCE_ORB_PICKUP", 1);
		assign(hunter, victim);
		updateCompass(hunter);
		return true;
	}

	private void updateAll() {
		if (!isEnabled()) {
			return;
		}
		for (Player hunter : Bukkit.getOnlinePlayers()) {
			if (!Toolkit.inArena(hunter) || !arena.getKits().playerHasKit(hunter.getName())) {
				continue;
			}
			if (findTarget(hunter) == null) {
				assign(hunter, null);
			}
			updateCompass(hunter);
		}
	}

	/** The current target, null when there is none or when they left, or stayed too long without a kit. */
	private Player findTarget(Player hunter) {
		Target target = targets.get(hunter.getName());
		Player victim = target == null ? null : Bukkit.getPlayerExact(target.name);
		if (victim == null || !isHuntable(hunter, victim)) {
			return null;
		}

		long now = System.currentTimeMillis();
		if (arena.getKits().playerHasKit(victim.getName())) {
			target.lastFighting = now;
		}
		return now - target.lastFighting <= config.getInt("Bounty.Seconds-Without-Kit") * 1000L ? victim : null;
	}

	private boolean isHuntable(Player hunter, Player victim) {
		return !victim.equals(hunter) && victim.getWorld().equals(hunter.getWorld()) && hunter.canSee(victim) &&
				victim.getGameMode() != GameMode.SPECTATOR && victim.getGameMode() != GameMode.CREATIVE;
	}

	/** A random player who has a kit; none for now if there is nobody, updateAll goes on looking. */
	private void assign(Player hunter, Player justKilled) {
		List<Player> candidates = new ArrayList<>();
		for (Player other : hunter.getWorld().getPlayers()) {
			if (!other.equals(justKilled) && isHuntable(hunter, other) &&
					arena.getKits().playerHasKit(other.getName())) {
				candidates.add(other);
			}
		}

		if (candidates.isEmpty()) {
			targets.remove(hunter.getName());
			return;
		}
		Player victim = candidates.get(ThreadLocalRandom.current().nextInt(candidates.size()));
		targets.put(hunter.getName(), new Target(victim.getName()));
		announce(hunter);
	}

	private void announce(Player hunter) {
		String message = messages.fetchString("Messages.Bounty.New");
		if (!message.isEmpty()) {
			hunter.sendMessage(message.replace("%player%", getTargetName(hunter.getName())));
		}
	}

	private void updateCompass(Player hunter) {
		String targetName = getTargetName(hunter.getName());
		Player victim = targetName == null ? null : Bukkit.getPlayerExact(targetName);
		String name = config.fetchString("Bounty.Compass.None");
		if (victim != null) {
			hunter.setCompassTarget(victim.getLocation());
			name = config.fetchString("Bounty.Compass.Name")
					.replace("%player%", victim.getName())
					.replace("%distance%", String.valueOf(
							Math.round(hunter.getLocation().distance(victim.getLocation()))));
		}

		ItemStack compass = hunter.getInventory().getItem(COMPASS_SLOT);
		if (isCompass(compass) && !name.equals(compass.getItemMeta().getDisplayName())) {
			ItemMeta meta = compass.getItemMeta();
			meta.setDisplayName(name);
			compass.setItemMeta(meta);
			hunter.getInventory().setItem(COMPASS_SLOT, compass);
		}
	}

	public boolean isCompass(ItemStack item) {
		return item != null && item.getType() == Material.COMPASS && item.hasItemMeta() &&
				item.getItemMeta().getPersistentDataContainer().has(compassKey, PersistentDataType.BYTE);
	}

	// The compass stays in its slot

	@EventHandler
	public void onDrop(PlayerDropItemEvent e) {
		if (isCompass(e.getItemDrop().getItemStack())) {
			e.setCancelled(true);
		}
	}

	@EventHandler
	public void onSwapHands(PlayerSwapHandItemsEvent e) {
		if (isCompass(e.getMainHandItem()) || isCompass(e.getOffHandItem())) {
			e.setCancelled(true);
		}
	}

	@EventHandler
	public void onClick(InventoryClickEvent e) {
		boolean swapsCompass = e.getClick() == ClickType.NUMBER_KEY && e.getHotbarButton() >= 0 &&
				isCompass(e.getWhoClicked().getInventory().getItem(e.getHotbarButton()));
		if (swapsCompass || isCompass(e.getCurrentItem()) || isCompass(e.getCursor())) {
			e.setCancelled(true);
		}
	}

	@EventHandler(priority = EventPriority.HIGH)
	public void onDeath(PlayerDeathEvent e) {
		e.getDrops().removeIf(this::isCompass);
	}

	@EventHandler
	public void onQuit(PlayerQuitEvent e) {
		targets.remove(e.getPlayer().getName());
	}

	private static class Target {
		private final String name;
		private long lastFighting = System.currentTimeMillis();

		private Target(String name) {
			this.name = name;
		}
	}

}
