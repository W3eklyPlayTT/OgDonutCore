package com.w3eklyplaytt.managers;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.EulerAngle;
import org.bukkit.util.Vector;
import java.util.*;

/** Lightweight, scripted server-wide comeback scene. */
public final class ComebackCinematicManager implements Listener, CommandExecutor {
    private final JavaPlugin plugin;
    private final List<BukkitTask> tasks = new ArrayList<>();
    private boolean playing;
    private ArmorStand drDonutt;
    private com.destroystokyo.paper.profile.PlayerProfile drDonuttProfile;
    private TextDisplay speech;
    private Location center;

    public ComebackCinematicManager(JavaPlugin plugin) {
        this.plugin = plugin;
        Bukkit.getOnlinePlayers().forEach(this::restoreMovement);
        loadSkin();
    }

    private void restoreMovement(Player player) {
        if (player.getWalkSpeed() == 0f) player.setWalkSpeed(0.2f);
        if (player.getFlySpeed() == 0f) player.setFlySpeed(0.1f);
        if (player.getGameMode() == GameMode.SPECTATOR && !player.getAllowFlight()) player.setAllowFlight(true);
    }

    private void loadSkin() {
        try {
            Bukkit.createProfile("DrDonutt").update().whenComplete((profile, error) -> {
                if (error != null || profile == null || profile.getTextures().getSkin() == null
                        || !(profile instanceof com.destroystokyo.paper.profile.PlayerProfile paperProfile)) {
                    plugin.getLogger().warning("Could not load the DrDonutt Minecraft skin; the scene will use a plain player head.");
                    return;
                }
                Bukkit.getScheduler().runTask(plugin, () -> { drDonuttProfile = paperProfile; applySkin(); });
            });
        } catch (IllegalArgumentException exception) {
            plugin.getLogger().warning("Could not request the DrDonutt Minecraft skin: " + exception.getMessage());
        }
    }

