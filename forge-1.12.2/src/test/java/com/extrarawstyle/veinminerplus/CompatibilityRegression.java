package com.extrarawstyle.veinminerplus;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.ZipFile;

import com.mojang.authlib.GameProfile;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.block.Block;
import net.minecraft.block.BlockColored;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandHandler;
import net.minecraft.command.ICommand;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.fml.relauncher.FMLInjectionData;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.oredict.OreDictionary;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

public final class CompatibilityRegression {
    public static void main(String[] arguments) throws Exception {
        Field side = FMLLaunchHandler.class.getDeclaredField("side");
        side.setAccessible(true);
        side.set(null, Side.SERVER);
        packets();
        optionalAe();
        config();
        dropCounts();
        bufferedDropLifecycle();
        blastTargetInput();
        blastTargets();
        regionLifecycle();
        require(XrayClientState.canAccept(new ItemStack(Blocks.STONE))
                        && XrayClientState.canAccept(new ItemStack(Blocks.DIAMOND_ORE))
                        && !XrayClientState.canAccept(new ItemStack(Items.DIAMOND))
                        && !XrayClientState.canAccept(ItemStack.EMPTY),
                "X-ray selection must accept ordinary blocks and ores but reject loose items and empty slots");
        blacklist();
        lateOreRegistration();
        for (String argument : arguments) {
            aeApi(new File(argument));
        }
        System.out.println("Compatibility regression passed: key state, progress packets/drop counts, timed and paused drops, "
                + "k/K target input, per-player/per-mode blast targets, persistence, quota stops and wheel-stop packets, "
                + "distinct rule packets and length limits, "
                + "config persistence, debug command/permissions/completion, blacklist precedence/cache invalidation, "
                + "region world/lifecycle isolation, metadata, late ore registration, "
                + "client sync, absent AE isolation.");
        if (arguments.length == 0) {
            System.out.println("AE binary API checks skipped: supply -PaeCompatibilityJars or downloaded research JARs.");
        }
    }

    private static void packets() throws Exception {
        for (boolean held : new boolean[] { false, true }) {
            for (boolean bypass : new boolean[] { false, true }) {
                ByteBuf buffer = Unpooled.buffer();
                try {
                    new NetworkHandler.KeyStateMessage(held, bypass).toBytes(buffer);
                    require(buffer.readableBytes() == 2, "Key packet lost a flag");
                    NetworkHandler.KeyStateMessage decoded = new NetworkHandler.KeyStateMessage();
                    decoded.fromBytes(buffer);
                    require(decoded.isHeld() == held && decoded.isBypassAeStorage() == bypass,
                            "Key flags did not round-trip");
                } finally {
                    buffer.release();
                }
            }
        }
        for (boolean active : new boolean[] { false, true }) {
            for (long itemCount : new long[] { -1L, 0L, 73L, (long) Integer.MAX_VALUE + 12L, Long.MAX_VALUE }) {
                ByteBuf buffer = Unpooled.buffer();
                try {
                    boolean legacy = itemCount < 0L;
                    if (legacy) {
                        buffer.writeBoolean(active).writeInt(123).writeLong(9876L);
                    } else {
                        new NetworkHandler.ProgressMessage(active, 123, 9876L, itemCount).toBytes(buffer);
                    }
                    require(buffer.readableBytes() == (legacy ? 13 : 25),
                            "Progress packet lost a counter or sequence");
                    require(buffer.getBoolean(0) == active
                            && (legacy ? buffer.getInt(1) == 123 && buffer.getLong(5) == 9876L
                                    : buffer.getLong(1) == 123L && buffer.getLong(9) == 9876L),
                            "Progress packet changed field positions");
                    NetworkHandler.ProgressMessage decoded = new NetworkHandler.ProgressMessage();
                    decoded.fromBytes(buffer);
                    for (Object[] expected : new Object[][] {
                            { "active", Boolean.valueOf(active) }, { "count", Long.valueOf(123L) },
                            { "itemCount", Long.valueOf(legacy ? 0L : itemCount) },
                            { "sequence", Long.valueOf(9876L) } }) {
                        Field value = NetworkHandler.ProgressMessage.class.getDeclaredField((String) expected[0]);
                        value.setAccessible(true);
                        require(expected[1].equals(value.get(decoded)),
                                "Progress field did not round-trip: " + expected[0]);
                    }
                    require(!buffer.isReadable(), "Progress packet left unread fields");
                } finally {
                    buffer.release();
                }
            }
        }
        for (ChainMode mode : ChainMode.values()) {
            if (!mode.isBlast()) {
                continue;
            }
            for (long target : new long[] { 0L, 64L, (long) Integer.MAX_VALUE + 12L, Long.MAX_VALUE }) {
                ByteBuf packet = Unpooled.buffer();
                try {
                    new NetworkHandler.BlastTargetRequestMessage(mode.id()).toBytes(packet);
                    NetworkHandler.BlastTargetRequestMessage request = new NetworkHandler.BlastTargetRequestMessage();
                    request.fromBytes(packet);
                    require(request.mode == mode.id() && !packet.isReadable(), "Blast request did not round-trip");
                    packet.clear();
                    new NetworkHandler.BlastTargetSnapshotMessage(mode.id(), target).toBytes(packet);
                    NetworkHandler.BlastTargetSnapshotMessage snapshot =
                            new NetworkHandler.BlastTargetSnapshotMessage();
                    snapshot.fromBytes(packet);
                    require(snapshot.mode == mode.id() && snapshot.target == target && !packet.isReadable(),
                            "Blast snapshot did not round-trip");
                    packet.clear();
                    new NetworkHandler.BlastTargetUpdateMessage(mode.id(), target).toBytes(packet);
                    NetworkHandler.BlastTargetUpdateMessage update = new NetworkHandler.BlastTargetUpdateMessage();
                    update.fromBytes(packet);
                    require(update.mode == mode.id() && update.target == target && !packet.isReadable(),
                            "Blast update did not round-trip");
                } finally {
                    packet.release();
                }
            }
        }
        ByteBuf stopPacket = Unpooled.buffer();
        try {
            new NetworkHandler.BlastStopMessage().toBytes(stopPacket);
            require(stopPacket.readableBytes() == 0, "Blast stop packet should be empty");
            new NetworkHandler.BlastStopMessage().fromBytes(stopPacket);
            require(!stopPacket.isReadable(), "Blast stop packet left unread fields");
        } finally {
            stopPacket.release();
        }
        ByteBuf largeProgress = Unpooled.buffer();
        try {
            new NetworkHandler.ProgressMessage(true, (long) Integer.MAX_VALUE + 17L, 9L, Long.MAX_VALUE)
                    .toBytes(largeProgress);
            NetworkHandler.ProgressMessage decoded = new NetworkHandler.ProgressMessage();
            decoded.fromBytes(largeProgress);
            Field count = NetworkHandler.ProgressMessage.class.getDeclaredField("count");
            count.setAccessible(true);
            require(count.getLong(decoded) == (long) Integer.MAX_VALUE + 17L,
                    "Long-running blast block count overflowed an integer");
        } finally {
            largeProgress.release();
        }
        List<String> rules = new ArrayList<String>();
        for (int index = 0; index < Config.MAX_WHITELIST_ENTRIES; index++) {
            rules.add(String.format("test:%03d", index) + repeat('a', 120));
        }
        String whitelist = String.join("\n", Config.normalizeWhitelist(rules));
        Collections.reverse(rules);
        String blacklist = String.join("\n", Config.normalizeWhitelist(rules));
        require(whitelist.length() == 33023, "Maximum legal rule list changed");
        NetworkHandler.ConfigSnapshotMessage snapshot = new NetworkHandler.ConfigSnapshotMessage();
        snapshot.maxNormalBlocks = 123;
        snapshot.mode = ChainMode.BLAST_ORES.id();
        snapshot.blockWhitelist = whitelist;
        snapshot.blockBlacklist = blacklist;
        ByteBuf buffer = Unpooled.buffer();
        try {
            snapshot.toBytes(buffer);
            NetworkHandler.ConfigSnapshotMessage decoded = new NetworkHandler.ConfigSnapshotMessage();
            decoded.fromBytes(buffer);
            require(decoded.maxNormalBlocks == 123 && decoded.mode == ChainMode.BLAST_ORES.id() && !decoded.clearFluids
                    && whitelist.equals(decoded.blockWhitelist) && blacklist.equals(decoded.blockBlacklist),
                    "Maximum server snapshot was truncated or mixed up");
            require(!buffer.isReadable(), "Snapshot left unread fields");
            buffer.clear();
            snapshot.toBytes(buffer);
            final ByteBuf snapshotBuffer = buffer;
            expectInvalid(() -> new NetworkHandler.ConfigUpdateMessage().fromBytes(snapshotBuffer));
            buffer.clear();
            NetworkHandler.BlacklistSyncMessage sync = new NetworkHandler.BlacklistSyncMessage(blacklist);
            sync.toBytes(buffer);
            NetworkHandler.BlacklistSyncMessage decodedSync = new NetworkHandler.BlacklistSyncMessage();
            decodedSync.fromBytes(buffer);
            Field value = NetworkHandler.BlacklistSyncMessage.class.getDeclaredField("blockBlacklist");
            value.setAccessible(true);
            require(blacklist.equals(value.get(decodedSync)), "Login blacklist was truncated");
        } finally {
            buffer.release();
        }
        buffer = Unpooled.buffer();
        try {
            NetworkHandler.ConfigUpdateMessage update = new NetworkHandler.ConfigUpdateMessage(
                    64, 8, 128, 16, 511, 233, 12, 2, 15, true, false, false, true, 0,
                    repeat('a', NetworkHandler.MAX_WHITELIST_TEXT_LENGTH), "minecraft:stone");
            update.toBytes(buffer);
            NetworkHandler.ConfigUpdateMessage decoded = new NetworkHandler.ConfigUpdateMessage();
            decoded.fromBytes(buffer);
            require(decoded.maxRegionBlocksPerTick == 511 && decoded.maxReplaceBlocksPerTick == 233
                    && update.clearFluids == decoded.clearFluids && update.blockWhitelist.equals(decoded.blockWhitelist)
                    && update.blockBlacklist.equals(decoded.blockBlacklist), "Config update mixed up rule lists");
            buffer.clear();
            update.blockBlacklist = repeat('b', NetworkHandler.MAX_WHITELIST_TEXT_LENGTH + 1);
            final ByteBuf target = buffer;
            expectInvalid(() -> update.toBytes(target));
            buffer.clear();
            buffer.writeInt(-1);
            expectInvalid(() -> new NetworkHandler.BlacklistSyncMessage().fromBytes(target));
        } finally {
            buffer.release();
        }
    }

