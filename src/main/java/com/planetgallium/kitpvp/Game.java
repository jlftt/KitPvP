package com.planetgallium.kitpvp;

import com.planetgallium.kitpvp.game.Infobase;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

import com.google.common.io.ByteArrayDataOutput;
import com.google.common.io.ByteStreams;
import com.planetgallium.kitpvp.api.EventListener;
import com.planetgallium.kitpvp.command.*;
import com.planetgallium.kitpvp.game.Arena;
import com.planetgallium.kitpvp.listener.*;
import com.planetgallium.kitpvp.util.*;

import java.util.HashMap;
import java.util.Map;

public class Game extends JavaPlugin implements Listener {
	
	private static Game instance;
	private static String prefix = "None";

	private Arena arena;
	private Infobase database;
	private Resources resources;
	
	private boolean hasPlaceholderAPI = false;
	private boolean hasWorldGuard = false;
	
	@Override
	public void onEnable() {
		Toolkit.printToConsole("&7[&b&lKIT-PVP&7] &7Enabling &bKitPvP &7version &b" + this.getDescription().getVersion() + "&7...");

		instance = this;
		resources = new Resources(this);
		prefix = resources.getMessages().fetchString("Messages.General.Prefix");
		database = new Infobase(this);
		arena = new Arena(this, resources);

		PluginManager pm = Bukkit.getPluginManager();
		pm.registerEvents(this, this);
		pm.registerEvents(new EventListener(this), this);
		pm.registerEvents(new ArenaListener(this), this);
		pm.registerEvents(new JoinListener(this), this);
		pm.registerEvents(new LeaveListener(this), this);
		pm.registerEvents(new ArrowListener(this), this);
		pm.registerEvents(new DeathListener(this), this);
		pm.registerEvents(new HitListener(this), this);
		pm.registerEvents(new AttackListener(this), this);
		pm.registerEvents(new ItemListener(this), this);
		pm.registerEvents(new SoupListener(this), this);
		pm.registerEvents(new ChatListener(this), this);
		pm.registerEvents(new SignListener(this), this);
		pm.registerEvents(new AliasCommand(this), this);
		pm.registerEvents(new AbilityListener(this), this);
		pm.registerEvents(new TrackerListener(this), this);
		pm.registerEvents(new MenuListener(this), this);
		pm.registerEvents(getArena().getKillStreaks(), this);
		
		getServer().getMessenger().registerOutgoingPluginChannel(this, "BungeeCord");
	    MainCommand mainCommand = new MainCommand(this);
	    getCommand("kitpvp").setExecutor(mainCommand);
	    getCommand("bounty").setExecutor(mainCommand::onBountyCommand);
		
		new Metrics(this);
		
		if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
			Bukkit.getConsoleSender().sendMessage(Toolkit.translate("[&b&lKIT-PVP&7] &7Hooking into &bPlaceholderAPI&7..."));
			new Placeholders(this).register();
			hasPlaceholderAPI = true;
		}

		if (Bukkit.getPluginManager().isPluginEnabled("WorldGuard")) {
			Bukkit.getConsoleSender().sendMessage(Toolkit.translate("[&b&lKIT-PVP&7] &7Hooking into &bWorldGuard&7..."));
			hasWorldGuard = true;
		}

		populateUUIDCacheForOnlinePlayers();

		Toolkit.printToConsole("&7[&b&lKIT-PVP&7] &aDone!");
	}

	private void populateUUIDCacheForOnlinePlayers() {
		// populates UUID cache if there are players online when doing /reload to avoid a lot of errors related
		// to database and UUIDs
		for (Player player : Bukkit.getOnlinePlayers()) {
			CacheManager.getUUIDCache().put(player.getName(), player.getUniqueId().toString());
		}
	}

	@EventHandler
	public void onInteract(PlayerInteractEvent e) {
		Player p = e.getPlayer();

		if (!resources.getConfig().contains("Items.Leave")) {
			return;
		}

		if (Toolkit.matchesConfigItem(Toolkit.getHandItemForInteraction(e), resources.getConfig(), "Items.Leave")) {
			if (resources.getConfig().getBoolean("Items.Leave.Enabled")) {
				// Either click, as the other arena items: on a Bedrock touch screen a tap is a left click
				if (e.getAction() != Action.PHYSICAL) {
					if (resources.getConfig().getBoolean("Items.Leave.BungeeCord.Enabled")) {
						ByteArrayDataOutput out = ByteStreams.newDataOutput();
						out.writeUTF("Connect");

						String server = resources.getConfig().fetchString("Items.Leave.BungeeCord.Server");

						out.writeUTF(server);
						p.sendPluginMessage(this, "BungeeCord", out.toByteArray());
					}
					e.setCancelled(true);
				}
			}
		}
	}

	@Override
	public void onDisable() {
		// Stats are otherwise only saved on death or quit, and quit events on shutdown arrive after plugins are
		// disabled, so save what online players earned since their last death synchronously here
		if (database != null) {
			Map<String, PlayerData> statsCache = CacheManager.getStatsCache();
			Map<String, PlayerData> statsToSave;
			synchronized (statsCache) { // a save still running on another thread may be removing an entry
				statsToSave = new HashMap<>(statsCache);
			}
			for (Map.Entry<String, PlayerData> entry : statsToSave.entrySet()) {
				database.setStatsData(entry.getKey(), entry.getValue());
			}
			if (arena != null) {
				arena.getBounties().saveAll();
			}
		}
	}

	public boolean hasPlaceholderAPI() { return hasPlaceholderAPI; }

	public boolean hasWorldGuard() { return hasWorldGuard; }

	public static Game getInstance() { return instance; }
	
	public Arena getArena() { return arena; }

	public Infobase getDatabase() { return database; }
	
	public static String getPrefix() { return prefix; }
	
	public Resources getResources() { return resources; }
	
}
