package com.w3eklyplaytt.managers;

import com.w3eklyplaytt.OgDonutCore;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.Location;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Stops natural ice, vine, and leaf updates while preserving other growth. */
public final class WorldProtectionManager implements Listener {
    private final Set<UUID> buildMode = new HashSet<>();
    private final OgDonutCore plugin;

    public WorldProtectionManager(OgDonutCore plugin) {
        this.plugin = plugin;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    public boolean toggleBuildMode(Player player) {
        UUID id = player.getUniqueId();
        if (buildMode.remove(id)) return false;
        buildMode.add(id);
        return true;
    }

    public boolean isInBuildMode(Player player) { return buildMode.contains(player.getUniqueId()); }

    @EventHandler(priority = org.bukkit.event.EventPriority.HIGHEST)
    public void onBlockBreak(BlockBreakEvent event) {
        if (event.getBlock().getType() == Material.BEDROCK) {
            event.setCancelled(true);
            return;
        }
        if (isProtectedWorld(event.getBlock().getLocation()) && !isInBuildMode(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (isProtectedWorld(event.getBlock().getLocation()) && !isInBuildMode(event.getPlayer())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onProtectedWorldItemDrop(PlayerDropItemEvent event) {
        Player player = event.getPlayer();
        if (isProtectedWorld(player.getLocation()) && !player.isOp()) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onProtectedWorldItemPickup(EntityPickupItemEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        if (isProtectedWorld(player.getLocation()) && !player.isOp()) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFoodLevelChange(FoodLevelChangeEvent event) {
        if (event.getEntity() instanceof Player player && isProtectedWorld(player.getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void preventDrowningInSpawn(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)
                || event.getCause() != EntityDamageEvent.DamageCause.DROWNING) return;
        if (player.getWorld().getName().equalsIgnoreCase("spawn")) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlayerVersusPlayer(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = null;
        if (event.getDamager() instanceof Player player) attacker = player;
        else if (event.getDamager() instanceof Projectile projectile && projectile.getShooter() instanceof Player player) attacker = player;
        if (attacker != null && (isProtectedWorld(victim.getLocation()) || isProtectedWorld(attacker.getLocation()))) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMobSpawn(CreatureSpawnEvent event) {
        if (event.getEntity() instanceof Mob && isProtectedWorld(event.getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockForm(BlockFormEvent event) {
        if (isProtectedWorld(event.getBlock().getLocation()) && isFrozenGrowth(event.getNewState().getType())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockGrow(BlockGrowEvent event) {
        if (isProtectedWorld(event.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockSpread(BlockSpreadEvent event) {
        if (isProtectedWorld(event.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent event) {
        Material type = event.getBlock().getType();
        if (isProtectedWorld(event.getBlock().getLocation()) && (type == Material.ICE || type == Material.FROSTED_ICE
                || type == Material.PACKED_ICE || type == Material.BLUE_ICE)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLeavesDecay(LeavesDecayEvent event) {
        if (isProtectedWorld(event.getBlock().getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onStructureGrow(StructureGrowEvent event) {
        if (isProtectedWorld(event.getLocation())) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onProtectedBlockUse(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null) return;
        Location location=event.getClickedBlock().getLocation();
        if (!isProtectedWorld(location) || isCrate(location)) return;
        Material type=event.getClickedBlock().getType();
        if (type==Material.LEVER || Tag.BUTTONS.isTagged(type) || isContainer(type)) event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onProtectedInventoryOpen(InventoryOpenEvent event) {
        InventoryHolder holder=event.getInventory().getHolder();
        if (!(holder instanceof BlockState state)) return;
        Location location=state.getLocation();
        if (isProtectedWorld(location) && !isCrate(location) && isContainer(state.getType())) event.setCancelled(true);
    }

    private boolean isContainer(Material type) {
        return type==Material.CHEST || type==Material.TRAPPED_CHEST || type==Material.BARREL
                || type.name().endsWith("_SHULKER_BOX");
    }

    private boolean isCrate(Location location) {
        return plugin.getCrateManager()!=null && plugin.getCrateManager().isCrateBlock(location);
    }

    private boolean isFrozenGrowth(Material material) {
        return Tag.LEAVES.isTagged(material)
                || material == Material.VINE
                || material == Material.CAVE_VINES
                || material == Material.CAVE_VINES_PLANT
                || material == Material.ICE
                || material == Material.PACKED_ICE
                || material == Material.BLUE_ICE
                || material == Material.FROSTED_ICE;
    }

    private boolean isProtectedWorld(Location location) {
        if (location.getWorld()==null) return false;
        String name=location.getWorld().getName();
        return name.equalsIgnoreCase("spawn") || name.equalsIgnoreCase("afk");
    }
}