    private static void dropCounts() throws Exception {
        Class<?> type = Class.forName(ChainEvents.class.getName() + "$DropBuffer");
        Constructor<?> constructor = type.getDeclaredConstructor(boolean.class);
        constructor.setAccessible(true);
        Object drops = constructor.newInstance(true);
        Method add = type.getDeclaredMethod("add", ItemStack.class);
        add.setAccessible(true);
        Method addExperience = type.getDeclaredMethod("addExperience", int.class);
        addExperience.setAccessible(true);
        Field count = type.getDeclaredField("itemCount");
        count.setAccessible(true);
        Field storedItems = type.getDeclaredField("items");
        storedItems.setAccessible(true);
        require(count.getLong(drops) == 0L, "New chain already has item drops");
        add.invoke(drops, new Object[] { null });
        add.invoke(drops, ItemStack.EMPTY);
        require(count.getLong(drops) == 0L, "Empty stacks changed the drop count");
        ItemStack original = new ItemStack(Blocks.STONE, 40);
        add.invoke(drops, original);
        original.setCount(1);
        add.invoke(drops, new ItemStack(Blocks.STONE, 30));
        add.invoke(drops, new ItemStack(Blocks.DIRT, 3));
        @SuppressWarnings("unchecked")
        List<ItemStack> items = (List<ItemStack>) storedItems.get(drops);
        require(count.getLong(drops) == 73L && items.size() == 3
                && items.get(0).getCount() == 64 && items.get(1).getCount() == 6
                && items.get(2).getCount() == 3, "Drop total counted stacks or lost merged item units");
        addExperience.invoke(drops, 64);
        require(count.getLong(drops) == 73L, "Experience was counted as item drops");
        items.get(0).setCount(0);
        items.clear();
        require(count.getLong(drops) == 73L, "Storage routing or clearing changed the cumulative count");
        add.invoke(drops, new ItemStack(Blocks.DIRT, 2));
        require(count.getLong(drops) == 75L, "Cleared drop buffer restarted the total");
        count.setLong(drops, Integer.MAX_VALUE);
        add.invoke(drops, new ItemStack(Blocks.DIRT, 2));
        require(count.getLong(drops) == (long) Integer.MAX_VALUE + 2L, "Item drop total overflowed an integer");
    }

