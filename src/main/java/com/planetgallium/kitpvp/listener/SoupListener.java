package com.planetgallium.kitpvp.listener;

import com.planetgallium.kitpvp.util.*;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;

import com.planetgallium.kitpvp.Game;

public class SoupListener implements Listener {

	private final Game plugin;
	private final Resource config;

	public SoupListener(Game plugin) {
		this.plugin = plugin;
		this.config = plugin.getResources().getConfig();
	}
	
	@EventHandler
	public void onPlayerDeath(PlayerDeathEvent e) {
		Player victim = e.getEntity();

		if (!Toolkit.inArena(victim)) {
			return;
		}
			
		if (victim.getKiller() != null && config.getBoolean("Kill.SoupReward.Enabled")) {
			Player killer = victim.getKiller();

			if (killer.equals(victim) || !killer.hasPermission("kp.soupreturn")) {
				return;
			}

			new BukkitRunnable() {
				@Override
				public void run() {
					// not to a killer who died or went back to the spawn in the meantime
					if (killer.isOnline() && !killer.isDead()
							&& plugin.getArena().getKits().playerHasKit(killer.getName())) {
						insertSoupRewardToInventory(killer);
					}
				}
			}.runTaskLater(plugin, config.getInt("Kill.SoupReward.Delay") * 20L);
		}
	}

	private void insertSoupRewardToInventory(Player killer) {
		for (int i = config.getInt("Kill.SoupReward.Amount"); i > 0; i--) {
			if (killer.getInventory().firstEmpty() == -1) {
				killer.sendMessage(config.fetchString("Kill.SoupReward.NoSpace")
						.replace("%amount%", String.valueOf(i)));
				break;
			} else {
				killer.getInventory().addItem(buildSoup());
			}
		}
	}
	
	@EventHandler
	public void onSoupUse(PlayerInteractEvent e) {
		if (!config.getBoolean("Soups.Enabled")) {
			return;
		}

		Player p = e.getPlayer();

		// Either click: on a Bedrock touch screen a tap is a left click, and a right click needs a long press
		if (Toolkit.inArena(p) && e.getAction() != Action.PHYSICAL) {
			if (Toolkit.hasMatchingMaterial(Toolkit.getHandItemForInteraction(e), "MUSHROOM_STEW")) {
				e.setCancelled(true);

				double maxHealth = Toolkit.getMaxHealth(p);
				if (p.getHealth() < maxHealth) {
					int soupBoost = config.getInt("Soups.RegenAmount");

					p.setHealth(Math.min(p.getHealth() + (double) soupBoost, maxHealth));

					Toolkit.playSoundToPlayer(p, config.fetchString("Soups.Sound"),
							config.getInt("Soups.Pitch"));
					Toolkit.setHandItemForInteraction(e,config.getBoolean("Soups.RemoveAfterUse") ?
							Toolkit.safeItemStack("AIR") : Toolkit.safeItemStack("BOWL"));
				}
			}
		}
	}

	private ItemStack buildSoup() {
		ItemStack soup = Toolkit.safeItemStack("MUSHROOM_STEW");
		ItemMeta soupMeta = soup.getItemMeta();

		soupMeta.setDisplayName(config.fetchString("Soups.Name"));
		soupMeta.setLore(config.getStringList("Soups.Lore"));

		soup.setItemMeta(soupMeta);
		return soup;
	}
	
}
