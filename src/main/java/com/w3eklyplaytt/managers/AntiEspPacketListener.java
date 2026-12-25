package com.w3eklyplaytt.managers;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.chunk.TileEntity;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockEntityData;
import com.github.retrooper.packetevents.util.Vector3i;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

final class AntiEspPacketListener extends PacketListenerAbstract {
    private final AntiEspManager plugin;
    private final ConcurrentHashMap<String, BlockIds> idCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ConcurrentHashMap<Integer, String>> typeCache = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<UUID, ConcurrentHashMap<BlockKey, MaskedBlock>> masked = new ConcurrentHashMap<>();

    AntiEspPacketListener(AntiEspManager plugin) {
        this.plugin = plugin;
    }

    void clearMaterialCache() {
        idCache.clear();
        typeCache.clear();
    }

    void removePlayer(UUID playerId) {
        masked.remove(playerId);
    }

    boolean isMaskedFor(Player player, org.bukkit.block.Block block) {
        AntiEspManager.PlayerSnapshot state = plugin.snapshot(player.getUniqueId());
        if (!shouldMask(state)) return false;
        ConcurrentHashMap<BlockKey, MaskedBlock> blocks = masked.get(player.getUniqueId());
        return blocks != null && blocks.containsKey(new BlockKey(block.getWorld().getName(),
                block.getX(), block.getY(), block.getZ()));
    }

    void resendDisguise(Player player, org.bukkit.block.Block block) {
        ConcurrentHashMap<BlockKey, MaskedBlock> blocks = masked.get(player.getUniqueId());
        if (blocks == null) return;
        MaskedBlock disguised = blocks.get(new BlockKey(block.getWorld().getName(),
                block.getX(), block.getY(), block.getZ()));
        if (disguised == null) return;
        ClientVersion version = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
        PacketEvents.getAPI().getPlayerManager().sendPacket(player, new WrapperPlayServerBlockChange(
                new Vector3i(block.getX(), block.getY(), block.getZ()),
                WrappedBlockState.getByGlobalId(version, disguised.fakeId())));
    }

