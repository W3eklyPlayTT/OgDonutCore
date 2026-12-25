package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.managers.SpawnManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /setspawn — saves your current location as the next numbered spawn. */
public class SetSpawnCommand implements CommandExecutor {

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(Utils.colorize("&cOnly players can set spawns."));
            return true;
        }
        if (!sender.hasPermission("donutcore.spawn.admin")) {
            sender.sendMessage(Utils.colorize("&cYou don't have permission."));
            return true;
        }
        Player p = (Player) sender;
        SpawnManager sm = SpawnManager.getInstance();
        sm.addSpawn(p.getLocation());
        p.sendMessage(Utils.colorize(
                "&aSpawn &b" + sm.getSpawnCount() + " &ahas been set at your location."));
        return true;
    }
}
