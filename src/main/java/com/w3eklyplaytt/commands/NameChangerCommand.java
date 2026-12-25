package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.OgDonutCore;
import com.w3eklyplaytt.utils.Utils;
import com.destroystokyo.paper.profile.PlayerProfile;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;

/** Self-service visible profile name and skin changer for Paper servers. */
public final class NameChangerCommand implements CommandExecutor, Listener {

    private static final Pattern VALID_USERNAME = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private final OgDonutCore plugin;
    private final File file;
    private final FileConfiguration config;
    private final Map<UUID, Long> requests = new HashMap<>();
    private final AtomicLong requestCounter = new AtomicLong();

    public NameChangerCommand(OgDonutCore plugin) {
        this.plugin = plugin;
        file = new File(plugin.getDataFolder(), "namechanger.yml");
        if (!file.exists()) {
            plugin.getDataFolder().mkdirs();
            try { file.createNewFile(); }
            catch (IOException e) { throw new IllegalStateException("Could not create namechanger.yml", e); }
        }
        config = YamlConfiguration.loadConfiguration(file);
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Utils.colorize("&cOnly players can change their visible name and skin."));
            return true;
        }
        if (args.length != 1) {
            player.sendMessage(Utils.colorize("&eUsage: /namechanger <username|reset>"));
            return true;
        }

        if (args[0].equalsIgnoreCase("reset")) {
            String originalName = config.getString(path(player) + ".original-name");
            if (originalName == null || config.getString(path(player) + ".target-name") == null) {
                player.sendMessage(Utils.colorize("&eYou don't have a custom name or skin to reset."));
                return true;
            }
            requestProfile(player, originalName, true);
            return true;
        }

        String targetName = args[0];
        if (!VALID_USERNAME.matcher(targetName).matches()) {
            player.sendMessage(Utils.colorize("&cEnter a valid Minecraft username (3–16 letters, numbers, or underscores)."));
            return true;
        }
        String originalName = config.getString(path(player) + ".original-name", player.getName());
        requestProfile(player, targetName, false, originalName);
        return true;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        String targetName = config.getString(path(player) + ".target-name");
        if (targetName != null) requestProfile(player, targetName, false,
                config.getString(path(player) + ".original-name", player.getName()));
    }

    private void requestProfile(Player player, String targetName, boolean reset) {
        requestProfile(player, targetName, reset,
                config.getString(path(player) + ".original-name", player.getName()));
    }

    private void requestProfile(Player player, String targetName, boolean reset, String originalName) {
        UUID id = player.getUniqueId();
        long requestId = requestCounter.incrementAndGet();
        requests.put(id, requestId);
        player.sendMessage(Utils.colorize("&7Loading the Minecraft profile for &b" + targetName + "&7..."));

        PlayerProfile lookup = Bukkit.createProfile(targetName);
        lookup.update().whenComplete((updatedProfile, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline() || !Long.valueOf(requestId).equals(requests.get(id))) return;
            requests.remove(id);
            if (error != null || updatedProfile == null || updatedProfile.getTextures().getSkin() == null) {
                player.sendMessage(Utils.colorize("&cCouldn't load a Minecraft skin for &e" + targetName + "&c."));
                return;
            }

            PlayerProfile newProfile = Bukkit.createProfileExact(id, targetName);
            newProfile.clearProperties();
            newProfile.setProperties(updatedProfile.getProperties());
            try {
                if (reset) {
                    config.set(path(player), null);
                } else {
                    config.set(path(player) + ".original-name", originalName);
                    config.set(path(player) + ".target-name", targetName);
                }
                config.save(file);
                player.setPlayerProfile(newProfile);
                player.setDisplayName(targetName);
                player.playerListName(Component.text(targetName));
                updateTabPluginName(player, targetName, reset);
                player.sendMessage(Utils.colorize(reset
                        ? "&aYour original visible name and skin have been restored."
                        : "&aYour visible name and skin are now &b" + targetName + "&a."));
            } catch (IOException e) {
                plugin.getLogger().severe("Could not save namechanger.yml: " + e.getMessage());
                player.sendMessage(Utils.colorize("&cCouldn't save your profile settings."));
            } catch (UnsupportedOperationException | NoSuchMethodError e) {
                player.sendMessage(Utils.colorize("&cChanging player skins requires a Paper server."));
            }
        }));
    }

    private String path(Player player) {
        return "players." + player.getUniqueId().toString().toLowerCase(Locale.ROOT);
    }

    private void updateTabPluginName(Player player, String targetName, boolean reset) {
        if (plugin.getServer().getPluginManager().getPlugin("TAB") == null) return;
        String command = "tab player " + player.getUniqueId() + " customtabname"
                + (reset ? "" : " " + targetName);
        if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command)) {
            plugin.getLogger().warning("TAB did not accept the customtabname update for " + player.getUniqueId());
        }
    }
}