    void onPlayerStateChange(Player player, AntiEspManager.PlayerSnapshot previous, AntiEspManager.PlayerSnapshot current) {
        ConcurrentHashMap<BlockKey, MaskedBlock> blocks = masked.get(player.getUniqueId());
        if (blocks == null || blocks.isEmpty()) return;
        boolean wasMasked = shouldMask(previous);
        boolean nowMasked = shouldMask(current);
        if (wasMasked == nowMasked && previous.worldName().equals(current.worldName())) return;
        ClientVersion version = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
        for (var entry : blocks.entrySet()) {
            BlockKey position = entry.getKey();
            if (!position.world().equals(current.worldName())) continue;
            int blockId = nowMasked ? entry.getValue().fakeId() : entry.getValue().realId();
            WrapperPlayServerBlockChange update = new WrapperPlayServerBlockChange(
                    new Vector3i(position.x(), position.y(), position.z()),
                    WrappedBlockState.getByGlobalId(version, blockId));
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, update);
        }
    }

    void refreshPlayer(Player player, AntiEspManager.PlayerSnapshot current) {
        ConcurrentHashMap<BlockKey, MaskedBlock> blocks = masked.get(player.getUniqueId());
        if (blocks == null || blocks.isEmpty()) return;
        ClientVersion version = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
        boolean showFake = shouldMask(current);
        for (var entry : blocks.entrySet()) {
            BlockKey position = entry.getKey();
            if (!position.world().equals(current.worldName())) continue;
            MaskedBlock old = entry.getValue();
            int fakeId = old.fakeId();
            if (showFake) {
                fakeId = WrappedBlockState.getByString(version, "minecraft:" + plugin.randomDisguise()).getGlobalId();
                blocks.replace(position, new MaskedBlock(old.realId(), fakeId));
            }
            int blockId = showFake ? fakeId : old.realId();
            PacketEvents.getAPI().getPlayerManager().sendPacket(player, new WrapperPlayServerBlockChange(
                    new Vector3i(position.x(), position.y(), position.z()), WrappedBlockState.getByGlobalId(version, blockId)));
        }
    }

    private boolean shouldMask(AntiEspManager.PlayerSnapshot state) {
        return state != null && state.enabled() && !state.bypass() && state.playerY() >= plugin.getHideBelowY();
    }

    public void onPacketSend(PacketSendEvent event) {
        if (!plugin.isEnabledForProtection() || event.getUser() == null || event.getUser().getUUID() == null) return;
        UUID playerId = event.getUser().getUUID();
        AntiEspManager.PlayerSnapshot player = plugin.snapshot(playerId);
        if (player == null || !player.enabled() || player.bypass()) return;
        if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.CHUNK_DATA) {
            disguiseChunk(event, playerId, player);
        } else if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.BLOCK_CHANGE) {
            disguiseBlockChange(event, player);
        } else if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.MULTI_BLOCK_CHANGE) {
            disguiseMultiBlockChange(event, player);
        } else if (event.getPacketType() == com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server.BLOCK_ENTITY_DATA) {
            filterBlockEntity(event, playerId, player);
        }
    }

    private void filterBlockEntity(PacketSendEvent event, UUID playerId, AntiEspManager.PlayerSnapshot player) {
        if (!shouldMask(player)) return;
        WrapperPlayServerBlockEntityData packet = new WrapperPlayServerBlockEntityData(event);
        Vector3i position = packet.getPosition();
        if (position == null) return;
        ConcurrentHashMap<BlockKey, MaskedBlock> blocks = masked.get(playerId);
        if (blocks != null && blocks.containsKey(new BlockKey(player.worldName(), position.getX(), position.getY(), position.getZ()))) {
            event.setCancelled(true);
        }
    }

    private void disguiseMultiBlockChange(PacketSendEvent event, AntiEspManager.PlayerSnapshot player) {
        WrapperPlayServerMultiBlockChange packet = new WrapperPlayServerMultiBlockChange(event);
        boolean changed = false;
        UUID playerId = event.getUser().getUUID();
        ClientVersion version = event.getUser().getClientVersion();
        boolean maskForViewer = shouldMask(player);
        for (WrapperPlayServerMultiBlockChange.EncodedBlock block : packet.getBlocks()) {
            if (block.getY() >= plugin.getHideBelowY() || block.getY() < player.minHeight()) continue;
            String type = block.getBlockState(version).getType().getName();
            BlockKey key = new BlockKey(player.worldName(), block.getX(), block.getY(), block.getZ());
            if (!plugin.isProtectedBlock(type)) {
                ConcurrentHashMap<BlockKey, MaskedBlock> playerBlocks = masked.get(playerId);
                if (playerBlocks != null) playerBlocks.remove(key);
                continue;
            }
            int realId = block.getBlockId();
            WrappedBlockState disguise = WrappedBlockState.getByString(version, "minecraft:" + plugin.randomDisguise());
            if (maskForViewer) {
                block.setBlockState(disguise);
                changed = true;
            }
            remember(playerId, key, new MaskedBlock(realId, disguise.getGlobalId()));
        }
        if (changed) packet.write();
    }

    private void disguiseChunk(PacketSendEvent event, UUID playerId, AntiEspManager.PlayerSnapshot player) {
        WrapperPlayServerChunkData packet = new WrapperPlayServerChunkData(event);
        Column column = packet.getColumn();
        if (column == null) return;
        BaseChunk[] sections = column.getChunks();
        if (sections == null || sections.length == 0) return;
        ClientVersion version = event.getUser().getClientVersion();
        BlockIds ids = idsFor(version);
        int[] disguiseIds = ids.disguiseIds();
        boolean maskForViewer = shouldMask(player);
        int lowestSection = player.minHeight() >> 4;
        Set<Integer> changedSections = new HashSet<>();
        Set<BlockKey> maskedInChunk = new HashSet<>();
        for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
            BaseChunk section = sections[sectionIndex];
            if (section == null || section.isEmpty()) continue;
            int sectionY = lowestSection + sectionIndex;
            for (int localY = 0; localY < 16; localY++) {
                int worldY = (sectionY << 4) + localY;
                if (worldY >= plugin.getHideBelowY() || worldY < player.minHeight()) continue;
                for (int localZ = 0; localZ < 16; localZ++) {
                    for (int localX = 0; localX < 16; localX++) {
                        int oldId = section.getBlockId(localX, localY, localZ);
                        if (!isProtectedState(version, oldId)) continue;
                        BlockKey key = new BlockKey(player.worldName(), (column.getX() << 4) + localX, worldY,
                                (column.getZ() << 4) + localZ);
                        if (isExposedToAir(sections, lowestSection, localX, worldY, localZ, version)) {
                            ConcurrentHashMap<BlockKey, MaskedBlock> playerBlocks = masked.get(playerId);
                            if (playerBlocks != null) playerBlocks.remove(key);
                            continue;
                        }
                        {
                            int fakeId = disguiseIds[ThreadLocalRandom.current().nextInt(disguiseIds.length)];
                            if (maskForViewer) {
                                section.set(localX, localY, localZ, fakeId);
                                changedSections.add(sectionIndex);
                            }
                            if (maskForViewer) maskedInChunk.add(key);
                            masked.computeIfAbsent(playerId, ignored -> new ConcurrentHashMap<>())
                                    .put(key, new MaskedBlock(oldId, fakeId));
                        }
                    }
                }
            }
        }
        if (changedSections.isEmpty()) return;
        TileEntity[] tileEntities = column.getTileEntities();
        if (tileEntities != null && tileEntities.length > 0) {
            ArrayList<TileEntity> filtered = new ArrayList<>(tileEntities.length);
            for (TileEntity tile : tileEntities) {
                if (tile.getY() >= plugin.getHideBelowY()) filtered.add(tile);
                else if (!maskedInChunk.contains(new BlockKey(player.worldName(), (column.getX() << 4) + (tile.getX() & 15),
                        tile.getY(), (column.getZ() << 4) + (tile.getZ() & 15)))) filtered.add(tile);
            }
            if (filtered.size() != tileEntities.length) {
                Column safeColumn = copyWithoutTileEntities(column, sections, filtered.toArray(new TileEntity[0]));
                if (safeColumn != null) packet.setColumn(safeColumn);
            }
        }
        packet.write();
    }

    private Column copyWithoutTileEntities(Column column, BaseChunk[] sections, TileEntity[] filtered) {
        try {
            if (PacketEvents.getAPI().getServerManager().getVersion().isNewerThanOrEquals(
                    com.github.retrooper.packetevents.manager.server.ServerVersion.V_1_21_5)) {
                return new Column(column.getX(), column.getZ(), column.isFullChunk(), sections, filtered, column.getHeightmaps());
            }
            return new Column(column.getX(), column.getZ(), column.isFullChunk(), sections, filtered,
                    column.getHeightMaps(), column.getBiomeDataBytes());
        } catch (RuntimeException exception) {
            plugin.getLogger().warning("Could not remove hidden block-entity data from a chunk: " + exception.getMessage());
            return null;
        }
    }

    private void disguiseBlockChange(PacketSendEvent event, AntiEspManager.PlayerSnapshot player) {
        WrapperPlayServerBlockChange packet = new WrapperPlayServerBlockChange(event);
        int y = packet.getBlockPosition().getY();
        if (y >= plugin.getHideBelowY() || y < player.minHeight()) return;
        int x = packet.getBlockPosition().getX();
        int z = packet.getBlockPosition().getZ();
        BlockKey key = new BlockKey(player.worldName(), x, y, z);
        String type = packet.getBlockState().getType().getName();
        int realId = packet.getBlockId();
        ConcurrentHashMap<BlockKey, MaskedBlock> playerBlocks = masked.get(event.getUser().getUUID());
        if (plugin.isProtectedBlock(type)) {
            WrappedBlockState disguise = WrappedBlockState.getByString(event.getUser().getClientVersion(), "minecraft:" + plugin.randomDisguise());
            if (shouldMask(player)) {
                packet.setBlockState(disguise);
                packet.write();
            }
            remember(event.getUser().getUUID(), key, new MaskedBlock(realId, disguise.getGlobalId()));
        } else if (playerBlocks != null) {
            playerBlocks.remove(key);
        }
    }

    private BlockIds idsFor(ClientVersion version) {
        String key = version.name();
        return idCache.computeIfAbsent(key, ignored -> {
            var disguiseNames = plugin.disguiseBlocks();
            int[] disguiseIds = new int[Math.max(1, disguiseNames.size())];
            if (disguiseNames.isEmpty()) disguiseIds[0] = WrappedBlockState.getByString(version, "minecraft:stone").getGlobalId();
            else for (int i = 0; i < disguiseNames.size(); i++) {
                disguiseIds[i] = WrappedBlockState.getByString(version, "minecraft:" + disguiseNames.get(i)).getGlobalId();
            }
            return new BlockIds(disguiseIds);
        });
    }

    private boolean isProtectedState(ClientVersion version, int blockId) {
        String cacheKey = version.name();
        String key = typeCache.computeIfAbsent(cacheKey, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(blockId, id -> WrappedBlockState.getByGlobalId(version, id).getType().getName());
        return plugin.isProtectedBlock(key);
    }

    /** Leave ores and containers visible when a cave/opening already exposes them naturally. */
    private boolean isExposedToAir(BaseChunk[] sections, int lowestSection, int x, int y, int z, ClientVersion version) {
        return (x > 0 && isAir(sections, lowestSection, x - 1, y, z, version))
                || (x < 15 && isAir(sections, lowestSection, x + 1, y, z, version))
                || isAir(sections, lowestSection, x, y - 1, z, version)
                || isAir(sections, lowestSection, x, y + 1, z, version)
                || (z > 0 && isAir(sections, lowestSection, x, y, z - 1, version))
                || (z < 15 && isAir(sections, lowestSection, x, y, z + 1, version));
    }

    private boolean isAir(BaseChunk[] sections, int lowestSection, int x, int y, int z, ClientVersion version) {
        int sectionIndex = (y >> 4) - lowestSection;
        if (sectionIndex < 0 || sectionIndex >= sections.length) return true;
        BaseChunk section = sections[sectionIndex];
        if (section == null) return true;
        int blockId = section.getBlockId(x, y & 15, z);
        String type = typeName(version, blockId);
        return type.endsWith("_air") || type.equals("air");
    }

    private String typeName(ClientVersion version, int blockId) {
        String cacheKey = version.name();
        return typeCache.computeIfAbsent(cacheKey, ignored -> new ConcurrentHashMap<>())
                .computeIfAbsent(blockId, id -> WrappedBlockState.getByGlobalId(version, id).getType().getName());
    }

    private void remember(UUID playerId, BlockKey key, MaskedBlock block) {
        ConcurrentHashMap<BlockKey, MaskedBlock> blocks = masked.computeIfAbsent(playerId, ignored -> new ConcurrentHashMap<>());
        blocks.put(key, block);
        if (blocks.size() > 32768) {
            var iterator = blocks.keySet().iterator();
            for (int i = 0; i < 4096 && iterator.hasNext(); i++) blocks.remove(iterator.next());
        }
    }

    private boolean contains(int[] values, int search) {
        for (int value : values) if (value == search) return true;
        return false;
    }

    private record BlockIds(int[] disguiseIds) { }
    private record BlockKey(String world, int x, int y, int z) { }
    private record MaskedBlock(int realId, int fakeId) { }
}
