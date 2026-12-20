package com.extrarawstyle.veinminerplus;

import java.nio.charset.StandardCharsets;

import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.common.network.ByteBufUtils;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

public final class NetworkHandler {
    private static final String PROTOCOL_VERSION = "13";
    public static final int MAX_WHITELIST_TEXT_LENGTH = 4096;
    public static final int MAX_CONFIG_SNAPSHOT_TEXT_LENGTH =
            Config.MAX_WHITELIST_ENTRIES * (Config.MAX_WHITELIST_ENTRY_LENGTH + 1);
    private static SimpleNetworkWrapper CHANNEL;
    private static int packetId;
    private static long progressSequence;

    private NetworkHandler() {
    }

    public static void register() {
        if (CHANNEL != null) {
            return;
        }
        CHANNEL = NetworkRegistry.INSTANCE.newSimpleChannel(VeinMinerPlus.MODID + ":main");
        CHANNEL.registerMessage(KeyStateHandler.class, KeyStateMessage.class, packetId++, Side.SERVER);
        CHANNEL.registerMessage(ModeChangeHandler.class, ModeChangeMessage.class, packetId++, Side.SERVER);
        CHANNEL.registerMessage(ConfigRequestHandler.class, ConfigRequestMessage.class, packetId++, Side.SERVER);
        CHANNEL.registerMessage(ConfigSnapshotHandler.class, ConfigSnapshotMessage.class, packetId++, Side.CLIENT);
        CHANNEL.registerMessage(ConfigUpdateHandler.class, ConfigUpdateMessage.class, packetId++, Side.SERVER);
        CHANNEL.registerMessage(ProgressHandler.class, ProgressMessage.class, packetId++, Side.CLIENT);
        CHANNEL.registerMessage(LowTpsRadiusNoticeHandler.class, LowTpsRadiusMessage.class, packetId++, Side.CLIENT);
        CHANNEL.registerMessage(BlacklistSyncHandler.class, BlacklistSyncMessage.class, packetId++, Side.CLIENT);
        CHANNEL.registerMessage(BlastTargetRequestHandler.class, BlastTargetRequestMessage.class,
                packetId++, Side.SERVER);
        CHANNEL.registerMessage(BlastTargetSnapshotHandler.class, BlastTargetSnapshotMessage.class,
                packetId++, Side.CLIENT);
        CHANNEL.registerMessage(BlastTargetUpdateHandler.class, BlastTargetUpdateMessage.class,
                packetId++, Side.SERVER);
        CHANNEL.registerMessage(BlastStopHandler.class, BlastStopMessage.class, packetId++, Side.SERVER);
        CHANNEL.registerMessage(RegionSelectHandler.class, RegionSelectMessage.class, packetId++, Side.SERVER);
        CHANNEL.registerMessage(RegionControlHandler.class, RegionControlMessage.class, packetId++, Side.SERVER);
        CHANNEL.registerMessage(RegionStatusHandler.class, RegionStatusMessage.class, packetId++, Side.CLIENT);
    }

    public static void sendKeyState(boolean held, boolean bypassAeStorage) {
        CHANNEL.sendToServer(new KeyStateMessage(held, bypassAeStorage));
    }

    public static void sendModeChange(ChainMode mode) {
        CHANNEL.sendToServer(new ModeChangeMessage(mode.id()));
    }

    public static void requestBlastTarget(ChainMode mode) {
        CHANNEL.sendToServer(new BlastTargetRequestMessage(mode.id()));
    }

    public static void sendBlastTarget(ChainMode mode, long target) {
        CHANNEL.sendToServer(new BlastTargetUpdateMessage(mode.id(), target));
    }

    public static void sendBlastStop() {
        CHANNEL.sendToServer(new BlastStopMessage());
    }

    public static void sendRegionSelect(BlockPos first, BlockPos second) {
        if (CHANNEL != null) {
            CHANNEL.sendToServer(new RegionSelectMessage(first.toLong(), second.toLong()));
        }
    }

    public static void sendRegionControl(int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) {
        if (CHANNEL != null) {
            CHANNEL.sendToServer(new RegionControlMessage(action, autoSkip, targetSlot, savedTarget));
        }
    }