    private void applySkin() {
        if (drDonutt == null || !drDonutt.isValid() || drDonuttProfile == null) return;
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        SkullMeta meta = (SkullMeta) head.getItemMeta();
        meta.setPlayerProfile(drDonuttProfile);
        head.setItemMeta(meta);
        drDonutt.getEquipment().setHelmet(head);
    }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("ogdonutcore.comeback")) { sender.sendMessage(ChatColor.RED + "You do not have permission."); return true; }
        if (playing) { sender.sendMessage(ChatColor.YELLOW + "The comeback scene is already playing."); return true; }
        start();
        sender.sendMessage(ChatColor.GREEN + "The OG DonutSMP comeback scene has started.");
        return true;
    }

    private void start() {
        playing = true;
        List<Location> spawns = SpawnManager.getInstance().getSpawns();
        center = (spawns.isEmpty() ? Bukkit.getWorlds().get(0).getSpawnLocation() : spawns.get(0)).clone().add(0, 0.1, 0);
        World world = center.getWorld();
        List<Player> audience = new ArrayList<>(Bukkit.getOnlinePlayers());
        double radius = Math.max(5.0, Math.min(14.0, audience.size() * 0.55));
        for (int i = 0; i < audience.size(); i++) {
            Player player = audience.get(i);
            double angle = (Math.PI * 2 * i) / Math.max(1, audience.size());
            Location viewing = center.clone().add(Math.cos(angle) * radius, 0, Math.sin(angle) * radius);
            viewing.setDirection(center.toVector().subtract(viewing.toVector()));
            player.teleport(viewing);
        }
        broadcastTitle("&8The world has gone quiet...", "&7Something stirs beneath the earth.", 10, 50, 10);
        world.playSound(center, Sound.AMBIENT_CAVE, 0.8f, 0.55f);
        world.spawnParticle(Particle.SOUL, center.clone().add(0, 0.2, 0), 22, 1.0, 0.1, 1.0, 0.02);
        schedule(50, this::rise);
        schedule(125, this::speakFirstLine);
        schedule(205, this::announceReturn);
        schedule(285, this::finish);
    }

    private void rise() {
        if (!playing || center.getWorld() == null) return;
        World world = center.getWorld();
        drDonutt = world.spawn(center.clone().add(0, -1.45, 0), ArmorStand.class, actor -> {
            actor.setCustomName(color("&5DrDonutt"));
            actor.setCustomNameVisible(true);
            actor.setArms(true);
            actor.setBasePlate(false);
            actor.setGravity(false);
            actor.setInvulnerable(true);
            actor.setSilent(true);
            actor.setPersistent(true);
            actor.setCanMove(false);
            actor.setLeftArmPose(new EulerAngle(-0.25, 0, 0.1));
            actor.setRightArmPose(new EulerAngle(-0.25, 0, -0.1));
            actor.getEquipment().setHelmet(new ItemStack(Material.PLAYER_HEAD));
            actor.getEquipment().setChestplate(armor(Material.LEATHER_CHESTPLATE, Color.fromRGB(24, 24, 32)));
            actor.getEquipment().setLeggings(armor(Material.LEATHER_LEGGINGS, Color.fromRGB(35, 30, 43)));
            actor.getEquipment().setBoots(armor(Material.LEATHER_BOOTS, Color.fromRGB(16, 16, 20)));
            actor.getEquipment().setItemInMainHand(new ItemStack(Material.SOUL_TORCH));
            actor.getEquipment().setItemInMainHandDropChance(0f);
            actor.getEquipment().setHelmetDropChance(0f);
            actor.getEquipment().setChestplateDropChance(0f);
            actor.getEquipment().setLeggingsDropChance(0f);
            actor.getEquipment().setBootsDropChance(0f);
        });
        applySkin();
        world.playSound(center, Sound.BLOCK_SCULK_SHRIEKER_SHRIEK, 0.8f, 0.7f);
        for (int step = 0; step <= 18; step++) {
            final int poseStep = step;
            schedule(step, () -> {
                if (drDonutt == null || !drDonutt.isValid()) return;
                double progress = poseStep / 18.0;
                drDonutt.setLeftArmPose(new EulerAngle(-0.25 - progress * 1.05, 0, 0.1 + progress * 0.65));
                drDonutt.setRightArmPose(new EulerAngle(-0.25 - progress * 1.05, 0, -0.1 - progress * 0.65));
            });
        }
        for (int step = 0; step <= 60; step++) {
            final int riseStep = step;
            schedule(20 + step * 2L, () -> {
                if (drDonutt == null || !drDonutt.isValid()) return;
                drDonutt.teleport(center.clone().add(0, -1.45 + riseStep * 0.025, 0));
                if (riseStep % 8 == 0) world.spawnParticle(Particle.SOUL, center.clone().add(0, 0.15, 0), 5, 0.45, 0.1, 0.45, 0.02);
                if (riseStep == 60) {
                    for (int pose = 0; pose <= 12; pose++) {
                        final int extension = pose;
                        schedule(pose, () -> {
                            if (drDonutt == null || !drDonutt.isValid()) return;
                            double amount = extension / 12.0;
                            drDonutt.setLeftArmPose(new EulerAngle(-1.3 + amount * 1.15, 0, 0.75 + amount * 0.2));
                            drDonutt.setRightArmPose(new EulerAngle(-1.3 + amount * 1.15, 0, -0.75 - amount * 0.2));
                        });
                    }
                    world.spawnParticle(Particle.SOUL_FIRE_FLAME, center.clone().add(0, 0.8, 0), 30, 0.5, 0.7, 0.5, 0.035);
                    world.playSound(center, Sound.ENTITY_PLAYER_LEVELUP, 0.9f, 0.6f);
                    addSpeech("&5DrDonutt", "&7I have returned...", 1.9);
                }
            });
        }
    }

    private void speakFirstLine() {
        if (!playing) return;
        broadcastTitle("&5DrDonutt", "&7I have returned...", 5, 55, 10);
        if (center != null) center.getWorld().playSound(center, Sound.ENTITY_WITHER_AMBIENT, 0.8f, 1.15f);
    }

    private void announceReturn() {
        if (!playing) return;
        String line = "&6OG DonutSMP IS coming Back";
        broadcastTitle(line, "&fThe next chapter begins now.", 5, 100, 20);
        if (center != null) {
            World world = center.getWorld();
            world.playSound(center, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1f, 0.8f);
            world.spawnParticle(Particle.END_ROD, center.clone().add(0, 1, 0), 90, 2.5, 2.0, 2.5, 0.06);
            world.spawnParticle(Particle.SOUL_FIRE_FLAME, center.clone().add(0, 1, 0), 55, 2.0, 1.2, 2.0, 0.035);
            addSpeech("&6OG DonutSMP", "&fIS coming Back", 2.4);
        }
    }

    private void addSpeech(String title, String text, double y) {
        if (speech != null && speech.isValid()) speech.remove();
        speech = center.getWorld().spawn(center.clone().add(0, y, 0), TextDisplay.class, display -> {
            display.text(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.legacySection().deserialize(color(title + "\n" + text)));
            display.setBillboard(Display.Billboard.CENTER);
            display.setAlignment(TextDisplay.TextAlignment.CENTER);
            display.setSeeThrough(true);
            display.setShadowed(true);
            display.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            display.setViewRange(32f);
            display.setDefaultBackground(false);
        });
    }

    private void finish() {
        if (!playing) return;
        for (Player player : Bukkit.getOnlinePlayers()) player.sendTitle(color("&aWelcome back"), color("&fOG DonutSMP is coming back"), 5, 50, 15);
        if (drDonutt != null && drDonutt.isValid()) drDonutt.remove();
        if (speech != null && speech.isValid()) speech.remove();
        drDonutt = null; speech = null; playing = false; tasks.clear();
    }

    private void schedule(long delay, Runnable action) { tasks.add(Bukkit.getScheduler().runTaskLater(plugin, action, delay)); }
    private ItemStack armor(Material material, Color color) {
        ItemStack item = new ItemStack(material);
        if (item.getItemMeta() instanceof LeatherArmorMeta meta) { meta.setColor(color); item.setItemMeta(meta); }
        return item;
    }
    private void broadcastTitle(String title, String subtitle, int fadeIn, int stay, int fadeOut) {
        for (Player player : Bukkit.getOnlinePlayers()) player.sendTitle(color(title), color(subtitle), fadeIn, stay, fadeOut);
    }
    private String color(String text) { return ChatColor.translateAlternateColorCodes('&', text); }

    @EventHandler public void playerJoin(PlayerJoinEvent event) {
        restoreMovement(event.getPlayer());
        if (!playing || center == null) return;
        Player player = event.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!playing || !player.isOnline()) return;
            player.teleport(center.clone().add(0, 0, 6));
        });
    }

    public void shutdown() {
        for (BukkitTask task : tasks) task.cancel();
        tasks.clear();
        if (playing) finish();
    }
}