    private static void bufferedDropLifecycle() throws Exception {
        Field loaderInstance = net.minecraftforge.fml.common.Loader.class.getDeclaredField("instance");
        loaderInstance.setAccessible(true);
        Object previousLoader = loaderInstance.get(null);
        Object loader = allocate(net.minecraftforge.fml.common.Loader.class);
        setField(loader, "namedMods", Collections.emptyMap());
        loaderInstance.set(null, loader);
        DropTestWorld world = (DropTestWorld) allocate(DropTestWorld.class);
        world.spawned = new ArrayList<Entity>();
        world.owner = UUID.randomUUID();
        Field worldInfo = World.class.getDeclaredField("worldInfo");
        worldInfo.setAccessible(true);
        worldInfo.set(world, new WorldInfo(new NBTTagCompound()));
        Field provider = World.class.getDeclaredField("provider");
        provider.setAccessible(true);
        provider.set(world, new WorldProviderSurface());
        DropTestPlayer player = (DropTestPlayer) allocate(DropTestPlayer.class);
        player.setUniqueId(world.owner);
        player.world = world;
        player.inventory = new InventoryPlayer(player);
        Field profile = EntityPlayer.class.getDeclaredField("gameProfile");
        profile.setAccessible(true);
        profile.set(player, new GameProfile(player.getUniqueID(), "drop-regression"));

        Class<?> jobType = Class.forName(ChainEvents.class.getName() + "$ChainJob");
        Class<?> dropsType = Class.forName(ChainEvents.class.getName() + "$DropBuffer");
        Constructor<?> constructor = dropsType.getDeclaredConstructor(boolean.class);
        constructor.setAccessible(true);
        Object drops = constructor.newInstance(true);
        Method add = dropsType.getDeclaredMethod("add", ItemStack.class);
        Method addExperience = dropsType.getDeclaredMethod("addExperience", int.class);
        Method tick = jobType.getDeclaredMethod("tick");
        Method pause = jobType.getDeclaredMethod("pause", BlockPos.class);
        Method pauseWithoutBlocker = jobType.getDeclaredMethod("pauseWithoutBlocker");
        for (Method method : new Method[] { add, addExperience, tick, pause, pauseWithoutBlocker }) {
            method.setAccessible(true);
        }
        Field count = dropsType.getDeclaredField("itemCount");
        count.setAccessible(true);
        Object job = allocate(jobType);
        setField(job, "world", world);
        setField(job, "player", player);
        setField(job, "origin", BlockPos.ORIGIN);
        setField(job, "region", Boolean.TRUE);
        setField(job, "mode", ChainMode.REGION);
        setField(job, "targetBlock", Blocks.STONE);
        setField(job, "drops", drops);
        setField(job, "paused", Boolean.TRUE);
        setField(job, "frontier", new ArrayDeque<Object>());
        Map<UUID, Object> jobs = miningMap("ACTIVE_JOBS");
        Map<UUID, Object> pending = miningMap("PENDING_DROPS");
        Map<UUID, Object> origins = miningMap("PENDING_ORIGINS");
        jobs.put(player.getUniqueID(), job);
        try {
            add.invoke(drops, new ItemStack(Blocks.STONE, 70));
            addExperience.invoke(drops, 17);
            pending.put(player.getUniqueID(), drops);
            origins.put(player.getUniqueID(), BlockPos.ORIGIN);
            for (int i = 0; i < 39; i++) {
                tick.invoke(job);
            }
            require(world.spawned.isEmpty(), "Buffered drops flushed before the interval");
            tick.invoke(job);
            require(world.itemTotal() == 70 && world.experienceTotal() == 17,
                    "Timed flush lost captured items or experience");
            require(count.getLong(drops) == 70L, "Timed flush reset the cumulative drop count");
            for (int i = 0; i < 40; i++) {
                tick.invoke(job);
            }
            require(world.itemTotal() == 70 && world.experienceTotal() == 17,
                    "Empty periodic flush duplicated earned drops");

            add.invoke(drops, new ItemStack(Blocks.DIRT, 3));
            pending.put(player.getUniqueID(), drops);
            origins.put(player.getUniqueID(), BlockPos.ORIGIN);
            setField(job, "paused", Boolean.FALSE);
            pauseWithoutBlocker.invoke(job);
            require(world.itemTotal() == 73 && !pending.containsKey(player.getUniqueID()),
                    "Wheel pause retained or recaptured buffered drops");

            add.invoke(drops, new ItemStack(Blocks.DIRT, 4));
            pending.put(player.getUniqueID(), drops);
            origins.put(player.getUniqueID(), BlockPos.ORIGIN);
            pause.invoke(job, new BlockPos(1, 64, 1));
            require(world.itemTotal() == 77 && count.getLong(drops) == 77L,
                    "Blocked-region pause lost items or reset the drop count");

            add.invoke(drops, new ItemStack(Blocks.DIRT, 2));
            setField(job, "ticksSinceDropFlush", Integer.valueOf(39));
            DropTestWorld nextWorld = (DropTestWorld) allocate(DropTestWorld.class);
            nextWorld.spawned = new ArrayList<Entity>();
            nextWorld.owner = player.getUniqueID();
            worldInfo.set(nextWorld, new WorldInfo(new NBTTagCompound()));
            provider.set(nextWorld, new WorldProviderSurface());
            player.world = nextWorld;
            tick.invoke(job);
            require(world.itemTotal() == 77 && nextWorld.itemTotal() == 2
                    && !jobs.containsKey(player.getUniqueID()),
                    "Dimension change flushed into the old world before finishing");

            checkReplacement(player, nextWorld);

            ClassNode events = new ClassNode();
            try (InputStream input = CompatibilityRegression.class.getResourceAsStream("ChainEvents.class")) {
                new ClassReader(readAll(input)).accept(events, 0);
            }
            Set<String> finishCalls = new HashSet<String>(Collections.singleton("finish"));
            ClassNode jobClass = new ClassNode();
            try (InputStream input = CompatibilityRegression.class.getResourceAsStream("ChainEvents$ChainJob.class")) {
                new ClassReader(readAll(input)).accept(jobClass, 0);
            }
            for (MethodNode method : jobClass.methods) {
                if ((method.access & Opcodes.ACC_SYNTHETIC) == 0) {
                    continue;
                }
                for (AbstractInsnNode instruction : method.instructions.toArray()) {
                    if (instruction instanceof MethodInsnNode
                            && "finish".equals(((MethodInsnNode) instruction).name)) {
                        finishCalls.add(method.name);
                    }
                }
            }
            for (MethodNode method : events.methods) {
                if (!"startRegionJob".equals(method.name)) {
                    continue;
                }
                boolean finishedPrevious = false;
                boolean replacedJob = false;
                for (AbstractInsnNode instruction : method.instructions.toArray()) {
                    if (!(instruction instanceof MethodInsnNode)) {
                        continue;
                    }
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if (call.owner.endsWith("ChainEvents$ChainJob") && finishCalls.contains(call.name)) {
                        finishedPrevious = true;
                    }
                    if ("put".equals(call.name)) {
                        require(finishedPrevious, "Region start replaced a drop buffer before finishing its owner");
                        replacedJob = true;
                    }
                }
                require(replacedJob, "Region replacement regression did not inspect the job registration");
            }
        } finally {
            jobs.remove(player.getUniqueID());
            pending.remove(player.getUniqueID());
            origins.remove(player.getUniqueID());
            loaderInstance.set(null, previousLoader);
        }
    }

