package com.w3eklyplaytt.managers;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.player.TextureProperty;
import com.github.retrooper.packetevents.protocol.player.UserProfile;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Per-viewer profile masking. Requires the server's optional PacketEvents plugin. */
public final class StaffDisguiseManager {
    private final JavaPlugin plugin;
    private final Map<UUID, Map<UUID, Mask>> masks = new ConcurrentHashMap<>();
    private final Map<String, List<TextureProperty>> skins = new ConcurrentHashMap<>();
    private final PacketListenerAbstract listener;

    public StaffDisguiseManager(JavaPlugin plugin) {
        this.plugin = plugin;
        listener = new PacketListenerAbstract(PacketListenerPriority.HIGHEST) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                if (event.getPacketType() != com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.PLAYER_INFO_UPDATE) return;
                if (!(event.getPlayer() instanceof Player viewer)) return;
                WrapperPlayServerPlayerInfoUpdate wrapper = new WrapperPlayServerPlayerInfoUpdate(event);
                Map<UUID, Mask> viewerMasks = masks.get(viewer.getUniqueId());
                boolean changed = false;
                for (WrapperPlayServerPlayerInfoUpdate.PlayerInfo info : wrapper.getEntries()) {
                    UserProfile profile = info.getGameProfile();
                    if (profile == null) continue;
                    if (profile.getTextureProperties() != null && !profile.getTextureProperties().isEmpty()) {
                        String skinName = profile.getName().toLowerCase(java.util.Locale.ROOT);
                        boolean newlyAvailable = skins.putIfAbsent(skinName, List.copyOf(profile.getTextureProperties())) == null;
                        if (newlyAvailable) refreshWaitingForSkin(skinName);
                    }
                    Mask mask = viewerMasks == null ? null : viewerMasks.get(profile.getUUID());
                    if (mask == null) continue;
                    List<TextureProperty> texture = skins.get(mask.skinSource.toLowerCase(java.util.Locale.ROOT));
                    UserProfile disguised = new UserProfile(profile.getUUID(), mask.alias,
                            texture == null || texture.isEmpty() ? profile.getTextureProperties() : texture);
                    info.setGameProfile(disguised);
                    info.setDisplayName(Component.text(mask.alias));
                    changed = true;
                }
                if (changed) {
                    wrapper.write();
                    event.setLastUsedWrapper(wrapper);
                }
            }
        };
        PacketEvents.getAPI().getEventManager().registerListener(listener);
    }

    public void disguise(Player viewer, Player target, int flagCount, String skinSource) {
        String alias = "Suspect_" + Math.max(0, flagCount);
        masks.computeIfAbsent(viewer.getUniqueId(), ignored -> new ConcurrentHashMap<>())
                .put(target.getUniqueId(), new Mask(alias, skinSource));
        refresh(viewer, target);
        if (skinSource == null || skinSource.isBlank()) return;
        Bukkit.createProfile(skinSource).update().whenComplete((profile, error) -> {
            if (error != null || profile == null || !plugin.isEnabled()) return;
            List<TextureProperty> texture = profile.getProperties().stream()
                    .filter(property -> property.getName().equalsIgnoreCase("textures"))
                    .map(property -> new TextureProperty(property.getName(), property.getValue(), property.getSignature()))
                    .toList();
            if (texture.isEmpty()) return;
            skins.put(skinSource.toLowerCase(java.util.Locale.ROOT), texture);
            Bukkit.getScheduler().runTask(plugin, () -> {
                Player currentViewer = Bukkit.getPlayer(viewer.getUniqueId());
                Player currentTarget = Bukkit.getPlayer(target.getUniqueId());
                if (currentViewer != null && currentTarget != null && isDisguised(currentViewer, currentTarget)) {
                    refresh(currentViewer, currentTarget);
                }
            });
        });
    }

    public void updateFlagCount(Player target, int flagCount) {
        for (Map.Entry<UUID, Map<UUID, Mask>> viewerEntry : masks.entrySet()) {
            Mask current = viewerEntry.getValue().get(target.getUniqueId());
            if (current == null) continue;
            viewerEntry.getValue().put(target.getUniqueId(), new Mask("Suspect_" + Math.max(0, flagCount), current.skinSource));
            Player viewer = Bukkit.getPlayer(viewerEntry.getKey());
            if (viewer != null) refresh(viewer, target);
        }
    }

    public void clear(Player viewer, Player target) {
        Map<UUID, Mask> viewerMasks = masks.get(viewer.getUniqueId());
        if (viewerMasks != null) {
            viewerMasks.remove(target.getUniqueId());
            if (viewerMasks.isEmpty()) masks.remove(viewer.getUniqueId());
        }
        refresh(viewer, target);
    }

    public boolean isDisguised(Player viewer, Player target) {
        Map<UUID, Mask> viewerMasks = masks.get(viewer.getUniqueId());
        return viewerMasks != null && viewerMasks.containsKey(target.getUniqueId());
    }

    public void forget(UUID playerId) {
        masks.remove(playerId);
        for (Map<UUID, Mask> viewerMasks : masks.values()) viewerMasks.remove(playerId);
    }

    private void refreshWaitingForSkin(String skinName) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (Map.Entry<UUID, Map<UUID, Mask>> viewerEntry : masks.entrySet()) {
                Player viewer = Bukkit.getPlayer(viewerEntry.getKey());
                if (viewer == null) continue;
                for (Map.Entry<UUID, Mask> disguise : viewerEntry.getValue().entrySet()) {
                    if (!disguise.getValue().skinSource.equalsIgnoreCase(skinName)) continue;
                    Player target = Bukkit.getPlayer(disguise.getKey());
                    if (target != null) refresh(viewer, target);
                }
            }
        });
    }

    private void refresh(Player viewer, Player target) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!viewer.isOnline() || !target.isOnline()) return;
            viewer.hidePlayer(plugin, target);
            viewer.showPlayer(plugin, target);
        });
    }

    public void close() {
        PacketEvents.getAPI().getEventManager().unregisterListener(listener);
        masks.clear();
        skins.clear();
    }

    private record Mask(String alias, String skinSource) { }
}
