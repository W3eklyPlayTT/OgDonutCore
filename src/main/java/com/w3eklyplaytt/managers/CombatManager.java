package com.w3eklyplaytt.managers;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.player.*;
import org.bukkit.projectiles.ProjectileSource;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import java.util.*;

public final class CombatManager implements Listener {
    private final JavaPlugin plugin;
    private final Map<UUID, Long> tagged = new HashMap<>();
    private final int duration;
    public CombatManager(JavaPlugin plugin) {
        this.plugin = plugin;
        if (!new java.io.File(plugin.getDataFolder(), "config.yml").exists()) plugin.saveResource("config.yml", false);
        FileConfiguration c = plugin.getConfig();
        duration = Math.max(1, c.getInt("combat.duration", 15));
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 20L, 20L);
    }
    private void tick() {
        long now = System.currentTimeMillis();
        for (UUID id : new HashSet<>(tagged.keySet())) {
            Player p = Bukkit.getPlayer(id); long left = (tagged.get(id) - now + 999) / 1000;
            if (left <= 0) { tagged.remove(id); if (p != null) { p.sendMessage(msg("messages.leave-combat", "&a✔ You are no longer in combat.")); p.sendActionBar(net.kyori.adventure.text.Component.empty()); } continue; }
            if (p != null && plugin.getConfig().getBoolean("combat.actionbar.enabled", true)) p.sendActionBar(color(plugin.getConfig().getString("combat.actionbar.message", "&8Combat: &#00ADFC{time}s").replace("{time}", Long.toString(left))));
            if (p != null && plugin.getConfig().getBoolean("combat.reminder.enabled", false) && left % Math.max(1, plugin.getConfig().getInt("combat.reminder.interval", 5)) == 0) p.sendMessage(msg("messages.enter-combat", "&c⚔ You are in combat for {time}s.").replace("{time}", Long.toString(left)));
        }
    }
    private net.kyori.adventure.text.Component color(String s) { return net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(com.w3eklyplaytt.utils.Utils.colorize(s)); }
    private String msg(String path, String fallback) { String prefix=plugin.getConfig().getString("messages.prefix", ""); return com.w3eklyplaytt.utils.Utils.colorize(prefix + plugin.getConfig().getString(path, fallback)); }
    private void tag(Player a, Player b) { if (a==b) return; if (plugin.getConfig().getBoolean("combat.ignore-op", false) && (a.isOp() || b.isOp())) return; long until=System.currentTimeMillis()+duration*1000L; tagged.put(a.getUniqueId(),until); tagged.put(b.getUniqueId(),until); }
    public boolean isTagged(Player p) { return tagged.containsKey(p.getUniqueId()) && tagged.get(p.getUniqueId()) > System.currentTimeMillis(); }
    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true) public void onDamage(EntityDamageByEntityEvent e) { Player victim=e.getEntity() instanceof Player p?p:null; Player attacker=e.getDamager() instanceof Player p?p:e.getDamager() instanceof org.bukkit.entity.Projectile proj && proj.getShooter() instanceof Player p?p:null; if(victim!=null && attacker!=null) tag(attacker,victim); }
    @EventHandler public void onQuit(PlayerQuitEvent e) { if(isTagged(e.getPlayer())) { if(plugin.getConfig().getBoolean("combat.kill-on-logout",true)) { e.getPlayer().setHealth(0); Bukkit.broadcastMessage(msg("messages.logout-death", "").replace("{player}", e.getPlayer().getName())); } tagged.remove(e.getPlayer().getUniqueId()); } }
    @EventHandler public void onCommand(PlayerCommandPreprocessEvent e) { if(!isTagged(e.getPlayer()))return; String cmd=e.getMessage().substring(1).split(" ")[0].toLowerCase(Locale.ROOT); for(String blocked:plugin.getConfig().getStringList("blocked-commands")) if(cmd.equalsIgnoreCase(blocked)) { e.setCancelled(true); e.getPlayer().sendMessage(msg("messages.blocked-command","&cYou cannot use /{command} while in combat!").replace("{command}",cmd)); return; } }
    @EventHandler public void onGlide(EntityToggleGlideEvent e) { if(e.getEntity() instanceof Player p && e.isGliding() && isTagged(p) && plugin.getConfig().getBoolean("combat.disable-elytra",true)) { e.setCancelled(true); p.sendMessage(msg("messages.elytra-blocked", "")); } }
}
