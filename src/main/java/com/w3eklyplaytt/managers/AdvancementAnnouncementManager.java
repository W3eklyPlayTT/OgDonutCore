package com.w3eklyplaytt.managers;

import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Disables advancement and death chat announcements in every loaded and newly loaded world. */
public final class AdvancementAnnouncementManager implements Listener {
    public AdvancementAnnouncementManager(JavaPlugin plugin) {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getWorlds().forEach(this::disableAnnouncements);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        disableAnnouncements(event.getWorld());
    }

    private void disableAnnouncements(World world) {
        world.setGameRule(GameRule.ANNOUNCE_ADVANCEMENTS, false);
        world.setGameRule(GameRule.SHOW_DEATH_MESSAGES, false);
    }
}
