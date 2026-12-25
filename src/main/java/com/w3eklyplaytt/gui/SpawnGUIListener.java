package com.w3eklyplaytt.gui;

import com.w3eklyplaytt.managers.SpawnManager;
import com.w3eklyplaytt.managers.SpawnTeleportManager;
import com.w3eklyplaytt.utils.Utils;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class SpawnGUIListener implements Listener {
    private final SpawnTeleportManager teleportManager;
    private final Random random = new Random();

    public SpawnGUIListener(SpawnTeleportManager teleportManager) { this.teleportManager = teleportManager; }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!(event.getView().getTopInventory().getHolder() instanceof SpawnGUI.MenuHolder menu)) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != event.getView().getTopInventory()) return;
        int slot = event.getRawSlot();
        String destinationName = menu.mode() == SpawnGUI.Mode.SPAWN ? "spawn" : "AFK area";
        String control = menu.controls().get(slot);
        if (control != null) {
            switch (control) {
                case "random" -> randomTeleport(player, menu.mode());
                case "back" -> SpawnGUI.open(player, menu.mode(), menu.page() - 1, menu.admin());
                case "next" -> SpawnGUI.open(player, menu.mode(), menu.page() + 1, menu.admin());
            }
            return;
        }
        Integer index = menu.spawnSlots().get(slot);
        if (index == null) return;
        SpawnManager spawns = SpawnManager.getInstance();
        List<Location> destinations = destinations(spawns, menu.mode());
        if (index < 0 || index >= destinations.size()) {
            player.sendMessage(Utils.colorize("&cThat location no longer exists."));
            SpawnGUI.open(player, menu.mode(), menu.page(), menu.admin());
            return;
        }
        if (event.isRightClick() && menu.admin() && player.hasPermission("donutcore.spawn.admin")) {
            boolean removed = menu.mode() == SpawnGUI.Mode.SPAWN
                    ? spawns.removeSpawn(index) : spawns.removeAfkLocation(index);
            if (removed) {
                player.sendMessage(Utils.colorize("&a" + destinationName + " &b" + (index + 1) + " &aremoved."));
                SpawnGUI.open(player, menu.mode(), menu.page(), true);
            }
            return;
        }
        Location target = destinations.get(index);
        if (SpawnGUI.isFull(target)) {
            player.sendMessage(Utils.colorize("&cThis area is full. Choose another one."));
            return;
        }
        player.closeInventory();
        teleportManager.teleportAfterWarmup(player, target, destinationName);
    }

    private void randomTeleport(Player player, SpawnGUI.Mode mode) {
        SpawnManager manager = SpawnManager.getInstance();
        List<Location> available = new ArrayList<>();
        for (Location location : destinations(manager, mode)) if (!SpawnGUI.isFull(location)) available.add(location);
        if (available.isEmpty()) {
            player.sendMessage(Utils.colorize(manager.getSpawnCount() == 0
                    ? (mode == SpawnGUI.Mode.SPAWN ? "&cNo spawn locations have been set yet!" : "&cNo AFK locations have been set yet!")
                    : "&cAll locations are currently full."));
            return;
        }
        player.closeInventory();
        teleportManager.teleportAfterWarmup(player, available.get(random.nextInt(available.size())),
                mode == SpawnGUI.Mode.SPAWN ? "spawn" : "AFK area");
    }

    private List<Location> destinations(SpawnManager manager, SpawnGUI.Mode mode) {
        return mode == SpawnGUI.Mode.SPAWN ? manager.getSpawns() : manager.getAfkLocations();
    }
}
