package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.managers.SpawnManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** /delspawn <number> — removes a spawn by its 1-based index. */
public class DelSpawnCommand implements CommandExecutor, TabCompleter {

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("donutcore.spawn.admin")) {
            sender.sendMessage(Utils.colorize("&cYou don't have permission."));
            return true;
        }
        if (args.length < 1) {
            sender.sendMessage(Utils.colorize("&cUsage: /delspawn <number>"));
            return true;
        }
        try {
            int num = Integer.parseInt(args[0]);
            SpawnManager sm = SpawnManager.getInstance();
            if (sm.removeSpawn(num - 1)) {
                sender.sendMessage(Utils.colorize("&aSpawn &b" + num + " &ahas been removed."));
            } else {
                sender.sendMessage(Utils.colorize("&cNo spawn with that number exists."));
            }
        } catch (NumberFormatException e) {
            sender.sendMessage(Utils.colorize("&cProvide a valid spawn number."));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission("donutcore.spawn.admin")) return Collections.emptyList();
        if (args.length == 1) {
            List<String> nums = new ArrayList<>();
            int count = SpawnManager.getInstance().getSpawnCount();
            for (int i = 1; i <= count; i++) nums.add(String.valueOf(i));
            return nums;
        }
        return Collections.emptyList();
    }
}