    public static void sendRegionStatus(EntityPlayerMP player, RegionPhase phase, BlockPos min, BlockPos max,
            BlockPos pausedPos) {
        if (CHANNEL != null && player != null) {
            CHANNEL.sendTo(new RegionStatusMessage(phase.id(), min.toLong(), max.toLong(),
                    pausedPos != null, pausedPos == null ? 0L : pausedPos.toLong()), player);
        }
    }

    public static void sendProgress(EntityPlayerMP player, long count, long itemCount) {
        if (player != null && CHANNEL != null) {
            CHANNEL.sendTo(new ProgressMessage(true, count, nextProgressSequence(), itemCount), player);
        }
    }

    public static void clearProgress(EntityPlayerMP player, long count, long itemCount) {
        if (player != null && CHANNEL != null) {
            CHANNEL.sendTo(new ProgressMessage(false, count, nextProgressSequence(), itemCount), player);
        }
    }

    public static void sendLowTpsRadiusNotice(EntityPlayerMP player, double tps, int oldDistance,
            int reducedDistance) {
        if (player != null && CHANNEL != null) {
            CHANNEL.sendTo(new LowTpsRadiusMessage(tps, oldDistance, reducedDistance), player);
        }
    }

    private static long nextProgressSequence() {
        return ++progressSequence;
    }

    public static void openConfigScreen(EntityPlayerMP player) {
        CHANNEL.sendTo(new ConfigSnapshotMessage(player), player);
    }

    public static void sendConfigUpdate(ConfigUpdateMessage payload) {
        CHANNEL.sendToServer(payload);
    }

    public static void syncBlacklist(EntityPlayerMP player) {
        if (CHANNEL != null) {
            CHANNEL.sendTo(new BlacklistSyncMessage(Config.blacklistText()), player);
        }
    }

    public static void broadcastBlacklist() {
        if (CHANNEL != null && net.minecraftforge.fml.common.FMLCommonHandler.instance()
                .getMinecraftServerInstance() != null) {
            CHANNEL.sendToAll(new BlacklistSyncMessage(Config.blacklistText()));
        }
    }

    public static class KeyStateMessage implements IMessage {
        private boolean held;
        private boolean bypassAeStorage;

        public KeyStateMessage() {
        }

        public KeyStateMessage(boolean held, boolean bypassAeStorage) {
            this.held = held;
            this.bypassAeStorage = bypassAeStorage;
        }

        public boolean isHeld() {
            return held;
        }

        public boolean isBypassAeStorage() {
            return bypassAeStorage;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            held = buf.readBoolean();
            bypassAeStorage = buf.readBoolean();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeBoolean(held);
            buf.writeBoolean(bypassAeStorage);
        }
    }

    public static class ModeChangeMessage implements IMessage {
        private int mode;

        public ModeChangeMessage() {
        }

        public ModeChangeMessage(int mode) {
            this.mode = mode;
        }

        public int getMode() {
            return mode;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            mode = buf.readInt();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(mode);
        }
    }

    public static class ConfigRequestMessage implements IMessage {
        public ConfigRequestMessage() {
        }

        @Override
        public void fromBytes(ByteBuf buf) {
        }

        @Override
        public void toBytes(ByteBuf buf) {
        }
    }

    public static class BlastTargetRequestMessage implements IMessage {
        public int mode;

        public BlastTargetRequestMessage() {
        }

        public BlastTargetRequestMessage(int mode) {
            this.mode = mode;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            mode = buf.readInt();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(mode);
        }
    }

    public static class BlastTargetSnapshotMessage implements IMessage {
        public int mode;
        public long target;

        public BlastTargetSnapshotMessage() {
        }

        public BlastTargetSnapshotMessage(int mode, long target) {
            this.mode = mode;
            this.target = target;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            mode = buf.readInt();
            target = buf.readLong();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(mode);
            buf.writeLong(target);
        }
    }

    public static class BlastTargetUpdateMessage extends BlastTargetSnapshotMessage {
        public BlastTargetUpdateMessage() {
        }