    private static void checkReplacement(DropTestPlayer player, DropTestWorld world) {
        Replacement materials = new Replacement();
        player.capabilities = new PlayerCapabilities();
        player.inventory.currentItem = 2;
        ItemStack pickaxe = new ItemStack(Items.DIAMOND_PICKAXE);
        player.inventory.setInventorySlotContents(2, pickaxe);
        player.inventory.setInventorySlotContents(9, new ItemStack(Blocks.DIRT));
        ItemStack target = Replacement.target(player, 9);
        world.state = Blocks.AIR.getDefaultState();
        world.rejectPlacement = true;
        require(!materials.place(world, player, BlockPos.ORIGIN, target)
                        && player.inventory.getStackInSlot(9).getCount() == 1 && !world.captureBlockSnapshots,
                "Rejected placement consumed dirt or left snapshot capture enabled");
        world.rejectPlacement = false;
        require(materials.place(world, player, BlockPos.ORIGIN, target) && world.state.getBlock() == Blocks.DIRT
                        && player.inventory.getStackInSlot(9).isEmpty() && player.inventory.currentItem == 2
                        && player.getHeldItemMainhand() == pickaxe,
                "Replacement failed to consume the last dirt block without changing the pickaxe");
        ItemStackHandler bag = new ItemStackHandler(3);
        ItemStack wool = new ItemStack(Blocks.WOOL, 1, 14);
        bag.setStackInSlot(0, new ItemStack(Blocks.WOOL, 1, 0));
        bag.setStackInSlot(1, wool.copy().setStackDisplayName("Reserved"));
        bag.setStackInSlot(2, wool.copy());
        BackpackMaterial material = BackpackMaterial.find(bag, wool);
        require(material != null && !material.use(player, wool, () -> false)
                        && bag.getStackInSlot(2).getCount() == 1, "Failed placement lost backpack wool");
        require(material.use(player, wool, () -> true) && bag.getStackInSlot(2).isEmpty()
                        && BackpackMaterial.find(bag, wool) == null && bag.getStackInSlot(0).getCount() == 1
                        && bag.getStackInSlot(1).getCount() == 1, "Backpack used wool with different metadata or tags");
    }

    @SuppressWarnings("unchecked")
    private static Map<UUID, Object> miningMap(String name) throws Exception {
        Field field = ChainEvents.class.getDeclaredField(name);
        field.setAccessible(true);
        return (Map<UUID, Object>) field.get(null);
    }

    private static final class DropTestPlayer extends EntityPlayerMP {
        private DropTestPlayer() {
            super(null, null, null, null);
        }

        @Override public boolean isCreative() { return false; }
        @Override public void addStat(net.minecraft.stats.StatBase stat, int amount) {}

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public void sendStatusMessage(ITextComponent message, boolean actionBar) {
        }
    }

    private static final class DropTestWorld extends WorldServer {
        private List<Entity> spawned;
        private UUID owner;
        private IBlockState state;
        private boolean rejectPlacement;

        private DropTestWorld() {
            super(null, null, null, 0, null);
        }

        @Override public boolean isBlockModifiable(EntityPlayer player, BlockPos pos) { return true; }
        @Override public IBlockState getBlockState(BlockPos pos) { return state; }
        @Override public net.minecraft.tileentity.TileEntity getTileEntity(BlockPos pos) { return null; }
        @Override public boolean mayPlace(Block block, BlockPos pos, boolean skip, EnumFacing side, Entity placer) {
            require(((EntityPlayer) placer).getHeldItemMainhand().getItem() == Items.DIAMOND_PICKAXE,
                    "Temporary hand swap during placement");
            return true;
        }
        @Override public boolean setBlockState(BlockPos pos, IBlockState block, int flags) {
            if (rejectPlacement) return false;
            if (captureBlockSnapshots) capturedBlockSnapshots.add(BlockSnapshot.getBlockSnapshot(this, pos, flags));
            state = block;
            return true;
        }
        @Override public void markAndNotifyBlock(BlockPos pos, net.minecraft.world.chunk.Chunk chunk,
                IBlockState oldState, IBlockState newState, int flags) {}
        @Override public void playSound(EntityPlayer player, BlockPos pos, net.minecraft.util.SoundEvent sound,
                net.minecraft.util.SoundCategory category, float volume, float pitch) {}

        @Override
        public boolean spawnEntity(Entity entity) {
            try {
                require(!miningMap("PENDING_DROPS").containsKey(owner),
                        "Released drops still had an active root capture buffer");
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
            net.minecraftforge.event.entity.EntityJoinWorldEvent event =
                    new net.minecraftforge.event.entity.EntityJoinWorldEvent(entity, this);
            new ChainEvents().onEntityJoin(event);
            require(!event.isCanceled(), "Released drop was recaptured by mining");
            spawned.add(entity);
            return true;
        }

        private int itemTotal() {
            int total = 0;
            for (Entity entity : spawned) {
                if (entity instanceof EntityItem) {
                    total += ((EntityItem) entity).getItem().getCount();
                }
            }
            return total;
        }

        private int experienceTotal() {
            int total = 0;
            for (Entity entity : spawned) {
                if (entity instanceof EntityXPOrb) {
                    total += ((EntityXPOrb) entity).xpValue;
                }
            }
            return total;
        }
    }

    private static void blastTargetInput() {
        for (Object[] entry : new Object[][] {
                { "0", 0L }, { "0k", 0L }, { "0K", 0L }, { "0m", 0L }, { "0M", 0L }, { "20", 20L },
                { "20k", 20000L }, { "20K", 20000L }, { "20m", 20000000L }, { "20M", 20000000L },
                { "1m", 1000000L }, { "00020", 20L }, { "00020k", 20000L }, { "00020m", 20000000L },
                { "000", 0L }, { "9223372036854775807", Long.MAX_VALUE },
                { "9223372036854775k", 9223372036854775000L },
                { "9223372036854775K", 9223372036854775000L },
                { "9223372036854m", 9223372036854000000L } }) {
            require(BlastDropSettings.parseTarget((String) entry[0]) == ((Long) entry[1]).longValue(),
                    "Valid blast target input failed: " + entry[0]);
        }
        for (String invalid : new String[] {
                "", "k", "K", "m", "M", "20kk", "20k0", "20mm", "20m0", "k20", "m20", "-1", "-20k",
                "+20k", "1.5", "1.5k", "1.5m", " 20k", "20k ", "20 k", "9223372036854775808",
                "9223372036854776k", "9223372036854776K", "9223372036855m",
                "9223372036854775808k", "9223372036854775808m" }) {
            require(BlastDropSettings.parseTarget(invalid) == -1L, "Invalid blast target was accepted: " + invalid);
        }
    }

