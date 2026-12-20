package com.extrarawstyle.veinminerplus;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

public final class NetworkHandler {
    private static final String PROTOCOL_VERSION = "15";
    static final int MAX_WHITELIST_TEXT_LENGTH = 4096;
    static final int MAX_CONFIG_SNAPSHOT_TEXT_LENGTH =
            Config.MAX_WHITELIST_ENTRIES * (Config.MAX_WHITELIST_ENTRY_LENGTH + 1);

    private NetworkHandler() {
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        var registrar = event.registrar(PROTOCOL_VERSION);
        registrar.playToServer(KeyStatePayload.TYPE, KeyStatePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ChainEvents.setKeyHeld(
                        context.player(), payload.held(), payload.bypassAeStorage())));
        registrar.playToServer(ModeChangePayload.TYPE, ModeChangePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ChainEvents.setMode(context.player(), payload.mode())));
        registrar.playToServer(BlastStopPayload.TYPE, BlastStopPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> ChainEvents.stopAutomaticBlast(context.player())));
        registrar.playToServer(BlastTargetRequestPayload.TYPE, BlastTargetRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    ChainMode mode = ChainMode.fromOrdinal(payload.mode());
                    if (context.player() instanceof ServerPlayer player && mode.isBlast()) {
                        ChainEvents.stopAutomaticBlast(player);
                        PacketDistributor.sendToPlayer(player,
                                new BlastTargetSnapshotPayload(mode.id(), BlastDropSettings.getTarget(player, mode)));
                    }
                }));
        registrar.playToClient(BlastTargetSnapshotPayload.TYPE, BlastTargetSnapshotPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> VeinMinerPlusClient.openBlastTargetScreen(
                        payload.mode(), payload.target())));
        registrar.playToServer(BlastTargetUpdatePayload.TYPE, BlastTargetUpdatePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    ChainMode mode = ChainMode.fromOrdinal(payload.mode());
                    if (context.player() instanceof ServerPlayer player && mode.isBlast() && payload.target() >= 0L) {
                        BlastDropSettings.setTarget(player, mode, payload.target());
                        player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                                "message.veinminerplus.blast_target_saved"), true);
                    }
                }));
        registrar.playToServer(ConfigRequestPayload.TYPE, ConfigRequestPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        if (player.hasPermissions(2)) {
                            openConfigScreen(player);
                        } else {
                            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                                    "message.veinminerplus.config_permission"), true);
                        }
                    }
                }));
        registrar.playToClient(ConfigSnapshotPayload.TYPE, ConfigSnapshotPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> VeinMinerPlusClient.openConfigScreen(payload)));
        registrar.playToClient(BlacklistSyncPayload.TYPE, BlacklistSyncPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> VeinMinerPlusClient.syncBlacklist(
                        payload.blockBlacklist())));
        registrar.playToClient(BlastRadiusReducedPayload.TYPE, BlastRadiusReducedPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> VeinMinerPlusClient.showBlastRadiusReduced(
                        payload.tps(), payload.oldDistance(), payload.newDistance())));
        registrar.playToServer(ConfigUpdatePayload.TYPE, ConfigUpdatePayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player && player.hasPermissions(2)) {
                        applyConfig(player, payload);
                    }
                }));
        registrar.playToServer(RegionSelectPayload.TYPE, RegionSelectPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        ChainEvents.selectRegion(player, BlockPos.of(payload.first()), BlockPos.of(payload.second()));
                    }
                }));
        registrar.playToServer(RegionControlPayload.TYPE, RegionControlPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof ServerPlayer player) {
                        ChainEvents.controlRegion(player, payload.action(), payload.autoSkip(), payload.targetSlot(), payload.savedTarget());
                    }
                }));
        registrar.playToClient(RegionStatusPayload.TYPE, RegionStatusPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> RegionClientState.setActiveRegion(
                        RegionPhase.fromId(payload.phase()), BlockPos.of(payload.min()),
                        BlockPos.of(payload.max()),
                        payload.hasPaused() ? BlockPos.of(payload.paused()) : null)));
    }

    static void sendKeyState(boolean held, boolean bypassAeStorage) {
        PacketDistributor.sendToServer(new KeyStatePayload(held, bypassAeStorage));
    }

    static void sendModeChange(ChainMode mode) {
        PacketDistributor.sendToServer(new ModeChangePayload(mode.id()));
    }

    static void sendBlastStop() {
        PacketDistributor.sendToServer(new BlastStopPayload());
    }

    static void sendBlastTargetRequest(ChainMode mode) {
        PacketDistributor.sendToServer(new BlastTargetRequestPayload(mode.id()));
    }

    static void sendBlastTargetUpdate(ChainMode mode, long target) {
        PacketDistributor.sendToServer(new BlastTargetUpdatePayload(mode.id(), target));
    }

    static void openConfigScreen(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, ConfigSnapshotPayload.current(player));
    }

    static void syncBlacklist(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new BlacklistSyncPayload(Config.blacklistText()));
    }

    static void broadcastBlacklist() {
        PacketDistributor.sendToAllPlayers(new BlacklistSyncPayload(Config.blacklistText()));
    }

    static void sendConfigUpdate(ConfigUpdatePayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    static void sendBlastRadiusReduced(ServerPlayer player, double tps, int oldDistance, int newDistance) {
        PacketDistributor.sendToPlayer(player, new BlastRadiusReducedPayload(tps, oldDistance, newDistance));
    }

    static void sendRegionSelect(BlockPos first, BlockPos second) {
        PacketDistributor.sendToServer(new RegionSelectPayload(first.asLong(), second.asLong()));
    }

    static void sendRegionControl(int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) {
        PacketDistributor.sendToServer(new RegionControlPayload(action, autoSkip, targetSlot, savedTarget));
    }

    static void sendRegionStatus(ServerPlayer player, RegionPhase phase, BlockPos min, BlockPos max,
            BlockPos pausedPos) {
        PacketDistributor.sendToPlayer(player, new RegionStatusPayload(phase.id(), min.asLong(), max.asLong(),
                pausedPos != null, pausedPos == null ? 0L : pausedPos.asLong()));
    }

    private static void applyConfig(ServerPlayer player, ConfigUpdatePayload payload) {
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
        Config.BLOCK_WHITELIST.set(Config.parseWhitelistText(payload.blockWhitelist()));
        Config.BLOCK_BLACKLIST.set(Config.parseWhitelistText(payload.blockBlacklist()));
        Config.DEFAULT_MODE.set(Mth.clamp(payload.mode(), 0, ChainMode.values().length - 1));
        ChainEvents.setMode(player, payload.mode());
        Config.SPEC.save();
        broadcastBlacklist();
        player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                "message.veinminerplus.config_saved"), false);
    }

    public record KeyStatePayload(boolean held, boolean bypassAeStorage) implements CustomPacketPayload {
        public static final Type<KeyStatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "key_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, KeyStatePayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                    buffer.writeBoolean(payload.held);
                    buffer.writeBoolean(payload.bypassAeStorage);
                },
                buffer -> new KeyStatePayload(buffer.readBoolean(), buffer.readBoolean()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ModeChangePayload(int mode) implements CustomPacketPayload {
        public static final Type<ModeChangePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "mode_change"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ModeChangePayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> buffer.writeVarInt(payload.mode),
                buffer -> new ModeChangePayload(buffer.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record BlastStopPayload() implements CustomPacketPayload {
        public static final Type<BlastStopPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "blast_stop"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BlastStopPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                },
                buffer -> new BlastStopPayload());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record BlastTargetRequestPayload(int mode) implements CustomPacketPayload {
        public static final Type<BlastTargetRequestPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "blast_target_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BlastTargetRequestPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> buffer.writeVarInt(payload.mode()),
                buffer -> new BlastTargetRequestPayload(buffer.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record BlastTargetSnapshotPayload(int mode, long target) implements CustomPacketPayload {
        public static final Type<BlastTargetSnapshotPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "blast_target_snapshot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BlastTargetSnapshotPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                    buffer.writeVarInt(payload.mode());
                    buffer.writeLong(payload.target());
                },
                buffer -> new BlastTargetSnapshotPayload(buffer.readVarInt(), buffer.readLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record BlastTargetUpdatePayload(int mode, long target) implements CustomPacketPayload {
        public static final Type<BlastTargetUpdatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "blast_target_update"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BlastTargetUpdatePayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                    buffer.writeVarInt(payload.mode());
                    buffer.writeLong(payload.target());
                },
                buffer -> new BlastTargetUpdatePayload(buffer.readVarInt(), buffer.readLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ConfigRequestPayload() implements CustomPacketPayload {
        public static final Type<ConfigRequestPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "config_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ConfigRequestPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                },
                buffer -> new ConfigRequestPayload());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ConfigSnapshotPayload(int maxNormalBlocks, int maxNormalBlocksPerTick,
            int maxBlastBlocks, int maxBlastBlocksPerTick, int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance,
            int blastChunkScansPerTick, int blastLowTpsThreshold, boolean blastManhattan,
            boolean blastAutoReduceRadius,
            boolean consumeHunger, boolean clearFluids, int mode, String blockWhitelist,
            String blockBlacklist) implements CustomPacketPayload {
        public static final Type<ConfigSnapshotPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "config_snapshot"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ConfigSnapshotPayload> STREAM_CODEC = StreamCodec.of(
                NetworkHandler::writeConfigSnapshot, NetworkHandler::readConfigSnapshot);

        static ConfigSnapshotPayload current(ServerPlayer player) {
            return new ConfigSnapshotPayload(Config.MAX_NORMAL_BLOCKS.getAsInt(),
                    Config.MAX_NORMAL_BLOCKS_PER_TICK.getAsInt(), Config.MAX_BLAST_BLOCKS.getAsInt(),
                    Config.MAX_BLAST_BLOCKS_PER_TICK.getAsInt(), Config.MAX_REGION_BLOCKS_PER_TICK.getAsInt(),
                    Config.MAX_REPLACE_BLOCKS_PER_TICK.getAsInt(), Config.BLAST_SEARCH_DISTANCE.getAsInt(),
                    Config.BLAST_CHUNK_SCANS_PER_TICK.getAsInt(),
                    Config.BLAST_LOW_TPS_THRESHOLD.getAsInt(), Config.BLAST_MANHATTAN.getAsBoolean(),
                    Config.BLAST_AUTO_REDUCE_RADIUS.getAsBoolean(), Config.CONSUME_HUNGER.getAsBoolean(),
                    Config.CLEAR_FLUIDS.getAsBoolean(),
                    ChainEvents.getMode(player).id(), Config.whitelistText(), Config.blacklistText());
        }

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record RegionSelectPayload(long first, long second) implements CustomPacketPayload {
        public static final Type<RegionSelectPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "region_select"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RegionSelectPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                    buffer.writeLong(payload.first());
                    buffer.writeLong(payload.second());
                },
                buffer -> new RegionSelectPayload(buffer.readLong(), buffer.readLong()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record RegionControlPayload(int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) implements CustomPacketPayload {
        public static final Type<RegionControlPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "region_control"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RegionControlPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                    buffer.writeVarInt(payload.action());
                    buffer.writeBoolean(payload.autoSkip());
                    buffer.writeByte(payload.targetSlot());
                    if (payload.targetSlot() == Replacement.BACKPACK) ItemStack.STREAM_CODEC.encode(buffer, payload.savedTarget());
                },
                buffer -> {
                    int action = buffer.readVarInt();
                    boolean skip = buffer.readBoolean();
                    int slot = buffer.readByte();
                    return new RegionControlPayload(action, skip, slot,
                            slot == Replacement.BACKPACK ? ItemStack.STREAM_CODEC.decode(buffer) : ItemStack.EMPTY);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record RegionStatusPayload(int phase, long min, long max,
            boolean hasPaused, long paused) implements CustomPacketPayload {
        public static final Type<RegionStatusPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "region_status"));
        public static final StreamCodec<RegistryFriendlyByteBuf, RegionStatusPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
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
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record BlacklistSyncPayload(String blockBlacklist) implements CustomPacketPayload {
        public static final Type<BlacklistSyncPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "blacklist_sync"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BlacklistSyncPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> buffer.writeUtf(payload.blockBlacklist == null ? "" : payload.blockBlacklist,
                        MAX_CONFIG_SNAPSHOT_TEXT_LENGTH),
                buffer -> new BlacklistSyncPayload(buffer.readUtf(MAX_CONFIG_SNAPSHOT_TEXT_LENGTH)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record BlastRadiusReducedPayload(double tps, int oldDistance, int newDistance) implements CustomPacketPayload {
        public static final Type<BlastRadiusReducedPayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "blast_radius_reduced"));
        public static final StreamCodec<RegistryFriendlyByteBuf, BlastRadiusReducedPayload> STREAM_CODEC = StreamCodec.of(
                (buffer, payload) -> {
                    buffer.writeDouble(payload.tps());
                    buffer.writeVarInt(payload.oldDistance());
                    buffer.writeVarInt(payload.newDistance());
                },
                buffer -> new BlastRadiusReducedPayload(buffer.readDouble(), buffer.readVarInt(), buffer.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public record ConfigUpdatePayload(int maxNormalBlocks, int maxNormalBlocksPerTick,
            int maxBlastBlocks, int maxBlastBlocksPerTick, int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance,
            int blastChunkScansPerTick, int blastLowTpsThreshold, boolean blastManhattan,
            boolean blastAutoReduceRadius,
            boolean consumeHunger, boolean clearFluids, int mode, String blockWhitelist,
            String blockBlacklist) implements CustomPacketPayload {
        public static final Type<ConfigUpdatePayload> TYPE = new Type<>(
                ResourceLocation.fromNamespaceAndPath(VeinMinerPlus.MODID, "config_update"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ConfigUpdatePayload> STREAM_CODEC = StreamCodec.of(
                NetworkHandler::writeConfigUpdate, NetworkHandler::readConfigUpdate);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void writeConfigSnapshot(RegistryFriendlyByteBuf buffer, ConfigSnapshotPayload payload) {
        writeConfig(buffer, payload.maxNormalBlocks(), payload.maxNormalBlocksPerTick(), payload.maxBlastBlocks(),
                payload.maxBlastBlocksPerTick(), payload.maxRegionBlocksPerTick(),
                payload.maxReplaceBlocksPerTick(), payload.blastSearchDistance(), payload.blastChunkScansPerTick(),
                payload.blastLowTpsThreshold(),
                payload.blastManhattan(), payload.blastAutoReduceRadius(), payload.consumeHunger(),
                payload.clearFluids(), payload.mode(),
                payload.blockWhitelist(), payload.blockBlacklist(), MAX_CONFIG_SNAPSHOT_TEXT_LENGTH);
    }

    private static ConfigSnapshotPayload readConfigSnapshot(RegistryFriendlyByteBuf buffer) {
        ConfigValues values = readConfig(buffer, MAX_CONFIG_SNAPSHOT_TEXT_LENGTH);
        return new ConfigSnapshotPayload(values.maxNormalBlocks(), values.maxNormalBlocksPerTick(),
                values.maxBlastBlocks(), values.maxBlastBlocksPerTick(), values.maxRegionBlocksPerTick(),
                values.maxReplaceBlocksPerTick(), values.blastSearchDistance(),
                values.blastChunkScansPerTick(), values.blastLowTpsThreshold(), values.blastManhattan(),
                values.blastAutoReduceRadius(),
                values.consumeHunger(), values.clearFluids(), values.mode(), values.blockWhitelist(),
                values.blockBlacklist());
    }

    private static void writeConfigUpdate(RegistryFriendlyByteBuf buffer, ConfigUpdatePayload payload) {
        writeConfig(buffer, payload.maxNormalBlocks(), payload.maxNormalBlocksPerTick(), payload.maxBlastBlocks(),
                payload.maxBlastBlocksPerTick(), payload.maxRegionBlocksPerTick(),
                payload.maxReplaceBlocksPerTick(), payload.blastSearchDistance(), payload.blastChunkScansPerTick(),
                payload.blastLowTpsThreshold(),
                payload.blastManhattan(), payload.blastAutoReduceRadius(), payload.consumeHunger(),
                payload.clearFluids(), payload.mode(),
                payload.blockWhitelist(), payload.blockBlacklist(), MAX_WHITELIST_TEXT_LENGTH);
    }

    private static ConfigUpdatePayload readConfigUpdate(RegistryFriendlyByteBuf buffer) {
        ConfigValues values = readConfig(buffer, MAX_WHITELIST_TEXT_LENGTH);
        return new ConfigUpdatePayload(values.maxNormalBlocks(), values.maxNormalBlocksPerTick(),
                values.maxBlastBlocks(), values.maxBlastBlocksPerTick(), values.maxRegionBlocksPerTick(),
                values.maxReplaceBlocksPerTick(), values.blastSearchDistance(),
                values.blastChunkScansPerTick(), values.blastLowTpsThreshold(), values.blastManhattan(),
                values.blastAutoReduceRadius(),
                values.consumeHunger(), values.clearFluids(), values.mode(), values.blockWhitelist(),
                values.blockBlacklist());
    }

    private static void writeConfig(RegistryFriendlyByteBuf buffer, int maxNormalBlocks,
            int maxNormalBlocksPerTick, int maxBlastBlocks, int maxBlastBlocksPerTick,
            int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance, int blastChunkScansPerTick, int blastLowTpsThreshold, boolean blastManhattan,
            boolean blastAutoReduceRadius, boolean consumeHunger, boolean clearFluids, int mode,
            String blockWhitelist, String blockBlacklist, int textLimit) {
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
        buffer.writeVarInt(mode);
        buffer.writeUtf(blockWhitelist == null ? "" : blockWhitelist, textLimit);
        buffer.writeUtf(blockBlacklist == null ? "" : blockBlacklist, textLimit);
    }

    private static ConfigValues readConfig(RegistryFriendlyByteBuf buffer, int textLimit) {
        return new ConfigValues(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(),
                buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readBoolean(), buffer.readBoolean(),
                buffer.readBoolean(), buffer.readBoolean(), buffer.readVarInt(), buffer.readUtf(textLimit),
                buffer.readUtf(textLimit));
    }

    private record ConfigValues(int maxNormalBlocks, int maxNormalBlocksPerTick, int maxBlastBlocks,
            int maxBlastBlocksPerTick, int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
            int blastSearchDistance, int blastChunkScansPerTick,
            int blastLowTpsThreshold,
            boolean blastManhattan, boolean blastAutoReduceRadius, boolean consumeHunger, boolean clearFluids,
            int mode, String blockWhitelist, String blockBlacklist) {
    }
}