        public BlastTargetUpdateMessage(int mode, long target) {
            super(mode, target);
        }
    }

    public static class BlastStopMessage implements IMessage {
        public BlastStopMessage() {
        }

        @Override
        public void fromBytes(ByteBuf buf) {
        }

        @Override
        public void toBytes(ByteBuf buf) {
        }
    }

    public static class RegionSelectMessage implements IMessage {
        private long first;
        private long second;

        public RegionSelectMessage() {
        }

        public RegionSelectMessage(long first, long second) {
            this.first = first;
            this.second = second;
        }

        public long getFirst() {
            return first;
        }

        public long getSecond() {
            return second;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            first = buf.readLong();
            second = buf.readLong();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeLong(first);
            buf.writeLong(second);
        }
    }

    public static class RegionControlMessage implements IMessage {
        private int action;
        private boolean autoSkip;
        private int targetSlot;
        private ItemStack savedTarget = ItemStack.EMPTY;

        public RegionControlMessage() {
        }

        public RegionControlMessage(int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) {
            this.action = action;
            this.autoSkip = autoSkip;
            this.targetSlot = targetSlot;
            this.savedTarget = savedTarget;
        }

        public int getAction() {
            return action;
        }

        public boolean isAutoSkip() {
            return autoSkip;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            action = buf.readInt();
            autoSkip = buf.readBoolean();
            targetSlot = buf.readByte();
            savedTarget = targetSlot == Replacement.BACKPACK ? ByteBufUtils.readItemStack(buf) : ItemStack.EMPTY;
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(action);
            buf.writeBoolean(autoSkip);
            buf.writeByte(targetSlot);
            if (targetSlot == Replacement.BACKPACK) ByteBufUtils.writeItemStack(buf, savedTarget);
        }
    }

    public static class RegionStatusMessage implements IMessage {
        private int phase;
        private long min;
        private long max;
        private boolean hasPaused;
        private long paused;

        public RegionStatusMessage() {
        }

        public RegionStatusMessage(int phase, long min, long max, boolean hasPaused, long paused) {
            this.phase = phase;
            this.min = min;
            this.max = max;
            this.hasPaused = hasPaused;
            this.paused = paused;
        }

        public boolean hasPaused() {
            return hasPaused;
        }

        public long getPaused() {
            return paused;
        }

        public int getPhase() {
            return phase;
        }

        public long getMin() {
            return min;
        }

        public long getMax() {
            return max;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            phase = buf.readInt();
            min = buf.readLong();
            max = buf.readLong();
            hasPaused = buf.readBoolean();
            paused = hasPaused ? buf.readLong() : 0L;
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(phase);
            buf.writeLong(min);
            buf.writeLong(max);
            buf.writeBoolean(hasPaused);
            if (hasPaused) {
                buf.writeLong(paused);
            }
        }
    }

    public static class ConfigSnapshotMessage implements IMessage {
        public int maxNormalBlocks;
        public int maxNormalBlocksPerTick;
        public int maxBlastBlocks;
        public int maxBlastBlocksPerTick;
        public int maxRegionBlocksPerTick;
        public int maxReplaceBlocksPerTick;
        public int blastSearchDistance;
        public int blastChunkScansPerTick;
        public int blastLowTpsThreshold;
        public boolean blastManhattan;
        public boolean blastAutoReduceRadius;
        public boolean consumeHunger;
        public boolean clearFluids;
        public int mode;
        public String blockWhitelist;
        public String blockBlacklist;

        public ConfigSnapshotMessage() {
        }