    private static void blastTargets() throws Exception {
        EntityPlayerMP player = testPlayer();
        EntityPlayerMP other = testPlayer();
        for (ChainMode mode : ChainMode.values()) {
            if (mode.isBlast()) {
                require(BlastDropSettings.getTarget(player, mode) == 0L, "New blast target must preserve hold mode");
                BlastDropSettings.setTarget(player, mode, mode.id() * 10L);
                require(BlastDropSettings.getTarget(other, mode) == 0L, "Blast targets leaked between players");
            } else {
                expectInvalid(() -> BlastDropSettings.setTarget(player, mode, 1L));
            }
        }
        expectInvalid(() -> BlastDropSettings.setTarget(player, ChainMode.BLAST_SAME, -1L));
        for (ChainMode mode : ChainMode.values()) {
            if (mode.isBlast()) {
                require(BlastDropSettings.getTarget(player, mode) == mode.id() * 10L,
                        "Saving one blast mode changed another");
            }
        }
        BlastDropSettings.setTarget(player, ChainMode.BLAST_SAME, Long.MAX_VALUE);
        NBTTagCompound saved = player.getEntityData().copy();
        EntityPlayerMP reloaded = testPlayer();
        reloaded.getEntityData().merge(saved);
        require(BlastDropSettings.getTarget(reloaded, ChainMode.BLAST_SAME) == Long.MAX_VALUE,
                "Long target was not stored in player NBT");
        player.getEntityData().setString("unrelated", "original");
        other.getEntityData().setString("unrelated", "new");
        BlastDropSettings.copy(player, other);
        require(BlastDropSettings.getTarget(other, ChainMode.BLAST_LOGS) == 60L
                && "new".equals(other.getEntityData().getString("unrelated")),
                "Respawn lost blast targets or copied unrelated player data");
        BlastDropSettings.setTarget(other, ChainMode.BLAST_LOGS, 0L);
        require(BlastDropSettings.getTarget(player, ChainMode.BLAST_LOGS) == 60L,
                "Cloned settings share mutable NBT");

        ItemStack tool = new ItemStack(Items.DIAMOND_PICKAXE);
        Class<?> jobType = Class.forName(ChainEvents.class.getName() + "$ChainJob");
        Class<?> dropsType = Class.forName(ChainEvents.class.getName() + "$DropBuffer");
        Object job = allocate(jobType);
        Constructor<?> dropsConstructor = dropsType.getDeclaredConstructor(boolean.class);
        dropsConstructor.setAccessible(true);
        Object drops = dropsConstructor.newInstance(true);
        setField(job, "player", player);
        setField(job, "drops", drops);
        setField(job, "dropTarget", Long.valueOf(4L));
        setField(job, "toolSlot", Integer.valueOf(0));
        player.inventory.setInventorySlotContents(0, tool);
        Method continueJob = jobType.getDeclaredMethod("canContinue");
        Method reached = jobType.getDeclaredMethod("targetReached");
        Method toolUnchanged = jobType.getDeclaredMethod("isToolSlotUnchanged");
        continueJob.setAccessible(true);
        reached.setAccessible(true);
        toolUnchanged.setAccessible(true);
        require(Boolean.TRUE.equals(continueJob.invoke(job)), "Key release stopped a targeted blast");
        setField(drops, "itemCount", Long.valueOf(3L));
        require(Boolean.FALSE.equals(reached.invoke(job)), "Blast stopped below its drop target");
        for (long count : new long[] { 4L, 7L, Long.MAX_VALUE }) {
            setField(drops, "itemCount", Long.valueOf(count));
            require(Boolean.TRUE.equals(reached.invoke(job)), "Blast did not stop at or above its drop target");
        }
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Unchanged held tool stopped blasting");
        tool.setItemDamage(40);
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Durability wear stopped an automatic blast");
        tool.setTagCompound(new NBTTagCompound());
        tool.getTagCompound().setInteger("energy", 5000);
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Tool energy state stopped an automatic blast");
        tool.getTagCompound().setInteger("energy", 4000);
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Tool energy consumption stopped blasting");
        player.inventory.setInventorySlotContents(0, tool.copy());
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Identical tool replacement stopped auto blasting");
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.IRON_PICKAXE));
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Changing held item type stopped auto blasting");
        player.inventory.setInventorySlotContents(0, tool);
        tool.setCount(2);
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Changing held stack count stopped auto blasting");
        tool.setCount(1);
        player.inventory.currentItem = 1;
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Changing hotbar slot stopped auto blasting");
        player.inventory.currentItem = 0;
        player.inventory.setInventorySlotContents(0, ItemStack.EMPTY);
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Empty held slot stopped auto blasting");
        setField(job, "dropTarget", Long.valueOf(0L));
        require(Boolean.FALSE.equals(continueJob.invoke(job)) && Boolean.FALSE.equals(reached.invoke(job)),
                "Zero target did not preserve release-to-stop behavior");
        player.inventory.setInventorySlotContents(0, new ItemStack(Items.IRON_PICKAXE));
        require(Boolean.TRUE.equals(toolUnchanged.invoke(job)), "Zero target lost same-slot tool refill behavior");
        player.inventory.currentItem = 1;
        require(Boolean.FALSE.equals(toolUnchanged.invoke(job)), "Zero target lost its original selected-slot guard");
        player.inventory.currentItem = 0;
        Field heldField = ChainEvents.class.getDeclaredField("HELD_KEYS");
        heldField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Set<UUID> held = (Set<UUID>) heldField.get(null);
        held.add(player.getUniqueID());
        try {
            require(Boolean.TRUE.equals(continueJob.invoke(job)), "Zero target did not allow held-key blasting");
        } finally {
            held.remove(player.getUniqueID());
        }

