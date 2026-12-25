package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.managers.SpawnManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;

import java.util.List;

/** /spawnlist — prints all configured spawns in chat. */
public class SpawnListCommand implements CommandExecutor {

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("donutcore.spawn.admin")) {
            sender.sendMessage(Utils.colorize("&cYou don't have permission."));
            return true;
        }
        SpawnManager sm = SpawnManager.getInstance();
        List<Location> spawns = sm.getSpawns();
        if (spawns.isEmpty()) {
            sender.sendMessage(Utils.colorize("&cNo spawns configured. Use &b/setspawn&c to add one."));
            return true;
        }
        sender.sendMessage(Utils.colorize("&8&m------- &b&lSpawn List &8&m-------"));
        for (int i = 0; i < spawns.size(); i++) {
            Location loc = spawns.get(i);
            sender.sendMessage(Utils.colorize(String.format(
                    "&b%d. &7%s &8| &7X:%.1f Y:%.1f Z:%.1f",
                    i + 1,
                    loc.getWorld().getName(),
                    loc.getX(), loc.getY(), loc.getZ()
            )));
        }
        return true;
    }
}
