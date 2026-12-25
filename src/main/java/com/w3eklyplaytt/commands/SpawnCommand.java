package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.gui.SpawnGUI;
import com.w3eklyplaytt.managers.SpawnManager;
import com.w3eklyplaytt.managers.SpawnTeleportManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * /spawn                  — teleports to the primary spawn
 * /afk                    — opens the AFK location menu
 * /spawn set              — admin: sets a new spawn at current location
 * /spawn remove <number>  — admin: removes spawn by number
 * /spawn list             — admin: lists all saved spawns in chat
 * /spawn reload           — admin: reloads spawns.yml from disk
 */
public class SpawnCommand implements CommandExecutor, TabCompleter {

    private static final String ADMIN_PERM = "donutcore.spawn.admin";
    private final SpawnTeleportManager teleportManager;

    public SpawnCommand(SpawnTeleportManager teleportManager) {
        this.teleportManager = teleportManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(Utils.colorize("&cOnly players can use /spawn."));
            return true;
        }

        Player player = (Player) sender;
        SpawnManager sm = SpawnManager.getInstance();
        boolean isAdmin = player.hasPermission(ADMIN_PERM);

        if (command.getName().equalsIgnoreCase("afk")) return afkCommand(player, args, sm, isAdmin);

        // /spawn teleports to the primary spawn after a warmup; /spawns opens the selector.
        if (args.length == 0) {
            if (sm.getSpawnCount() == 0) {
                player.sendMessage(Utils.colorize("&cNo spawns have been configured yet. Ask an admin to run &b/spawn set&c."));
                return true;
            }
            if (label.equalsIgnoreCase("spawns")) {
                SpawnGUI.open(player, isAdmin);
            } else {
                teleportManager.teleportAfterWarmup(player, sm.getSpawns().get(0));
            }
            return true;
        }

        switch (args[0].toLowerCase()) {

            case "menu": {
                SpawnGUI.open(player, isAdmin);
                return true;
            }

            // ── /spawn set ────────────────────────────────────────────────────
            case "set": {
                if (!isAdmin) { noPermission(player); return true; }
                sm.addSpawn(player.getLocation());
                player.sendMessage(Utils.colorize("&aSpawn &b" + sm.getSpawnCount() + " &ahas been set at your current location."));
                return true;
            }

            // ── /spawn remove <number> ────────────────────────────────────────
            case "remove":
            case "delete": {
                if (!isAdmin) { noPermission(player); return true; }
                if (args.length < 2) {
                    player.sendMessage(Utils.colorize("&cUsage: &b/spawn remove <number>"));
                    return true;
                }
                try {
                    int num = Integer.parseInt(args[1]);
                    if (sm.removeSpawn(num - 1)) {
                        player.sendMessage(Utils.colorize("&aSpawn &b" + num + " &ahas been removed."));
                    } else {
                        player.sendMessage(Utils.colorize("&cNo spawn with that number exists."));
                    }
                } catch (NumberFormatException e) {
                    player.sendMessage(Utils.colorize("&cPlease provide a valid spawn number."));
                }
                return true;
            }

            // ── /spawn list ───────────────────────────────────────────────────
            case "list": {
                if (!isAdmin) { noPermission(player); return true; }
                if (sm.getSpawnCount() == 0) {
                    player.sendMessage(Utils.colorize("&cNo spawns configured."));
                    return true;
                }
                player.sendMessage(Utils.colorize("&8&m------ &b&lSpawns &8&m------"));
                for (int i = 0; i < sm.getSpawns().size(); i++) {
                    var loc = sm.getSpawns().get(i);
                    player.sendMessage(Utils.colorize(String.format(
                            "&b%d. &7%s &8| &7X:%.1f Y:%.1f Z:%.1f",
                            i + 1,
                            loc.getWorld().getName(),
                            loc.getX(), loc.getY(), loc.getZ()
                    )));
                }
                return true;
            }

            // ── /spawn reload ─────────────────────────────────────────────────
            case "reload": {
                if (!isAdmin) { noPermission(player); return true; }
                sm.reload();
                SpawnGUI.reload();
                player.sendMessage(Utils.colorize("&aSpawns reloaded from disk (&b" + sm.getSpawnCount() + " &aloaded)."));
                return true;
            }

            default: {
                player.sendMessage(Utils.colorize("&cUnknown sub-command. Try &b/spawn set&c, &b/spawn remove <n>&c, &b/spawn list&c."));
                return true;
            }
        }
    }

    private boolean afkCommand(Player player, String[] args, SpawnManager manager, boolean isAdmin) {
        if (args.length == 0) {
            if (manager.getAfkLocations().isEmpty()) {
                player.sendMessage(Utils.colorize("&cNo AFK locations are configured yet."));
                return true;
            }
            teleportManager.teleportAfterWarmup(player, manager.getAfkLocations().get(0), "AFK area");
            return true;
        }
        if (args[0].equalsIgnoreCase("menu")) {
            SpawnGUI.openAfk(player, isAdmin);
            return true;
        }
        if (!isAdmin) { noPermission(player); return true; }
        switch (args[0].toLowerCase()) {
            case "set" -> {
                manager.addAfkLocation(player.getLocation());
                player.sendMessage(Utils.colorize("&aAFK location &b" + manager.getAfkLocations().size() + " &asaved at your current location."));
            }
            case "remove", "delete" -> {
                if (args.length < 2) { player.sendMessage(Utils.colorize("&cUsage: &b/afk remove <number>")); return true; }
                try {
                    int number = Integer.parseInt(args[1]);
                    if (manager.removeAfkLocation(number - 1)) player.sendMessage(Utils.colorize("&aAFK location &b" + number + " &aremoved."));
                    else player.sendMessage(Utils.colorize("&cNo AFK location with that number exists."));
                } catch (NumberFormatException exception) {
                    player.sendMessage(Utils.colorize("&cPlease provide a valid AFK location number."));
                }
            }
            case "list" -> {
                if (manager.getAfkLocations().isEmpty()) { player.sendMessage(Utils.colorize("&cNo AFK locations configured.")); return true; }
                player.sendMessage(Utils.colorize("&8&m------ &b&lAFK Locations &8&m------"));
                for (int i = 0; i < manager.getAfkLocations().size(); i++) {
                    var loc = manager.getAfkLocations().get(i);
                    player.sendMessage(Utils.colorize(String.format("&b%d. &7%s &8| &7X:%.1f Y:%.1f Z:%.1f",
                            i + 1, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ())));
                }
            }
            case "reload" -> {
                manager.reload();
                SpawnGUI.reload();
                player.sendMessage(Utils.colorize("&aSpawn and AFK locations reloaded."));
            }
            default -> player.sendMessage(Utils.colorize("&cUsage: &b/afk [menu|set|remove <number>|list|reload]"));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(ADMIN_PERM)) return Collections.emptyList();
        if (args.length == 1) return command.getName().equalsIgnoreCase("afk")
                ? Arrays.asList("menu", "set", "remove", "list", "reload")
                : Arrays.asList("menu", "set", "remove", "list", "reload");
        if (args.length == 2 && args[0].equalsIgnoreCase("remove")) {
            SpawnManager sm = SpawnManager.getInstance();
            List<String> nums = new java.util.ArrayList<>();
            for (int i = 1; i <= sm.getSpawnCount(); i++) nums.add(String.valueOf(i));
            return nums;
        }
        return Collections.emptyList();
    }

    private void noPermission(Player player) {
        player.sendMessage(Utils.colorize("&cYou don't have permission to do that."));
    }
}