        WorldServer emptyWorld = (WorldServer) allocate(WorldServer.class);
        Field worldInfo = World.class.getDeclaredField("worldInfo");
        worldInfo.setAccessible(true);
        worldInfo.set(emptyWorld, new WorldInfo(new NBTTagCompound()));
        player.world = emptyWorld;
        setField(job, "world", emptyWorld);
        setField(job, "mode", ChainMode.BLAST_ANY);
        setField(job, "targetBlock", Blocks.STONE);
        setField(job, "frontier", new ArrayDeque<Object>());
        setField(job, "dropTarget", Long.valueOf(4L));
        Field jobsField = ChainEvents.class.getDeclaredField("ACTIVE_JOBS");
        jobsField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<UUID, Object> jobs = (Map<UUID, Object>) jobsField.get(null);
        Field finished = jobType.getDeclaredField("finished");
        finished.setAccessible(true);
        jobs.put(player.getUniqueID(), job);
        ChainEvents.stopAutomaticBlast(player);
        require(finished.getBoolean(job) && !jobs.containsKey(player.getUniqueID()),
                "Wheel stop did not finish and remove the player's automatic blast");
        setField(job, "finished", Boolean.FALSE);
        setField(job, "dropTarget", Long.valueOf(0L));
        jobs.put(player.getUniqueID(), job);
        try {
            ChainEvents.stopAutomaticBlast(player);
            require(!finished.getBoolean(job) && jobs.get(player.getUniqueID()) == job,
                    "Wheel stop changed a zero-target held-key blast");
        } finally {
            jobs.remove(player.getUniqueID());
        }
    }

    private static void regionLifecycle() throws Exception {
        EntityPlayerMP player = testPlayer();
        WorldServer selectedWorld = (WorldServer) allocate(WorldServer.class);
        player.world = (WorldServer) allocate(WorldServer.class);
        Class<?> boxType = Class.forName(ChainEvents.class.getName() + "$RegionBox");
        Constructor<?> constructor = boxType.getDeclaredConstructor(WorldServer.class, BlockPos.class, BlockPos.class);
        constructor.setAccessible(true);
        Object box = constructor.newInstance(selectedWorld, new BlockPos(0, 64, 0), new BlockPos(1, 65, 1));
        Field pendingField = ChainEvents.class.getDeclaredField("PENDING_REGIONS");
        pendingField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<UUID, Object> pending = (Map<UUID, Object>) pendingField.get(null);
        ChainEvents events = new ChainEvents();
        ChainEvents.setMode(player, ChainMode.REGION.id());
        try {
            pending.put(player.getUniqueID(), box);
            ChainEvents.controlRegion(player, RegionAction.START, false, -1);
            require(!pending.containsKey(player.getUniqueID()), "A region from another world was retained on start");

            pending.put(player.getUniqueID(), box);
            events.onDimensionChange(new net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerChangedDimensionEvent(
                    player, 0, -1));
            require(!pending.containsKey(player.getUniqueID()), "Dimension change retained a pending region");

            pending.put(player.getUniqueID(), box);
            EntityPlayerMP replacement = testPlayer();
            replacement.setUniqueId(player.getUniqueID());
            events.onClone(new net.minecraftforge.event.entity.player.PlayerEvent.Clone(replacement, player, true));
            require(!pending.containsKey(player.getUniqueID()), "Respawn retained a pending region");

            pending.put(player.getUniqueID(), box);
            events.onLogout(new net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent(player));
            require(!pending.containsKey(player.getUniqueID()), "Logout retained a pending region");
        } finally {
            events.onLogout(new net.minecraftforge.fml.common.gameevent.PlayerEvent.PlayerLoggedOutEvent(player));
        }
    }

    private static EntityPlayerMP testPlayer() throws Exception {
        EntityPlayerMP player = (EntityPlayerMP) allocate(EntityPlayerMP.class);
        player.setUniqueId(UUID.randomUUID());
        player.inventory = new InventoryPlayer(player);
        Field profile = EntityPlayer.class.getDeclaredField("gameProfile");
        profile.setAccessible(true);
        profile.set(player, new GameProfile(player.getUniqueID(), "blast-regression"));
        return player;
    }

    private static Object allocate(Class<?> type) throws Exception {
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field instance = unsafeType.getDeclaredField("theUnsafe");
        instance.setAccessible(true);
        return unsafeType.getMethod("allocateInstance", Class.class).invoke(instance.get(null), type);
    }

    private static void setField(Object instance, String name, Object value) throws Exception {
        Field field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(instance, value);
    }

    private static void config() throws Exception {
        require(Config.DEFAULT_BLOCK_BLACKLIST.isEmpty(), "Blacklist default is not empty");
        require(Config.normalizeRule(repeat('a', 119)) == null, "Implicit namespace exceeded entry limit");
        require(Config.normalizeRule(repeat('a', 118)).length() == 128, "Valid maximum ID was rejected");
        List<String> expected = Arrays.asList("minecraft:stone", "ore:oretin", "techmod:*_danger");
        require(expected.equals(Config.parseWhitelistText(
                "stone,\nMinecraft:STONE; ore:oreTin\ntechmod:*_danger\n#ignored\nbad id")),
                "Rule normalization changed");
        Path directory = Files.createTempDirectory("veinminerplus-rules-regression");
        Path file = directory.resolve("veinminerplus.cfg");
        Path clientFile = directory.resolve("veinminerplus-client.cfg");
        try {
            Field minecraftHome = FMLInjectionData.class.getDeclaredField("minecraftHome");
            minecraftHome.setAccessible(true);
            minecraftHome.set(null, directory.toFile());
            Files.write(clientFile, Arrays.asList("client {", "    B:customStartupAnimation=false", "}"));
            ClientConfig client = new ClientConfig(clientFile.toFile());
            require(!client.isGammaOverrideEnabled(), "Gamma override must default to off");
            for (boolean enabled : new boolean[] { true, false }) {
                client.setGammaOverride(enabled);
                client = new ClientConfig(clientFile.toFile());
                require(client.isGammaOverrideEnabled() == enabled, "Gamma override did not survive reload");
                Configuration saved = new Configuration(clientFile.toFile());
                require(!saved.get(Configuration.CATEGORY_CLIENT, "customStartupAnimation", true).getBoolean(),
                        "Saving gamma changed the startup animation setting");
            }
            Bootstrap.register();
            EntityPlayerMP player = testPlayer();
            ItemStack wool = new ItemStack(Blocks.WOOL, 8, 14).setStackDisplayName("Roof");
            player.inventory.setInventorySlotContents(9, wool);
            client.rememberReplacement(Replacement.target(player, 9));
            ItemStack target = new ClientConfig(clientFile.toFile()).lastReplacement();
            player.inventory.setInventorySlotContents(9, new ItemStack(Blocks.WOOL, 1, 0).setStackDisplayName("Roof"));
            player.inventory.setInventorySlotContents(10, new ItemStack(Blocks.WOOL, 1, 14));
            require(Replacement.findSlot(player, target) == -1, "Reused wool with different metadata or tags");
            wool.setCount(3);
            player.inventory.setInventorySlotContents(26, wool);
            require(Replacement.findSlot(player, target) == 26, "Lost replacement after reload and restock");
            Config.load(file.toFile());
            require(Config.blockBlacklist.isEmpty(), "New configuration enables a blacklist");
            require(!Config.isBlockBlacklisted(Blocks.STONE.getDefaultState()), "Default blocks stone");
            Config.blockBlacklist = new ArrayList<String>(expected);
            Config.save();
            Config.blockBlacklist.clear();
            require(!Config.isBlockBlacklisted(Blocks.STONE.getDefaultState()), "Cleared rules still block stone");
            UnGeneratedChunkOptimization.cacheResult(10, 20, Collections.<BlockPos>emptyList());
            Config.load(file.toFile());
            require(Config.maxBlastBlocks == Config.DEFAULT_MAX_BLAST_BLOCKS, "Default blast limit did not survive config reload");
            require(expected.equals(Config.blockBlacklist), "Blacklist did not persist");
            require(Config.isBlockBlacklisted(Blocks.STONE.getDefaultState()), "Reload ignored blacklist");
            require(UnGeneratedChunkOptimization.getCachedResult(10, 20) == null,
                    "Config reload retained an obsolete chunk scan");
            debugCommand(file);
        } finally {
            Files.deleteIfExists(clientFile);
            Files.deleteIfExists(file);
            Files.deleteIfExists(directory);
        }
    }

    private static void debugCommand(Path file) throws Exception {
        CommandHandler manager = new CommandHandler() {
            @Override
            protected MinecraftServer getServer() {
                return null;
            }
        };
        CommandEvents.register(manager);
        ICommand command = manager.getCommands().get("veinminerplus");
        require(command != null, "VeinMinerPlus command was not registered");
        List<ITextComponent> messages = new ArrayList<ITextComponent>();
        ICommandSender console = commandSender(true, messages);
        require(command.checkPermission(null, console), "Administrator cannot use VeinMinerPlus commands");
        require(!command.checkPermission(null, commandSender(false, messages)),
                "VeinMinerPlus command lost permission level 2");
        require(command.getTabCompletions(null, console, new String[] { "" }, null)
                .containsAll(Arrays.asList("gui", "debug")), "Debug subcommand was not suggested");
        require(command.getTabCompletions(null, console, new String[] { "debug", "" }, null)
                .containsAll(Arrays.asList("true", "false")), "Debug boolean values were not suggested");
        require(!Config.debugLogging, "Debug logging is enabled by default");
        command.execute(null, console, new String[] { "debug", "true" });
        require(Config.debugLogging, "Debug true was not immediately applied");
        Config.debugLogging = false;
        Config.load(file.toFile());
        require(Config.debugLogging, "Debug true was not saved to disk");
        command.execute(null, console, new String[] { "debug", "false" });
        require(!Config.debugLogging, "Debug false was not immediately applied");
        Config.debugLogging = true;
        Config.load(file.toFile());
        require(!Config.debugLogging, "Debug false was not saved to disk");
        require(messages.size() == 2
                && "message.veinminerplus.debug_enabled".equals(((TextComponentTranslation) messages.get(0)).getKey())
                && "message.veinminerplus.debug_disabled".equals(((TextComponentTranslation) messages.get(1)).getKey()),
                "Debug command feedback did not reflect the saved value");
        for (String[] invalid : new String[][] {
                { "debug" }, { "debug", "invalid" }, { "debug", "true", "extra" } }) {
            try {
                command.execute(null, console, invalid);
                throw new AssertionError("Invalid debug command was accepted: " + Arrays.toString(invalid));
            } catch (WrongUsageException expected) {
                require(!Config.debugLogging, "Invalid debug command changed the config");
            }
        }
    }

    private static ICommandSender commandSender(boolean administrator, List<ITextComponent> messages) {
        return (ICommandSender) Proxy.newProxyInstance(CompatibilityRegression.class.getClassLoader(),
                new Class<?>[] { ICommandSender.class }, (proxy, method, arguments) -> {
                    if ("canUseCommand".equals(method.getName())) {
                        require(Integer.valueOf(2).equals(arguments[0]), "Unexpected command permission level");
                        return administrator;
                    }
                    if ("sendMessage".equals(method.getName())) {
                        messages.add((ITextComponent) arguments[0]);
                        return null;
                    }
                    throw new AssertionError("Debug command required a player: " + method.getName());
                });
    }

    private static void blacklist() throws Exception {
        IBlockState stone = Blocks.STONE.getDefaultState();
        Config.blockBlacklist = new ArrayList<String>(Collections.singletonList("minecraft:stone"));
        Method eligibility = ChainEvents.class.getDeclaredMethod("eligibilityFailure", WorldServer.class,
                EntityPlayerMP.class, BlockPos.class, IBlockState.class, Block.class, ChainMode.class, Set.class);
        eligibility.setAccessible(true);
        for (ChainMode mode : ChainMode.values()) {
            require("blacklisted".equals(eligibility.invoke(null, null, null, null, stone, Blocks.STONE,
                    mode, Collections.singleton("minecraft:stone"))), "Blacklist failed in " + mode);
        }
        UnGeneratedChunkOptimization.cacheResult(10, 20, Collections.<BlockPos>emptyList());
        UnGeneratedChunkOptimization.cacheResult(11, 20, Collections.singletonList(new BlockPos(176, 64, 320)));
        require(Config.isBlockBlacklisted(stone), "Blacklist changed unexpectedly");
        require(UnGeneratedChunkOptimization.getCachedResult(10, 20) != null
                && UnGeneratedChunkOptimization.getCachedResult(11, 20) != null,
                "Unchanged rules discarded chunk scans");
        Config.blockBlacklist.clear();
        require(!Config.isBlockBlacklisted(stone), "Server matcher retained removed rules");
        require(UnGeneratedChunkOptimization.getCachedResult(10, 20) == null
                && UnGeneratedChunkOptimization.getCachedResult(11, 20) == null,
                "Removing blacklist retained partial or empty chunk scans");
        IBlockState red = Blocks.WOOL.getDefaultState().withProperty(BlockColored.COLOR, EnumDyeColor.RED);
        IBlockState blue = Blocks.WOOL.getDefaultState().withProperty(BlockColored.COLOR, EnumDyeColor.BLUE);
        OreDictionary.registerOre("vmpRegressionRedWool",
                new ItemStack(Blocks.WOOL, 1, EnumDyeColor.RED.getMetadata()));
        Config.blockBlacklist = Collections.singletonList("ore:vmpregressionredwool");
        require(Config.isBlockBlacklisted(red), "Metadata OreDictionary rule did not match");
        require(!Config.isBlockBlacklisted(blue), "Matcher cached one metadata result for every block state");
        Config.blockBlacklist = Collections.singletonList("minecraft:w*");
        require(Config.isBlockBlacklisted(blue) && !Config.isBlockBlacklisted(stone), "Wildcard rule failed");
        Config.blockBlacklist = Collections.singletonList("minecraft:stone");
        Config.setClientBlacklist("minecraft:wool");
        require(!Config.isClientBlockBlacklisted(stone) && Config.isClientBlockBlacklisted(blue),
                "Client ignored the server's separate blacklist");
        Config.resetClientBlacklist();
        require(!Config.isClientBlockBlacklisted(blue), "Disconnect did not reset client rules");
        Config.blockBlacklist = new ArrayList<String>();
    }

    private static void optionalAe() throws Exception {
        try (NoAeLoader loader = new NoAeLoader()) {
            Class<?> compat = loader.loadClass(AeStorageCompat.class.getName());
            Method supported = compat.getDeclaredMethod("isMagnetSupported");
            supported.setAccessible(true);
            require(Boolean.FALSE.equals(supported.invoke(null)), "Missing AE reported magnet support");
            Method insert = compat.getDeclaredMethod("insertDrops", EntityPlayerMP.class, List.class);
            insert.setAccessible(true);
            insert.invoke(null, null, Collections.singletonList("nonempty"));
        }
    }

    private static void lateOreRegistration() {
        IBlockState blue = Blocks.WOOL.getDefaultState().withProperty(BlockColored.COLOR, EnumDyeColor.BLUE);
        Config.blockBlacklist = Collections.singletonList("ore:vmplateregisterblue");
        Config.setClientBlacklist("ore:vmplateregisterblue");
        require(!Config.isBlockBlacklisted(blue) && !Config.isClientBlockBlacklisted(blue),
                "Unregistered ore rule unexpectedly matched");
        UnGeneratedChunkOptimization.cacheResult(10, 20, Collections.<BlockPos>emptyList());
        ChainEvents events = new ChainEvents();
        try {
            ItemStack registered = new ItemStack(Blocks.WOOL, 1, EnumDyeColor.BLUE.getMetadata());
            OreDictionary.registerOre("vmpLateRegisterBlue", registered);
            // The headless runner does not apply Forge's event subscription transformer.
            events.onOreRegister(new OreDictionary.OreRegisterEvent("vmpLateRegisterBlue", registered));
            require(Config.isBlockBlacklisted(blue) && Config.isClientBlockBlacklisted(blue),
                    "OreRegisterEvent retained server or client negative matching results");
            require(UnGeneratedChunkOptimization.getCachedResult(10, 20) == null,
                    "OreRegisterEvent retained an obsolete sparse chunk result");
        } finally {
            Config.blockBlacklist = new ArrayList<String>();
            Config.resetClientBlacklist();
        }
    }

    private static void aeApi(File file) throws Exception {
        ClassNode adapter = new ClassNode();
        try (InputStream input = CompatibilityRegression.class.getResourceAsStream("AeStorageCompat$Ae2.class")) {
            require(input != null, "Compiled AE adapter is missing");
            new ClassReader(readAll(input)).accept(adapter, 0);
        }
        int references = 0;
        try (ApiClasses api = new ApiClasses(file)) {
            for (MethodNode method : adapter.methods) {
                for (AbstractInsnNode instruction : method.instructions.toArray()) {
                    if (instruction instanceof MethodInsnNode) {
                        MethodInsnNode call = (MethodInsnNode) instruction;
                        if (call.owner.startsWith("appeng/")) {
                            require(api.hasMember(call.owner, call.name, call.desc, true, new HashSet<String>()),
                                    file.getName() + " lacks " + call.owner + "." + call.name + call.desc);
                            references++;
                        }
                    } else if (instruction instanceof FieldInsnNode) {
                        FieldInsnNode access = (FieldInsnNode) instruction;
                        if (access.owner.startsWith("appeng/")) {
                            require(api.hasMember(access.owner, access.name, access.desc, false,
                                    new HashSet<String>()), file.getName() + " lacks " + access.owner + "." + access.name);
                            references++;
                        }
                    }
                }
            }
        }
        require(references > 20, "AE API regression did not inspect the complete adapter");
        System.out.println("AE binary API compatible: " + file.getName() + " (" + references + " references).");
    }

    private static String repeat(char value, int count) {
        char[] result = new char[count];
        Arrays.fill(result, value);
        return new String(result);
    }

    private static byte[] readAll(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) >= 0) {
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static void expectInvalid(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Oversized or malformed rules were silently accepted");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static final class NoAeLoader extends URLClassLoader {
        NoAeLoader() {
            super(new URL[] { AeStorageCompat.class.getProtectionDomain().getCodeSource().getLocation() },
                    CompatibilityRegression.class.getClassLoader());
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (name.startsWith("appeng.") || name.startsWith("baubles.")
                    || name.startsWith(AeStorageCompat.class.getName() + "$")) {
                throw new AssertionError("Missing AE touched optional code: " + name);
            }
            if (name.equals("net.minecraftforge.fml.common.Loader") || name.equals(AeStorageCompat.class.getName())) {
                Class<?> type = findLoadedClass(name);
                if (type == null) {
                    if (name.equals(AeStorageCompat.class.getName())) {
                        type = findClass(name);
                    } else {
                        ClassWriter writer = new ClassWriter(0);
                        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, name.replace('.', '/'), null,
                                "java/lang/Object", null);
                        MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                                "isModLoaded", "(Ljava/lang/String;)Z", null, null);
                        method.visitCode();
                        method.visitInsn(Opcodes.ICONST_0);
                        method.visitInsn(Opcodes.IRETURN);
                        method.visitMaxs(1, 1);
                        method.visitEnd();
                        writer.visitEnd();
                        byte[] bytes = writer.toByteArray();
                        type = defineClass(name, bytes, 0, bytes.length);
                    }
                }
                if (resolve) {
                    resolveClass(type);
                }
                return type;
            }
            return super.loadClass(name, resolve);
        }
    }

    private static final class ApiClasses implements AutoCloseable {
        private final ZipFile zip;
        private final Map<String, ClassNode> classes = new HashMap<String, ClassNode>();

        ApiClasses(File file) throws Exception {
            zip = new ZipFile(file);
        }

        boolean hasMember(String owner, String name, String descriptor, boolean method, Set<String> visited)
                throws Exception {
            if (owner == null || !visited.add(owner)) {
                return false;
            }
            ClassNode type = classes.get(owner);
            if (type == null) {
                if (zip.getEntry(owner + ".class") == null) {
                    return false;
                }
                type = new ClassNode();
                try (InputStream input = zip.getInputStream(zip.getEntry(owner + ".class"))) {
                    new ClassReader(readAll(input)).accept(type,
                            ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                }
                classes.put(owner, type);
            }
            if (method) {
                for (MethodNode candidate : type.methods) {
                    if (name.equals(candidate.name) && descriptor.equals(candidate.desc)) {
                        return true;
                    }
                }
                if ("<init>".equals(name)) {
                    return false;
                }
            } else {
                for (FieldNode candidate : type.fields) {
                    if (name.equals(candidate.name) && descriptor.equals(candidate.desc)) {
                        return true;
                    }
                }
            }
            if (hasMember(type.superName, name, descriptor, method, visited)) {
                return true;
            }
            for (String implemented : type.interfaces) {
                if (hasMember(implemented, name, descriptor, method, visited)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public void close() throws Exception {
            zip.close();
        }
    }
}