        public ConfigSnapshotMessage(EntityPlayerMP player) {
            maxNormalBlocks = Config.maxNormalBlocks;
            maxNormalBlocksPerTick = Config.maxNormalBlocksPerTick;
            maxBlastBlocks = Config.maxBlastBlocks;
            maxBlastBlocksPerTick = Config.maxBlastBlocksPerTick;
            maxRegionBlocksPerTick = Config.maxRegionBlocksPerTick;
            maxReplaceBlocksPerTick = Config.maxReplaceBlocksPerTick;
            blastSearchDistance = Config.blastSearchDistance;
            blastChunkScansPerTick = Config.blastChunkScansPerTick;
            blastLowTpsThreshold = Config.blastLowTpsThreshold;
            blastManhattan = Config.blastManhattan;
            blastAutoReduceRadius = Config.blastAutoReduceRadius;
            consumeHunger = Config.consumeHunger;
            clearFluids = Config.clearFluids;
            mode = ChainEvents.getMode(player).id();
            blockWhitelist = Config.whitelistText();
            blockBlacklist = Config.blacklistText();
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            maxNormalBlocks = buf.readInt();
            maxNormalBlocksPerTick = buf.readInt();
            maxBlastBlocks = buf.readInt();
            maxBlastBlocksPerTick = buf.readInt();
            blastSearchDistance = buf.readInt();
            blastChunkScansPerTick = buf.readInt();
            blastLowTpsThreshold = buf.readInt();
            blastManhattan = buf.readBoolean();
            blastAutoReduceRadius = buf.readBoolean();
            consumeHunger = buf.readBoolean();
            clearFluids = buf.readBoolean();
            mode = buf.readInt();
            blockWhitelist = readWhitelist(buf, ruleTextLimit());
            blockBlacklist = readWhitelist(buf, ruleTextLimit());
            // Older clients send only the original fields. Preserve the server's speed limits.
            maxRegionBlocksPerTick = buf.isReadable() ? buf.readInt() : Config.maxRegionBlocksPerTick;
            maxReplaceBlocksPerTick = buf.isReadable() ? buf.readInt() : Config.maxReplaceBlocksPerTick;
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeInt(maxNormalBlocks);
            buf.writeInt(maxNormalBlocksPerTick);
            buf.writeInt(maxBlastBlocks);
            buf.writeInt(maxBlastBlocksPerTick);
            buf.writeInt(blastSearchDistance);
            buf.writeInt(blastChunkScansPerTick);
            buf.writeInt(blastLowTpsThreshold);
            buf.writeBoolean(blastManhattan);
            buf.writeBoolean(blastAutoReduceRadius);
            buf.writeBoolean(consumeHunger);
            buf.writeBoolean(clearFluids);
            buf.writeInt(mode);
            writeWhitelist(buf, blockWhitelist, ruleTextLimit());
            writeWhitelist(buf, blockBlacklist, ruleTextLimit());
            buf.writeInt(maxRegionBlocksPerTick);
            buf.writeInt(maxReplaceBlocksPerTick);
        }

        protected int ruleTextLimit() {
            return MAX_CONFIG_SNAPSHOT_TEXT_LENGTH;
        }
    }

    public static class ConfigUpdateMessage extends ConfigSnapshotMessage {
        public ConfigUpdateMessage() {
        }

        public ConfigUpdateMessage(int maxNormalBlocks, int maxNormalBlocksPerTick, int maxBlastBlocks,
                int maxBlastBlocksPerTick, int maxRegionBlocksPerTick, int maxReplaceBlocksPerTick,
                int blastSearchDistance, int blastChunkScansPerTick,
                int blastLowTpsThreshold,
                boolean blastManhattan, boolean blastAutoReduceRadius, boolean consumeHunger, boolean clearFluids,
                int mode, String blockWhitelist, String blockBlacklist) {
            this.maxNormalBlocks = maxNormalBlocks;
            this.maxNormalBlocksPerTick = maxNormalBlocksPerTick;
            this.maxBlastBlocks = maxBlastBlocks;
            this.maxBlastBlocksPerTick = maxBlastBlocksPerTick;
            this.maxRegionBlocksPerTick = maxRegionBlocksPerTick;
            this.maxReplaceBlocksPerTick = maxReplaceBlocksPerTick;
            this.blastSearchDistance = blastSearchDistance;
            this.blastChunkScansPerTick = blastChunkScansPerTick;
            this.blastLowTpsThreshold = blastLowTpsThreshold;
            this.blastManhattan = blastManhattan;
            this.blastAutoReduceRadius = blastAutoReduceRadius;
            this.consumeHunger = consumeHunger;
            this.clearFluids = clearFluids;
            this.mode = mode;
            this.blockWhitelist = blockWhitelist;
            this.blockBlacklist = blockBlacklist;
        }

