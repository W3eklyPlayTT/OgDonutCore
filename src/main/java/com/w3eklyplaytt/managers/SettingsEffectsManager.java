package com.w3eklyplaytt.managers;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntitySoundEffect;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerExplosion;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerParticle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSoundEffect;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Locale;
import java.util.List;

/** Per-player particle and explosion-sound preferences. Requires PacketEvents. */
public final class SettingsEffectsManager implements AutoCloseable {
    private final PacketListenerAbstract listener;

    public SettingsEffectsManager(JavaPlugin plugin) {
        listener = new PacketListenerAbstract(PacketListenerPriority.HIGH) {
            @Override
            public void onPacketSend(PacketSendEvent event) {
                if (!(event.getPlayer() instanceof Player viewer)) return;
                if (event.getPacketType() == PacketType.Play.Server.PARTICLE) {
                    WrapperPlayServerParticle packet = new WrapperPlayServerParticle(event);
                    String particle = packet.getParticle().getType().getName().toString().toLowerCase(Locale.ROOT);
                    if ((!enabled(viewer, "totem_particles") && particle.endsWith("totem_of_undying"))
                            || (!enabled(viewer, "explosion_particles") && isExplosionParticle(particle))) {
                        event.setCancelled(true);
                    }
                    return;
                }
                if (event.getPacketType() == PacketType.Play.Server.EXPLOSION
                        && (!enabled(viewer, "explosion_particles") || !enabled(viewer, "explosion_sounds"))) {
                    WrapperPlayServerExplosion packet = new WrapperPlayServerExplosion(event);
                    if (!enabled(viewer, "explosion_particles")) {
                        packet.setStrength(0f);
                        packet.setBlockParticles(new com.github.retrooper.packetevents.protocol.util.WeightedList<>(List.of()));
                    }
                    if (!enabled(viewer, "explosion_sounds")) packet.setPlaySound(false);
                    packet.write();
                    event.setLastUsedWrapper(packet);
                    return;
                }
                if (event.getPacketType() == PacketType.Play.Server.SOUND_EFFECT && !enabled(viewer, "explosion_sounds")) {
                    WrapperPlayServerSoundEffect packet = new WrapperPlayServerSoundEffect(event);
                    if (isExplosionSound(soundName(packet.getSound() == null ? null : packet.getSound().getSoundId().toString()))) event.setCancelled(true);
                } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_SOUND_EFFECT && !enabled(viewer, "explosion_sounds")) {
                    WrapperPlayServerEntitySoundEffect packet = new WrapperPlayServerEntitySoundEffect(event);
                    if (isExplosionSound(soundName(packet.getSound() == null ? null : packet.getSound().getSoundId().toString()))) event.setCancelled(true);
                }
            }
        };
        PacketEvents.getAPI().getEventManager().registerListener(listener);
    }

    private boolean enabled(Player player, String key) {
        return SettingsManager.preferenceEnabled(player.getUniqueId(), key, true);
    }

    private boolean isExplosionParticle(String particle) {
        return particle.endsWith("explosion") || particle.endsWith("explosion_emitter");
    }

    private String soundName(String sound) { return sound == null ? "" : sound.toLowerCase(Locale.ROOT); }

    private boolean isExplosionSound(String sound) {
        return sound.contains("explode") || sound.contains("explosion") || sound.contains("tnt");
    }

    @Override public void close() { PacketEvents.getAPI().getEventManager().unregisterListener(listener); }
}
