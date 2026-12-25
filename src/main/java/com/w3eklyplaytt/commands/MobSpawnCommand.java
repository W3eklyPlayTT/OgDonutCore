package com.w3eklyplaytt.commands;

import com.w3eklyplaytt.managers.MobSpawnManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public final class MobSpawnCommand implements CommandExecutor {

    private final MobSpawnManager manager;

    public MobSpawnCommand(MobSpawnManager manager) {
        this.manager = manager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Utils.colorize("&cOnly players can toggle their mob-free area."));
            return true;
        }
        if (args.length != 0) {
            player.sendMessage(Utils.colorize("&eUsage: /mobspawn"));
            return true;
        }

        boolean wasDisabled = manager.isDisabled(player);
        boolean enabled = manager.toggle(player);
        if (manager.isDisabled(player) == wasDisabled) {
            player.sendMessage(Utils.colorize("&cCould not save your mob spawn setting. Please try again."));
            return true;
        }
        player.sendMessage(Utils.colorize(enabled
                ? "&aMob spawning is disabled within your &b" + manager.getRadius() + " &ablock area; existing mobs were cleared."
                : "&eMob spawning is enabled again around you."));
        return true;
    }
}