        @Override
        protected int ruleTextLimit() {
            return MAX_WHITELIST_TEXT_LENGTH;
        }
    }

    public static class BlacklistSyncMessage implements IMessage {
        private String blockBlacklist;

        public BlacklistSyncMessage() {
        }

        public BlacklistSyncMessage(String blockBlacklist) {
            this.blockBlacklist = blockBlacklist;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            blockBlacklist = readWhitelist(buf, MAX_CONFIG_SNAPSHOT_TEXT_LENGTH);
        }

        @Override
        public void toBytes(ByteBuf buf) {
            writeWhitelist(buf, blockBlacklist, MAX_CONFIG_SNAPSHOT_TEXT_LENGTH);
        }
    }

    public static class ProgressMessage implements IMessage {
        private boolean active;
        private long count;
        private long sequence;
        private long itemCount;

        public ProgressMessage() {
        }

        public ProgressMessage(boolean active, long count, long sequence, long itemCount) {
            this.active = active;
            this.count = count;
            this.sequence = sequence;
            this.itemCount = itemCount;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            active = buf.readBoolean();
            count = buf.readableBytes() >= 24 ? buf.readLong() : buf.readInt();
            sequence = buf.readLong();
            itemCount = buf.readableBytes() >= 8 ? buf.readLong() : 0L;
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeBoolean(active);
            buf.writeLong(count);
            buf.writeLong(sequence);
            buf.writeLong(itemCount);
        }
    }

    public static class LowTpsRadiusMessage implements IMessage {
        private double tps;
        private int oldDistance;
        private int reducedDistance;

        public LowTpsRadiusMessage() {
        }

        public LowTpsRadiusMessage(double tps, int oldDistance, int reducedDistance) {
            this.tps = tps;
            this.oldDistance = oldDistance;
            this.reducedDistance = reducedDistance;
        }

        public double getTps() {
            return tps;
        }

        public int getOldDistance() {
            return oldDistance;
        }

        public int getReducedDistance() {
            return reducedDistance;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            tps = buf.readDouble();
            oldDistance = buf.readInt();
            reducedDistance = buf.readInt();
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeDouble(tps);
            buf.writeInt(oldDistance);
            buf.writeInt(reducedDistance);
        }
    }

    private static void writeWhitelist(ByteBuf buf, String value, int maxLength) {
        String text = value == null ? "" : value;
        if (text.length() > maxLength) {
            throw new IllegalArgumentException("Block rule text exceeds " + maxLength + " characters");
        }
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        buf.writeInt(bytes.length);
        buf.writeBytes(bytes);
    }

    private static String readWhitelist(ByteBuf buf, int maxLength) {
        if (buf.readableBytes() < 4) {
            throw new IllegalArgumentException("Missing block rule text length");
        }
        int length = buf.readInt();
        if (length < 0 || length > maxLength * 4 || length > buf.readableBytes()) {
            throw new IllegalArgumentException("Invalid block rule text length: " + length);
        }
        byte[] bytes = new byte[length];
        buf.readBytes(bytes);
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (text.length() > maxLength) {
            throw new IllegalArgumentException("Block rule text exceeds " + maxLength + " characters");
        }
        return text;
    }

