package com.extrarawstyle.veinminerplus;

import java.util.Optional;
import java.util.function.Supplier;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.NetworkDirection;
import net.minecraftforge.network.simple.SimpleChannel;

public final class NetworkHandler {
    private static final String PROTOCOL_VERSION = "13";
    static final int MAX_WHITELIST_TEXT_LENGTH = 4096;
    static final int MAX_CONFIG_SNAPSHOT_TEXT_LENGTH =
            Config.MAX_WHITELIST_ENTRIES * (Config.MAX_WHITELIST_ENTRY_LENGTH + 1);
    private static int packetId;
    private static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "main"),
            () -> PROTOCOL_VERSION,
            PROTOCOL_VERSION::equals,
            PROTOCOL_VERSION::equals);

    private NetworkHandler() {
    }

    static void register() {
        CHANNEL.registerMessage(packetId++, KeyStatePayload.class,
                (payload, buffer) -> {
                    buffer.writeBoolean(payload.held());
                    buffer.writeBoolean(payload.bypassAeStorage());
                },
                buffer -> new KeyStatePayload(buffer.readBoolean(), buffer.readBoolean()),
                NetworkHandler::handleKeyState,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, ModeChangePayload.class,
                (payload, buffer) -> buffer.writeVarInt(payload.mode()),
                buffer -> new ModeChangePayload(buffer.readVarInt()),
                NetworkHandler::handleModeChange,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, ConfigRequestPayload.class,
                (payload, buffer) -> {
                },
                buffer -> new ConfigRequestPayload(),
                NetworkHandler::handleConfigRequest,
                Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, ConfigSnapshotPayload.class,
                NetworkHandler::writeConfigSnapshot, NetworkHandler::readConfigSnapshot,
                NetworkHandler::handleConfigSnapshot, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(packetId++, ConfigUpdatePayload.class,
                NetworkHandler::writeConfigUpdate, NetworkHandler::readConfigUpdate,
                NetworkHandler::handleConfigUpdate, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, BlastRadiusReducedPayload.class,
                (payload, buffer) -> {
                    buffer.writeDouble(payload.tps());
                    buffer.writeVarInt(payload.oldDistance());
                    buffer.writeVarInt(payload.newDistance());
                },
                buffer -> new BlastRadiusReducedPayload(buffer.readDouble(), buffer.readVarInt(), buffer.readVarInt()),
                NetworkHandler::handleBlastRadiusReduced, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(packetId++, BlacklistSyncPayload.class,
                (payload, buffer) -> buffer.writeUtf(payload.blockBlacklist(), MAX_CONFIG_SNAPSHOT_TEXT_LENGTH),
                buffer -> new BlacklistSyncPayload(buffer.readUtf(MAX_CONFIG_SNAPSHOT_TEXT_LENGTH)),
                NetworkHandler::handleBlacklistSync, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(packetId++, BlastDropTargetRequestPayload.class,
                (payload, buffer) -> buffer.writeVarInt(payload.mode()),
                buffer -> new BlastDropTargetRequestPayload(buffer.readVarInt()),
                NetworkHandler::handleBlastDropTargetRequest, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, BlastDropTargetSnapshotPayload.class,
                (payload, buffer) -> {
                    buffer.writeVarInt(payload.mode());
                    buffer.writeLong(payload.target());
                },
                buffer -> new BlastDropTargetSnapshotPayload(buffer.readVarInt(), buffer.readLong()),
                NetworkHandler::handleBlastDropTargetSnapshot, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
        CHANNEL.registerMessage(packetId++, BlastDropTargetUpdatePayload.class,
                (payload, buffer) -> {
                    buffer.writeVarInt(payload.mode());
                    buffer.writeLong(payload.target());
                },
                buffer -> new BlastDropTargetUpdatePayload(buffer.readVarInt(), buffer.readLong()),
                NetworkHandler::handleBlastDropTargetUpdate, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, BlastStopPayload.class,
                (payload, buffer) -> {
                },
                buffer -> new BlastStopPayload(),
                NetworkHandler::handleBlastStop, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, RegionSelectPayload.class,
                (payload, buffer) -> {
                    buffer.writeLong(payload.first());
                    buffer.writeLong(payload.second());
                },
                buffer -> new RegionSelectPayload(buffer.readLong(), buffer.readLong()),
                NetworkHandler::handleRegionSelect, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, RegionControlPayload.class,
                (payload, buffer) -> {
                    buffer.writeVarInt(payload.action());
                    buffer.writeBoolean(payload.autoSkip());
                    buffer.writeByte(payload.targetSlot());
                    if (payload.targetSlot() == Replacement.BACKPACK) buffer.writeItem(payload.savedTarget());
                },
                buffer -> {
                    int action = buffer.readVarInt();
                    boolean skip = buffer.readBoolean();
                    int slot = buffer.readByte();
                    return new RegionControlPayload(action, skip, slot,
                            slot == Replacement.BACKPACK ? buffer.readItem() : ItemStack.EMPTY);
                },
                NetworkHandler::handleRegionControl, Optional.of(NetworkDirection.PLAY_TO_SERVER));
        CHANNEL.registerMessage(packetId++, RegionStatusPayload.class,
                (payload, buffer) -> {
                    buffer.writeVarInt(payload.phase());
                    buffer.writeLong(payload.min());
                    buffer.writeLong(payload.max());
                    buffer.writeBoolean(payload.hasPaused());
                    if (payload.hasPaused()) {
                        buffer.writeLong(payload.paused());
                    }
                },
                buffer -> {
                    int phase = buffer.readVarInt();
                    long min = buffer.readLong();
                    long max = buffer.readLong();
                    boolean hasPaused = buffer.readBoolean();
                    return new RegionStatusPayload(phase, min, max, hasPaused,
                            hasPaused ? buffer.readLong() : 0L);
                },
                NetworkHandler::handleRegionStatus, Optional.of(NetworkDirection.PLAY_TO_CLIENT));
    }

    static void sendKeyState(boolean held, boolean bypassAeStorage) {
        CHANNEL.sendToServer(new KeyStatePayload(held, bypassAeStorage));
    }

    static void sendModeChange(ChainMode mode) {
        CHANNEL.sendToServer(new ModeChangePayload(mode.id()));
    }

    static void requestBlastDropTarget(ChainMode mode) {
        CHANNEL.sendToServer(new BlastDropTargetRequestPayload(mode.id()));
    }

    static void sendBlastDropTargetUpdate(ChainMode mode, long target) {
        CHANNEL.sendToServer(new BlastDropTargetUpdatePayload(mode.id(), target));
    }

    static void sendBlastStop() {
        CHANNEL.sendToServer(new BlastStopPayload());
    }

    static void sendRegionSelect(net.minecraft.core.BlockPos first, net.minecraft.core.BlockPos second) {
        CHANNEL.sendToServer(new RegionSelectPayload(first.asLong(), second.asLong()));
    }

    static void sendRegionControl(int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) {
        CHANNEL.sendToServer(new RegionControlPayload(action, autoSkip, targetSlot, savedTarget));
    }

    static void sendRegionStatus(ServerPlayer player, RegionPhase phase,
            net.minecraft.core.BlockPos min, net.minecraft.core.BlockPos max,
            net.minecraft.core.BlockPos pausedPos) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new RegionStatusPayload(phase.id(), min.asLong(), max.asLong(),
                        pausedPos != null, pausedPos == null ? 0L : pausedPos.asLong()));
    }

    static void openConfigScreen(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), ConfigSnapshotPayload.current(player));
    }

    static void sendConfigUpdate(ConfigUpdatePayload payload) {
        CHANNEL.sendToServer(payload);
    }

    static void sendBlastRadiusReduced(ServerPlayer player, double tps, int oldDistance, int newDistance) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                new BlastRadiusReducedPayload(tps, oldDistance, newDistance));
    }

    static void sendBlacklistSync(ServerPlayer player) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), new BlacklistSyncPayload(Config.blacklistText()));
    }

    private static void broadcastBlacklist() {
        CHANNEL.send(PacketDistributor.ALL.noArg(), new BlacklistSyncPayload(Config.blacklistText()));
    }

    private static void handleBlacklistSync(BlacklistSyncPayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> VeinMinerPlusClient.setBlacklist(payload.blockBlacklist()));
        context.setPacketHandled(true);
    }

    private static void handleKeyState(KeyStatePayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null) {
                ChainEvents.setKeyHeld(player, payload.held(), payload.bypassAeStorage());
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleModeChange(ModeChangePayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null) {
                ChainEvents.setMode(player, payload.mode());
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleBlastDropTargetRequest(BlastDropTargetRequestPayload payload,
            Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            ChainMode mode = ChainMode.fromOrdinal(payload.mode());
            if (player != null && mode.isBlast()) {
                ChainEvents.stopAutomaticBlast(player);
                CHANNEL.send(PacketDistributor.PLAYER.with(() -> player),
                        new BlastDropTargetSnapshotPayload(mode.id(), BlastDropSettings.getTarget(player, mode)));
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleBlastDropTargetSnapshot(BlastDropTargetSnapshotPayload payload,
            Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> VeinMinerPlusClient.openBlastDropTargetScreen(
                ChainMode.fromOrdinal(payload.mode()), payload.target()));
        context.setPacketHandled(true);
    }

    private static void handleBlastDropTargetUpdate(BlastDropTargetUpdatePayload payload,
            Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            ChainMode mode = ChainMode.fromOrdinal(payload.mode());
            if (player != null && mode.isBlast() && payload.target() >= 0) {
                BlastDropSettings.setTarget(player, mode, payload.target());
                player.displayClientMessage(Component.translatable(
                        "message.veinminerplus.blast_target_saved",
                        Component.translatable(mode.translationKey()), payload.target()), true);
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleBlastStop(BlastStopPayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null) {
                ChainEvents.stopAutomaticBlast(player);
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleRegionSelect(RegionSelectPayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null) {
                ChainEvents.selectRegion(player, net.minecraft.core.BlockPos.of(payload.first()),
                        net.minecraft.core.BlockPos.of(payload.second()));
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleRegionControl(RegionControlPayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null) {
                ChainEvents.controlRegion(player, payload.action(), payload.autoSkip(), payload.targetSlot(), payload.savedTarget());
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleRegionStatus(RegionStatusPayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> RegionClientState.setActiveRegion(RegionPhase.fromId(payload.phase()),
                net.minecraft.core.BlockPos.of(payload.min()), net.minecraft.core.BlockPos.of(payload.max()),
                payload.hasPaused() ? net.minecraft.core.BlockPos.of(payload.paused()) : null));
        context.setPacketHandled(true);
    }

    private static void handleConfigSnapshot(ConfigSnapshotPayload payload,
            Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> VeinMinerPlusClient.openConfigScreen(payload));
        context.setPacketHandled(true);
    }

    private static void handleBlastRadiusReduced(BlastRadiusReducedPayload payload,
            Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> VeinMinerPlusClient.showBlastRadiusReduced(
                payload.tps(), payload.oldDistance(), payload.newDistance()));
        context.setPacketHandled(true);
    }

    private static void handleConfigUpdate(ConfigUpdatePayload payload, Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player != null && player.hasPermissions(2)) {
                Config.MAX_NORMAL_BLOCKS.set(Mth.clamp(payload.maxNormalBlocks(), 32, Integer.MAX_VALUE));
                Config.MAX_NORMAL_BLOCKS_PER_TICK.set(Mth.clamp(payload.maxNormalBlocksPerTick(), 1, Integer.MAX_VALUE));
                Config.MAX_BLAST_BLOCKS.set(Mth.clamp(payload.maxBlastBlocks(), 32, Integer.MAX_VALUE));
                Config.MAX_BLAST_BLOCKS_PER_TICK.set(Mth.clamp(payload.maxBlastBlocksPerTick(), 1, Integer.MAX_VALUE));
                Config.MAX_REGION_BLOCKS_PER_TICK.set(Mth.clamp(payload.maxRegionBlocksPerTick(), 1, Integer.MAX_VALUE));
                Config.MAX_REPLACE_BLOCKS_PER_TICK.set(Mth.clamp(payload.maxReplaceBlocksPerTick(), 1, Integer.MAX_VALUE));
                Config.BLAST_SEARCH_DISTANCE.set(Mth.clamp(payload.blastSearchDistance(), 3, Integer.MAX_VALUE));
                Config.BLAST_CHUNK_SCANS_PER_TICK.set(Mth.clamp(payload.blastChunkScansPerTick(), 1,
                        Config.MAX_BLAST_CHUNK_SCANS_PER_TICK));
                Config.BLAST_LOW_TPS_THRESHOLD.set(Mth.clamp(payload.blastLowTpsThreshold(), 5, 20));
                Config.BLAST_MANHATTAN.set(payload.blastManhattan());
                Config.BLAST_AUTO_REDUCE_RADIUS.set(payload.blastAutoReduceRadius());
                Config.CONSUME_HUNGER.set(payload.consumeHunger());
                Config.CLEAR_FLUIDS.set(payload.clearFluids());
                Config.AE_TERMINAL_INSERT.set(payload.aeTerminalInsert());
                Config.BLOCK_WHITELIST.set(Config.parseWhitelistText(payload.blockWhitelist()));
                Config.BLOCK_BLACKLIST.set(Config.parseWhitelistText(payload.blockBlacklist()));
                Config.DEFAULT_MODE.set(Mth.clamp(payload.mode(), 0, ChainMode.values().length - 1));
                ChainEvents.setMode(player, payload.mode());
                Config.SPEC.save();
                broadcastBlacklist();
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "message.veinminerplus.config_saved"), false);
            }
        });
        context.setPacketHandled(true);
    }

    private static void handleConfigRequest(ConfigRequestPayload payload,
            Supplier<NetworkEvent.Context> supplier) {
        NetworkEvent.Context context = supplier.get();
        context.enqueueWork(() -> {
            ServerPlayer player = context.getSender();
            if (player == null) {
                return;
            }
            if (player.hasPermissions(2)) {
                openConfigScreen(player);
            } else {
                player.displayClientMessage(Component.translatable(
                        "message.veinminerplus.config_permission"), true);
            }
        });
        context.setPacketHandled(true);
    }

    private record KeyStatePayload(boolean held, boolean bypassAeStorage) {
    }

    private record ModeChangePayload(int mode) {
    }

    private record ConfigRequestPayload() {
    }

    private record BlastRadiusReducedPayload(double tps, int oldDistance, int newDistance) {
    }

    private record BlacklistSyncPayload(String blockBlacklist) {
    }

    private record BlastDropTargetRequestPayload(int mode) {
    }

    private record BlastDropTargetSnapshotPayload(int mode, long target) {
    }

    private record BlastDropTargetUpdatePayload(int mode, long target) {
    }

    private record BlastStopPayload() {
    }

    private record RegionSelectPayload(long first, long second) {
    }

    private record RegionControlPayload(int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) {
    }

    private record RegionStatusPayload(int phase, long min, long max, boolean hasPaused, long paused) {
    }

    public record ConfigSnapshotPayload(int maxNormalBlocks, int maxNormalBlocksPerTick,
            int maxBlastBlocks, int maxBlastBlocksPerTick, int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance,
            int blastChunkScansPerTick, int blastLowTpsThreshold, boolean blastManhattan,
            boolean blastAutoReduceRadius,
            boolean consumeHunger, boolean clearFluids, boolean aeTerminalInsert, int mode,
            String blockWhitelist, String blockBlacklist) {
        static ConfigSnapshotPayload current(ServerPlayer player) {
            return new ConfigSnapshotPayload(Config.MAX_NORMAL_BLOCKS.get(), Config.MAX_NORMAL_BLOCKS_PER_TICK.get(),
                    Config.MAX_BLAST_BLOCKS.get(), Config.MAX_BLAST_BLOCKS_PER_TICK.get(),
                    Config.MAX_REGION_BLOCKS_PER_TICK.get(), Config.MAX_REPLACE_BLOCKS_PER_TICK.get(),
                    Config.BLAST_SEARCH_DISTANCE.get(), Config.BLAST_CHUNK_SCANS_PER_TICK.get(),
                    Config.BLAST_LOW_TPS_THRESHOLD.get(),
                    Config.BLAST_MANHATTAN.get(), Config.BLAST_AUTO_REDUCE_RADIUS.get(),
                    Config.CONSUME_HUNGER.get(), Config.CLEAR_FLUIDS.get(), Config.AE_TERMINAL_INSERT.get(),
                    ChainEvents.getMode(player).id(),
                    Config.whitelistText(),
                    Config.blacklistText());
        }
    }

    public record ConfigUpdatePayload(int maxNormalBlocks, int maxNormalBlocksPerTick,
            int maxBlastBlocks, int maxBlastBlocksPerTick, int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance,
            int blastChunkScansPerTick, int blastLowTpsThreshold, boolean blastManhattan,
            boolean blastAutoReduceRadius,
            boolean consumeHunger, boolean clearFluids, boolean aeTerminalInsert, int mode,
            String blockWhitelist, String blockBlacklist) {
    }

    private static void writeConfigSnapshot(ConfigSnapshotPayload payload, net.minecraft.network.FriendlyByteBuf buffer) {
        writeConfig(buffer, MAX_CONFIG_SNAPSHOT_TEXT_LENGTH,
                payload.maxNormalBlocks(), payload.maxNormalBlocksPerTick(), payload.maxBlastBlocks(),
                payload.maxBlastBlocksPerTick(), payload.maxRegionBlocksPerTick(),
                payload.maxReplaceBlocksPerTick(), payload.blastSearchDistance(), payload.blastChunkScansPerTick(),
                payload.blastLowTpsThreshold(),
                payload.blastManhattan(), payload.blastAutoReduceRadius(), payload.consumeHunger(),
                payload.clearFluids(), payload.aeTerminalInsert(), payload.mode(),
                payload.blockWhitelist(), payload.blockBlacklist());
    }

    private static ConfigSnapshotPayload readConfigSnapshot(net.minecraft.network.FriendlyByteBuf buffer) {
        ConfigValues values = readConfig(buffer, MAX_CONFIG_SNAPSHOT_TEXT_LENGTH);
        return new ConfigSnapshotPayload(values.maxNormalBlocks(), values.maxNormalBlocksPerTick(),
                values.maxBlastBlocks(), values.maxBlastBlocksPerTick(), values.maxRegionBlocksPerTick(),
                values.maxReplaceBlocksPerTick(), values.blastSearchDistance(),
                values.blastChunkScansPerTick(), values.blastLowTpsThreshold(), values.blastManhattan(),
                values.blastAutoReduceRadius(),
                values.consumeHunger(), values.clearFluids(), values.aeTerminalInsert(), values.mode(),
                values.blockWhitelist(),
                values.blockBlacklist());
    }

    private static void writeConfigUpdate(ConfigUpdatePayload payload, net.minecraft.network.FriendlyByteBuf buffer) {
        writeConfig(buffer, MAX_WHITELIST_TEXT_LENGTH,
                payload.maxNormalBlocks(), payload.maxNormalBlocksPerTick(), payload.maxBlastBlocks(),
                payload.maxBlastBlocksPerTick(), payload.maxRegionBlocksPerTick(),
                payload.maxReplaceBlocksPerTick(), payload.blastSearchDistance(), payload.blastChunkScansPerTick(),
                payload.blastLowTpsThreshold(),
                payload.blastManhattan(), payload.blastAutoReduceRadius(), payload.consumeHunger(),
                payload.clearFluids(), payload.aeTerminalInsert(), payload.mode(),
                payload.blockWhitelist(), payload.blockBlacklist());
    }

    private static ConfigUpdatePayload readConfigUpdate(net.minecraft.network.FriendlyByteBuf buffer) {
        ConfigValues values = readConfig(buffer, MAX_WHITELIST_TEXT_LENGTH);
        return new ConfigUpdatePayload(values.maxNormalBlocks(), values.maxNormalBlocksPerTick(),
                values.maxBlastBlocks(), values.maxBlastBlocksPerTick(), values.maxRegionBlocksPerTick(),
                values.maxReplaceBlocksPerTick(), values.blastSearchDistance(),
                values.blastChunkScansPerTick(), values.blastLowTpsThreshold(), values.blastManhattan(),
                values.blastAutoReduceRadius(),
                values.consumeHunger(), values.clearFluids(), values.aeTerminalInsert(), values.mode(),
                values.blockWhitelist(), values.blockBlacklist());
    }

    private static void writeConfig(net.minecraft.network.FriendlyByteBuf buffer, int maxTextLength, int maxNormalBlocks,
            int maxNormalBlocksPerTick, int maxBlastBlocks, int maxBlastBlocksPerTick,
            int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance, int blastChunkScansPerTick, int blastLowTpsThreshold, boolean blastManhattan,
            boolean blastAutoReduceRadius, boolean consumeHunger, boolean clearFluids, boolean aeTerminalInsert,
            int mode, String blockWhitelist, String blockBlacklist) {
        buffer.writeVarInt(maxNormalBlocks);
        buffer.writeVarInt(maxNormalBlocksPerTick);
        buffer.writeVarInt(maxBlastBlocks);
        buffer.writeVarInt(maxBlastBlocksPerTick);
        buffer.writeVarInt(maxRegionBlocksPerTick);
        buffer.writeVarInt(maxReplaceBlocksPerTick);
        buffer.writeVarInt(blastSearchDistance);
        buffer.writeVarInt(blastChunkScansPerTick);
        buffer.writeVarInt(blastLowTpsThreshold);
        buffer.writeBoolean(blastManhattan);
        buffer.writeBoolean(blastAutoReduceRadius);
        buffer.writeBoolean(consumeHunger);
        buffer.writeBoolean(clearFluids);
        buffer.writeBoolean(aeTerminalInsert);
        buffer.writeVarInt(mode);
        buffer.writeUtf(blockWhitelist == null ? "" : blockWhitelist, maxTextLength);
        buffer.writeUtf(blockBlacklist == null ? "" : blockBlacklist, maxTextLength);
    }

    private static ConfigValues readConfig(net.minecraft.network.FriendlyByteBuf buffer, int maxTextLength) {
        return new ConfigValues(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean(), buffer.readBoolean(),
                buffer.readBoolean(), buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt(),
                buffer.readUtf(maxTextLength), buffer.readUtf(maxTextLength));
    }

    private record ConfigValues(int maxNormalBlocks, int maxNormalBlocksPerTick, int maxBlastBlocks,
            int maxBlastBlocksPerTick, int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance, int blastChunkScansPerTick, int blastLowTpsThreshold,
            boolean blastManhattan, boolean blastAutoReduceRadius, boolean consumeHunger, boolean clearFluids,
            boolean aeTerminalInsert, int mode, String blockWhitelist, String blockBlacklist) {
    }
}