    public static class KeyStateHandler implements IMessageHandler<KeyStateMessage, IMessage> {
        @Override
        public IMessage onMessage(final KeyStateMessage message, MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        ChainEvents.setKeyHeld(context.getServerHandler().player, message.isHeld(),
                                message.isBypassAeStorage());
                    }
                });
            }
            return null;
        }
    }

    public static class ModeChangeHandler implements IMessageHandler<ModeChangeMessage, IMessage> {
        @Override
        public IMessage onMessage(final ModeChangeMessage message, MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        ChainEvents.setMode(context.getServerHandler().player, message.getMode());
                    }
                });
            }
            return null;
        }
    }

    public static class BlastTargetRequestHandler implements IMessageHandler<BlastTargetRequestMessage, IMessage> {
        @Override
        public IMessage onMessage(final BlastTargetRequestMessage message, final MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        ChainMode mode = ChainMode.fromOrdinal(message.mode);
                        if (mode.isBlast() && mode.id() == message.mode) {
                            EntityPlayerMP player = context.getServerHandler().player;
                            ChainEvents.stopAutomaticBlast(player);
                            CHANNEL.sendTo(new BlastTargetSnapshotMessage(mode.id(),
                                    BlastDropSettings.getTarget(player, mode)), player);
                        }
                    }
                });
            }
            return null;
        }
    }

    public static class BlastTargetUpdateHandler implements IMessageHandler<BlastTargetUpdateMessage, IMessage> {
        @Override
        public IMessage onMessage(final BlastTargetUpdateMessage message, final MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        ChainMode mode = ChainMode.fromOrdinal(message.mode);
                        if (mode.isBlast() && mode.id() == message.mode && message.target >= 0L) {
                            EntityPlayerMP player = context.getServerHandler().player;
                            BlastDropSettings.setTarget(player, mode, message.target);
                            player.sendStatusMessage(new net.minecraft.util.text.TextComponentTranslation(
                                    "message.veinminerplus.blast_target_saved"), true);
                        }
                    }
                });
            }
            return null;
        }
    }

    public static class BlastTargetSnapshotHandler
            implements IMessageHandler<BlastTargetSnapshotMessage, IMessage> {
        @Override
        public IMessage onMessage(final BlastTargetSnapshotMessage message, MessageContext context) {
            if (context.side == Side.CLIENT) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        VeinMinerPlusClient.openBlastTargetScreen(message.mode, message.target);
                    }
                });
            }
            return null;
        }
    }

    public static class RegionSelectHandler implements IMessageHandler<RegionSelectMessage, IMessage> {
        @Override
        public IMessage onMessage(final RegionSelectMessage message, final MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        ChainEvents.selectRegion(context.getServerHandler().player,
                                BlockPos.fromLong(message.getFirst()), BlockPos.fromLong(message.getSecond()));
                    }
                });
            }
            return null;
        }
    }

    public static class RegionControlHandler implements IMessageHandler<RegionControlMessage, IMessage> {
        @Override
        public IMessage onMessage(final RegionControlMessage message, final MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        ChainEvents.controlRegion(context.getServerHandler().player, message.getAction(),
                                message.isAutoSkip(), message.targetSlot, message.savedTarget);
                    }
                });
            }
            return null;
        }
    }

    public static class RegionStatusHandler implements IMessageHandler<RegionStatusMessage, IMessage> {
        @Override
        public IMessage onMessage(final RegionStatusMessage message, MessageContext context) {
            if (context.side == Side.CLIENT) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        RegionClientState.setActiveRegion(RegionPhase.fromId(message.getPhase()),
                                BlockPos.fromLong(message.getMin()), BlockPos.fromLong(message.getMax()),
                                message.hasPaused() ? BlockPos.fromLong(message.getPaused()) : null);
                    }
                });
            }
            return null;
        }
    }

    public static class BlastStopHandler implements IMessageHandler<BlastStopMessage, IMessage> {
        @Override
        public IMessage onMessage(BlastStopMessage message, final MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        ChainEvents.stopAutomaticBlast(context.getServerHandler().player);
                    }
                });
            }
            return null;
        }
    }

    public static class ConfigRequestHandler implements IMessageHandler<ConfigRequestMessage, IMessage> {
        @Override
        public IMessage onMessage(final ConfigRequestMessage message, MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        EntityPlayerMP player = context.getServerHandler().player;
                        if (player != null && player.canUseCommand(2, "veinminerplus")) {
                            openConfigScreen(player);
                        } else if (player != null) {
                            player.sendStatusMessage(new net.minecraft.util.text.TextComponentTranslation(
                                    "message.veinminerplus.config_permission"), true);
                        }
                    }
                });
            }
            return null;
        }
    }

    public static class ConfigSnapshotHandler implements IMessageHandler<ConfigSnapshotMessage, IMessage> {
        @Override
        public IMessage onMessage(final ConfigSnapshotMessage message, MessageContext context) {
            if (context.side == Side.CLIENT) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        VeinMinerPlusClient.openConfigScreen(message);
                    }
                });
            }
            return null;
        }
    }

    public static class ConfigUpdateHandler implements IMessageHandler<ConfigUpdateMessage, IMessage> {
        @Override
        public IMessage onMessage(final ConfigUpdateMessage message, MessageContext context) {
            if (context.getServerHandler() != null) {
                context.getServerHandler().player.getServerWorld().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        EntityPlayerMP player = context.getServerHandler().player;
                        if (player != null && player.canUseCommand(2, "veinminerplus")) {
                            Config.maxNormalBlocks = clamp(message.maxNormalBlocks, 32, Integer.MAX_VALUE);
                            Config.maxNormalBlocksPerTick = clamp(message.maxNormalBlocksPerTick, 1, Integer.MAX_VALUE);
                            Config.maxBlastBlocks = clamp(message.maxBlastBlocks, 32, Integer.MAX_VALUE);
                            Config.maxBlastBlocksPerTick = clamp(message.maxBlastBlocksPerTick, 1, Integer.MAX_VALUE);
                            Config.maxRegionBlocksPerTick = clamp(message.maxRegionBlocksPerTick, 1, Integer.MAX_VALUE);
                            Config.maxReplaceBlocksPerTick = clamp(message.maxReplaceBlocksPerTick, 1, Integer.MAX_VALUE);
                            Config.blastSearchDistance = clamp(message.blastSearchDistance, 3, Integer.MAX_VALUE);
                            Config.blastChunkScansPerTick = clamp(message.blastChunkScansPerTick, 1,
                                    Config.MAX_BLAST_CHUNK_SCANS_PER_TICK);
                            Config.blastLowTpsThreshold = clamp(message.blastLowTpsThreshold, 5, 20);
                            Config.blastManhattan = message.blastManhattan;
                            Config.blastAutoReduceRadius = message.blastAutoReduceRadius;
                            Config.consumeHunger = message.consumeHunger;
                            Config.clearFluids = message.clearFluids;
                            Config.blockWhitelist = new java.util.ArrayList<String>(
                                    Config.parseWhitelistText(message.blockWhitelist));
                            Config.blockBlacklist = new java.util.ArrayList<String>(
                                    Config.parseWhitelistText(message.blockBlacklist));
                            Config.defaultMode = clamp(message.mode, 0, ChainMode.values().length - 1);
                            ChainEvents.setMode(player, Config.defaultMode);
                            Config.save();
                            player.sendMessage(new net.minecraft.util.text.TextComponentTranslation(
                                    "message.veinminerplus.config_saved"));
                        }
                    }
                });
            }
            return null;
        }

        private static int clamp(int value, int min, int max) {
            return Math.max(min, Math.min(max, value));
        }
    }

    public static class ProgressHandler implements IMessageHandler<ProgressMessage, IMessage> {
        @Override
        public IMessage onMessage(final ProgressMessage message, MessageContext context) {
            if (context.side == Side.CLIENT) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        VeinMinerPlusClient.updateChainProgress(message.sequence, message.active, message.count,
                                message.itemCount);
                    }
                });
            }
            return null;
        }
    }

    public static class BlacklistSyncHandler implements IMessageHandler<BlacklistSyncMessage, IMessage> {
        @Override
        public IMessage onMessage(final BlacklistSyncMessage message, MessageContext context) {
            if (context.side == Side.CLIENT) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        VeinMinerPlusClient.updateBlacklist(message.blockBlacklist);
                    }
                });
            }
            return null;
        }
    }

    public static class LowTpsRadiusNoticeHandler implements IMessageHandler<LowTpsRadiusMessage, IMessage> {
        @Override
        public IMessage onMessage(final LowTpsRadiusMessage message, MessageContext context) {
            if (context.side == Side.CLIENT) {
                net.minecraft.client.Minecraft.getMinecraft().addScheduledTask(new Runnable() {
                    @Override
                    public void run() {
                        VeinMinerPlusClient.updateLowTpsRadiusNotice(message.getTps(),
                                message.getOldDistance(), message.getReducedDistance());
                    }
                });
            }
            return null;
        }
    }
}
