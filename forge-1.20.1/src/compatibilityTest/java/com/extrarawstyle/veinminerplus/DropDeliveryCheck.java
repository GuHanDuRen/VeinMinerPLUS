package com.extrarawstyle.veinminerplus;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.core.file.CommentedFileConfig;
import com.mojang.authlib.GameProfile;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.stats.Stat;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.storage.loot.LootDataManager;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.capabilities.ICapabilityProvider;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.event.entity.player.PlayerDestroyItemEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventListenerHelper;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.ForgeRegistry;
import net.minecraftforge.registries.RegistryObject;

public final class DropDeliveryCheck {
    private static ChainEvents events;
    private static final BlockPos ORIGIN = BlockPos.ZERO;

    private static void checkClientPersistence() throws Exception {
        var file = Files.createTempFile("veinminerplus-client-", ".toml");
        try {
            Files.writeString(file, "customStartupAnimation = false\n");
            TestPlayer player = allocate(TestPlayer.class);
            setBase(player, Player.class, "inventory", new Inventory(player));
            var block = new ItemStack(Blocks.GLASS, 8).setHoverName(Component.literal("Window"));
            player.getInventory().setItem(9, block);
            for (boolean enabled : List.of(true, false)) {
                try (var config = CommentedFileConfig.builder(file).sync().build()) {
                    config.load();
                    ClientConfig.SPEC.setConfig(config);
                    if (enabled) {
                        ClientConfig.rememberReplacement(Replacement.target(player, 9));
                        player.getInventory().setItem(9, new ItemStack(Blocks.GLASS));
                    } else {
                        ItemStack target = ClientConfig.lastReplacement();
                        require(Replacement.findSlot(player, target) == -1, "Reused old slot with different tags");
                        player.getInventory().setItem(26, block.copyWithCount(3));
                        require(Replacement.findSlot(player, target) == 26, "Lost replacement after reload and restock");
                    }
                    require(ClientConfig.toggleGammaOverride() == enabled, "Unexpected gamma override state");
                }
                try (var saved = CommentedFileConfig.of(file)) {
                    saved.load();
                    require(Boolean.valueOf(enabled).equals(saved.get("gammaOverride")), "Gamma override not saved");
                    require(Boolean.FALSE.equals(saved.get("customStartupAnimation")), "Startup setting changed");
                }
            }
        } finally {
            ClientConfig.SPEC.setConfig(null);
            Files.deleteIfExists(file);
        }
    }

    @SuppressWarnings("unchecked")
    public static void main(String[] arguments) throws Exception {
        LoadingModList.of(List.of(), List.of(), null);
        // Standalone checks do not run Forge's event-constructor bytecode transformer.
        primeEventType(NetworkEvent.class);
        primeEventType(PlayerDestroyItemEvent.class);
        for (Class<?> type : NetworkEvent.class.getDeclaredClasses()) {
            if (Event.class.isAssignableFrom(type)) primeEventType(type);
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        checkClientPersistence();
        events = new ChainEvents();
        CommentedConfig config = CommentedConfig.inMemory();
        Config.SPEC.correct(config);
        Config.SPEC.setConfig(config);
        require(Config.MAX_BLAST_BLOCKS.get() == Config.DEFAULT_MAX_BLAST_BLOCKS, "Incorrect default blast limit");
        require(Config.DEFAULT_BLAST_SEARCH_DISTANCE == 64 && Config.BLAST_SEARCH_DISTANCE.getDefault() == 64
                        && Config.BLAST_SEARCH_DISTANCE.get() == 64,
                "Forge blast distance constant and config spec must default to 64");
        Config.BLAST_SEARCH_DISTANCE.set(3);
        config.remove("blastSearchDistance");
        Config.SPEC.correct(config);
        Config.SPEC.setConfig(config);
        require(Config.BLAST_SEARCH_DISTANCE.get() == 64, "Config spec reset did not restore blast distance 64");
        Config.CONSUME_HUNGER.set(true);
        ModList.of(List.of(), List.of());
        set(ModList.get(), "indexedMods", Map.of());
        Field fluid = field(RegistryObject.class, "value");
        fluid.set(ForgeMod.EMPTY_TYPE, new FluidType(FluidType.Properties.create()));
        set(FluidType.SIZE, "instance", 1);
        set(FluidType.SIZE, "supplier", null);
        NetworkHandler.register();

        Class<?> dropType = Class.forName(ChainEvents.class.getName() + "$DropBuffer");
        Class<?> jobType = Class.forName(ChainEvents.class.getName() + "$ChainJob");
        var constructor = dropType.getDeclaredConstructor(boolean.class);
        constructor.setAccessible(true);
        Object drops = constructor.newInstance(false);
        Object job = allocate(jobType);
        Method add = method(dropType, "add", ItemStack.class);
        Method xp = method(dropType, "addExperience", int.class);
        Method empty = method(dropType, "isEmpty");
        Method tick = method(jobType, "tick");
        Method flush = method(jobType, "flushDrops");
        Method pause = method(jobType, "pauseWithoutBlocker");
        Method blocker = method(jobType, "pause", BlockPos.class);
        Map<UUID, Object> pending = (Map<UUID, Object>) field(ChainEvents.class, "PENDING_DROPS").get(null);
        Map<UUID, BlockPos> origins = (Map<UUID, BlockPos>) field(ChainEvents.class, "PENDING_DROP_ORIGINS").get(null);
        Map<UUID, Object> jobs = (Map<UUID, Object>) field(ChainEvents.class, "ACTIVE_JOBS").get(null);
        ThreadLocal<Object> capturing = (ThreadLocal<Object>) field(ChainEvents.class, "CAPTURING_DROPS").get(null);
        TestLevel level = level();
        TestPlayer player = allocate(TestPlayer.class);
        player.setUUID(UUID.randomUUID());
        player.testLevel = level;
        setBase(player, Entity.class, "position", Vec3.ZERO);
        player.connection = allocate(TestListener.class);
        setBase(player.connection, ServerGamePacketListenerImpl.class, "connection", allocate(TestConnection.class));
        level.owner = player.getUUID();
        set(job, "player", player);
        set(job, "level", level);
        set(job, "drops", drops);
        set(job, "origin", ORIGIN);
        set(job, "mode", ChainMode.REGION);
        set(job, "targetBlock", Blocks.STONE);
        set(job, "frontier", new ArrayDeque<>());
        set(job, "region", true);
        set(job, "paused", true);
        set(job, "regionMin", ORIGIN);
        set(job, "regionMax", new BlockPos(1, 1, 1));
        jobs.put(player.getUUID(), job);
        try {
            pending.put(player.getUUID(), drops);
            origins.put(player.getUUID(), ORIGIN);
            ItemEntity root = new ItemEntity(level, 0, 0, 0, new ItemStack(Items.DIAMOND, 48));
            var captured = new EntityJoinLevelEvent(root, level);
            events.onEntityJoinLevel(captured);
            require(captured.isCanceled(), "Root block drops were not captured");
            for (int i = 0; i < 39; i++) tick.invoke(job);
            require(level.items == 0 && !(boolean) empty.invoke(drops), "Drops emitted before tick 40");
            tick.invoke(job);
            require(level.items == 48 && level.entities == 1 && (boolean) empty.invoke(drops),
                    "Tick 40 did not release the actual captured drops");
            flush.invoke(job);
            require(level.entities == 1, "Repeated flush duplicated items");
            capturing.set(drops);
            try {
                var event = new EntityJoinLevelEvent(new ExperienceOrb(level, 0, 0, 0, 7), level);
                events.onEntityJoinLevel(event);
                require(event.isCanceled(), "Direct harvest XP was not captured");
            } finally {
                capturing.remove();
            }
            for (int i = 0; i < 40; i++) tick.invoke(job);
            require(level.experience == 7 && (boolean) empty.invoke(drops), "XP-only periodic release failed");
            add.invoke(drops, new ItemStack(Items.IRON_INGOT, 5));
            xp.invoke(drops, 3);
            pending.put(player.getUUID(), drops);
            origins.put(player.getUUID(), ORIGIN);
            set(job, "paused", false);
            pause.invoke(job);
            require(level.items == 53 && level.experience == 10 && (boolean) empty.invoke(drops),
                    "Manual pause retained items or XP");
            int emitted = level.entities;
            pause.invoke(job);
            flush.invoke(job);
            require(level.entities == emitted, "Repeated pause duplicated earned drops");
            add.invoke(drops, new ItemStack(Items.IRON_INGOT, 3));
            blocker.invoke(job, ORIGIN);
            require(level.items == 56 && (boolean) empty.invoke(drops), "Blocking pause retained items");
            add.invoke(drops, new ItemStack(Items.IRON_INGOT, 2));
            xp.invoke(drops, 5);
            TestLevel destination = level();
            destination.owner = player.getUUID();
            destination.rules.getRule(GameRules.RULE_DOBLOCKDROPS).set(false, null);
            set(job, "ticksSinceDropFlush", 39);
            player.testLevel = destination;
            level.forbidBlockReads = true;
            tick.invoke(job);
            require(destination.items == 2 && destination.experience == 5 && (boolean) empty.invoke(drops)
                            && field(dropType, "itemCount").getLong(drops) == 58 && !jobs.containsKey(player.getUUID()),
                    "Dimension boundary lost earned item/XP with destination doTileDrops=false, reset targets, or retained the job");
            require(capturing.get() == null && !pending.containsKey(player.getUUID())
                            && !origins.containsKey(player.getUUID()), "Capture state leaked after delivery");
        } finally {
            jobs.remove(player.getUUID(), job);
            pending.remove(player.getUUID(), drops);
            origins.remove(player.getUUID());
            capturing.remove();
        }
        checkCompetingCollectors(dropType, jobType, player);
        checkQuartzAfterDebris(jobType, player, drops);
        checkHarvestPermission(player, jobs);
        checkRegionReplacement(player, jobs);
        checkRegionSpeed(player, jobs);
        require(XrayClientState.canAccept(new ItemStack(Blocks.STONE))
                        && XrayClientState.canAccept(new ItemStack(Blocks.DIAMOND_ORE))
                        && !XrayClientState.canAccept(new ItemStack(Items.DIAMOND))
                        && !XrayClientState.canAccept(ItemStack.EMPTY),
                "X-ray selection must accept ordinary blocks and ores but reject loose items and empty slots");
        checkReadOnlyObservers(dropType, player);
        if (List.of(arguments).contains("--spawn-rejection-diagnostics")) diagnoseRejectedEntityDelivery(dropType, player);
        System.out.println("Forge 1.20.1 drop checks passed: capture, actual tick40 item/XP delivery, both pause paths,"
                + " no duplicates, cumulative targets, tick40 dimension boundary, nearest/same-world ownership,"
                + " competing collector item/XP isolation, release guard cleanup, custom harvest rejection, read-only observers.");
    }

    @SuppressWarnings("unchecked")
    private static void checkReadOnlyObservers(Class<?> dropType, TestPlayer player) throws Exception {
        var constructor = dropType.getDeclaredConstructor(boolean.class);
        constructor.setAccessible(true);
        Object drops = constructor.newInstance(false);
        method(dropType, "add", ItemStack.class).invoke(drops, new ItemStack(Items.IRON_INGOT, 5));
        Field itemCount = field(dropType, "itemCount");
        Map<UUID, Object> pending = (Map<UUID, Object>) field(ChainEvents.class, "PENDING_DROPS").get(null);
        Map<UUID, BlockPos> origins = (Map<UUID, BlockPos>) field(ChainEvents.class, "PENDING_DROP_ORIGINS").get(null);
        ThreadLocal<Object> capturing = (ThreadLocal<Object>) field(ChainEvents.class, "CAPTURING_DROPS").get(null);
        ThreadLocal<Boolean> releasing = (ThreadLocal<Boolean>) field(ChainEvents.class, "RELEASING_DROPS").get(null);
        Map<ItemEntity, ItemStack> snapshots = (Map<ItemEntity, ItemStack>) field(ChainEvents.class, "DEBUG_ITEM_SPAWNS").get(null);
        TestLevel level = level();
        player.testLevel = level;
        boolean debugLogging = Config.DEBUG_LOGGING.get();
        pending.put(player.getUUID(), drops);
        origins.put(player.getUUID(), ORIGIN);
        Map<UUID, Object> pendingBefore = Map.copyOf(pending);
        Map<UUID, BlockPos> originsBefore = Map.copyOf(origins);
        try {
            for (boolean debug : new boolean[] {false, true}) {
                Config.DEBUG_LOGGING.set(debug);
                for (boolean canceled : new boolean[] {false, true}) {
                    for (boolean captureActive : new boolean[] {false, true}) {
                        if (captureActive) capturing.set(drops); else capturing.remove();
                        releasing.set(captureActive);
                        ItemStack stack = new ItemStack(Items.DIAMOND, 7);
                        stack.getOrCreateTag().putString("observerFixture", "unchanged");
                        ItemStack before = stack.copy();
                        ItemEntity item = new ItemEntity(level, 0, 0, 0, stack);
                        var join = new EntityJoinLevelEvent(item, level);
                        join.setCanceled(canceled);
                        events.onItemJoinTrace(join);
                        require(join.isCanceled() == canceled, "Join observer changed cancellation");
                        require(snapshots.containsKey(item) == (debug && !canceled),
                                "Join observer cached a disabled or canceled spawn, or missed a normal spawn");
                        if (snapshots.containsKey(item)) {
                            require(snapshots.get(item) != stack && snapshots.get(item).getCount() == 7
                                            && ItemStack.isSameItemSameTags(snapshots.get(item), before),
                                    "Join observer did not retain an independent stack snapshot");
                        }
                        var pickup = new EntityItemPickupEvent(player, item);
                        pickup.setCanceled(canceled);
                        pickup.setResult(Event.Result.DENY);
                        events.onItemPickupTrace(pickup);
                        int age = item.getAge();
                        int lifespan = item.lifespan;
                        int ticks = item.tickCount;
                        Entity.RemovalReason reason = item.getRemovalReason();
                        events.onItemLeaveTrace(new EntityLeaveLevelEvent(item, level));
                        require(pickup.isCanceled() == canceled && pickup.getResult() == Event.Result.DENY
                                        && item.getItem() == stack && stack.getCount() == before.getCount()
                                        && ItemStack.isSameItemSameTags(stack, before) && !item.isRemoved()
                                        && itemCount.getLong(drops) == 5 && pending.equals(pendingBefore)
                                        && origins.equals(originsBefore) && capturing.get() == (captureActive ? drops : null)
                                        && Boolean.valueOf(captureActive).equals(releasing.get())
                                        && !snapshots.containsKey(item) && item.getAge() == age
                                        && item.lifespan == lifespan && item.tickCount == ticks
                                        && item.getRemovalReason() == reason,
                                "Read-only observers changed stack, counters, capture state or pickup event state");
                    }
                }
            }
            Config.DEBUG_LOGGING.set(true);
            ItemEntity loaded = new ItemEntity(level, 0, 0, 0, new ItemStack(Items.DIAMOND, 7));
            events.onItemJoinTrace(new EntityJoinLevelEvent(loaded, level, true));
            require(!snapshots.containsKey(loaded), "Join observer cached an entity loaded from disk");
            ItemEntity removed = new ItemEntity(level, 0, 0, 0, new ItemStack(Items.DIAMOND, 7));
            setBase(removed, Entity.class, "removalReason", Entity.RemovalReason.DISCARDED);
            events.onItemJoinTrace(new EntityJoinLevelEvent(removed, level));
            require(!snapshots.containsKey(removed), "Join observer cached an already removed entity");
            ItemStack original = new ItemStack(Items.DIAMOND, 7);
            original.getOrCreateTag().putString("observerFixture", "magnet");
            ItemEntity magnet = new ItemEntity(level, 0, 0, 0, original);
            events.onItemJoinTrace(new EntityJoinLevelEvent(magnet, level));
            ItemStack snapshot = snapshots.get(magnet);
            require(snapshot != null && snapshot != original, "Magnet fixture did not retain a stack copy");
            ItemStack replacement = original.copyWithCount(4);
            Map<ItemEntity, ItemStack> snapshotsBefore = Map.copyOf(snapshots);
            int magnetAge = magnet.getAge();
            int magnetLifespan = magnet.lifespan;
            for (boolean added : new boolean[] {false, true}) {
                if (added) magnet.onAddedToWorld();
                try {
                    for (boolean debug : new boolean[] {false, true}) {
                        Config.DEBUG_LOGGING.set(debug);
                        ChainEvents.traceItemStackChange(magnet, replacement);
                        require(magnet.getItem() == original && original.getCount() == 7
                                        && replacement.getCount() == 4 && replacement != original
                                        && ItemStack.isSameItemSameTags(original, replacement)
                                        && snapshots.equals(snapshotsBefore) && snapshots.get(magnet) == snapshot
                                        && snapshot.getCount() == 7 && ItemStack.isSameItemSameTags(snapshot, original)
                                        && magnet.isAddedToWorld() == added && !magnet.isRemoved()
                                        && magnet.getAge() == magnetAge && magnet.lifespan == magnetLifespan
                                        && itemCount.getLong(drops) == 5 && pending.equals(pendingBefore)
                                        && origins.equals(originsBefore) && capturing.get() == drops
                                        && Boolean.TRUE.equals(releasing.get()),
                                "Stack-change hook mutated the entity, replacement, snapshot or drop ownership");
                    }
                } finally {
                    if (added) magnet.onRemovedFromWorld();
                }
            }
            original.shrink(3);
            magnet.setItem(ItemStack.EMPTY);
            require(snapshot.is(Items.DIAMOND) && snapshot.getCount() == 7
                            && "magnet".equals(snapshot.getTag().getString("observerFixture")),
                    "Magnet consumption changed the original item/count snapshot");
            setBase(magnet, ItemEntity.class, "age", 12);
            magnet.tickCount = 12;
            magnet.lifespan = 1234;
            setBase(magnet, Entity.class, "removalReason", Entity.RemovalReason.DISCARDED);
            events.onItemLeaveTrace(new EntityLeaveLevelEvent(magnet, level));
            require(!snapshots.containsKey(magnet) && magnet.getItem() == ItemStack.EMPTY
                            && magnet.getAge() == 12 && magnet.tickCount == 12 && magnet.lifespan == 1234
                            && magnet.getRemovalReason() == Entity.RemovalReason.DISCARDED
                            && itemCount.getLong(drops) == 5 && pending.equals(pendingBefore)
                            && origins.equals(originsBefore) && capturing.get() == drops
                            && Boolean.TRUE.equals(releasing.get()),
                    "Leave observer changed a consumed entity or drop ownership state");
            ItemEntity disabled = new ItemEntity(level, 0, 0, 0, new ItemStack(Items.IRON_INGOT, 3));
            events.onItemJoinTrace(new EntityJoinLevelEvent(disabled, level));
            require(snapshots.containsKey(disabled), "Debug-toggle fixture did not retain a spawn");
            Config.DEBUG_LOGGING.set(false);
            events.onItemLeaveTrace(new EntityLeaveLevelEvent(disabled, level));
            require(!snapshots.containsKey(disabled) && disabled.getItem().is(Items.IRON_INGOT)
                            && disabled.getItem().getCount() == 3 && !disabled.isRemoved(),
                    "Disabling debug prevented snapshot cleanup or changed the entity");
        } finally {
            Config.DEBUG_LOGGING.set(debugLogging);
            pending.remove(player.getUUID(), drops);
            origins.remove(player.getUUID(), ORIGIN);
            capturing.remove();
            releasing.remove();
        }
    }

    @SuppressWarnings("unchecked")
    private static void diagnoseRejectedEntityDelivery(Class<?> dropType, TestPlayer player) throws Exception {
        var constructor = dropType.getDeclaredConstructor(boolean.class);
        constructor.setAccessible(true);
        Method add = method(dropType, "add", ItemStack.class);
        Method flush = method(dropType, "flush", ServerLevel.class, ServerPlayer.class);
        Field bufferedItems = field(dropType, "items");
        SpawnRejection unhandled = null;
        boolean insertIntoAe = Config.AE_TERMINAL_INSERT.get();
        Config.AE_TERMINAL_INSERT.set(false);
        try {
            String[] cases = {"A unchanged rejection", "B partial consumption", "C complete consumption", "D copied unchanged"};
            for (int index = 0; index < cases.length; index++) {
                TestLevel level = level();
                player.testLevel = level;
                level.rejectItems = true;
                level.consumeOnReject = index == 1 ? 3 : index == 2 ? 10 : 0;
                level.copyOnReject = index == 3;
                Object drops = constructor.newInstance(false);
                add.invoke(drops, new ItemStack(Items.DIAMOND, 10));
                flush.invoke(drops, level, player);
                int buffered = ((List<ItemStack>) bufferedItems.get(drops)).stream().mapToInt(ItemStack::getCount).sum();
                int accounted = level.items + level.interceptedItems + buffered;
                int naiveRetryTotal = level.interceptedItems + level.lastRejection.remaining();
                System.out.println("Rejected spawn diagnostic " + cases[index] + ": observed=" + level.lastRejection
                        + ", transferred=" + level.interceptedItems + ", world=" + level.items + ", buffered=" + buffered
                        + ", accounted=" + accounted + "/10, blind remaining-stack retry would total=" + naiveRetryTotal);
                if (index == 0) unhandled = level.lastRejection;
                if (index == 2) require(level.rejectedSpawns == 1, "A fully consumed drop was retried");
                if (index == 3) {
                    require(level.lastRejection.equals(unhandled), "A and D did not expose identical sender observations");
                    require(level.interceptedItems == 10 && naiveRetryTotal == 20,
                            "Copy-without-shrinking did not demonstrate the duplication risk of blind retries");
                }
            }
        } finally {
            Config.AE_TERMINAL_INSERT.set(insertIntoAe);
        }
    }

    private record SpawnRejection(boolean returned, int remaining, boolean removed) {}

    @SuppressWarnings("unchecked")
    private static void checkCompetingCollectors(Class<?> dropType, Class<?> jobType, TestPlayer player)
            throws Exception {
        var constructor = dropType.getDeclaredConstructor(boolean.class);
        constructor.setAccessible(true);
        Method flush = method(dropType, "flush", ServerLevel.class, ServerPlayer.class);
        Method empty = method(dropType, "isEmpty");
        Map<UUID, Object> pending = (Map<UUID, Object>) field(ChainEvents.class, "PENDING_DROPS").get(null);
        Map<UUID, BlockPos> origins = (Map<UUID, BlockPos>) field(ChainEvents.class, "PENDING_DROP_ORIGINS").get(null);
        Map<UUID, Object> jobs = (Map<UUID, Object>) field(ChainEvents.class, "ACTIVE_JOBS").get(null);
        ThreadLocal<Object> capturing = (ThreadLocal<Object>) field(ChainEvents.class, "CAPTURING_DROPS").get(null);
        ThreadLocal<Boolean> releasing = (ThreadLocal<Boolean>) field(ChainEvents.class, "RELEASING_DROPS").get(null);
        UUID first = new UUID(0, 1), second = new UUID(0, 2);
        TestLevel level = level();
        player.testLevel = level;
        pending.put(first, constructor.newInstance(false));
        pending.put(second, constructor.newInstance(false));
        UUID far = pending.keySet().iterator().next();
        UUID near = far.equals(first) ? second : first;
        Object farDrops = pending.get(far), nearDrops = pending.get(near);
        Object farJob = allocate(jobType), nearJob = allocate(jobType);
        set(farJob, "level", level);
        set(nearJob, "level", level);
        jobs.put(far, farJob);
        jobs.put(near, nearJob);
        origins.put(far, new BlockPos(2, 0, 0));
        origins.put(near, ORIGIN);
        try {
            var item = new EntityJoinLevelEvent(new ItemEntity(level, 0, 0, 0, new ItemStack(Items.DIAMOND, 4)), level);
            events.onEntityJoinLevel(item);
            var xp = new EntityJoinLevelEvent(new ExperienceOrb(level, 0, 0, 0, 7), level);
            events.onEntityJoinLevel(xp);
            require(item.isCanceled() && xp.isCanceled() && field(dropType, "itemCount").getLong(nearDrops) == 4
                            && field(dropType, "experience").getInt(nearDrops) == 7 && (boolean) empty.invoke(farDrops),
                    "Root item/XP ownership followed HashMap order instead of the nearest origin");
            set(nearJob, "level", level());
            var crossWorld = new EntityJoinLevelEvent(new ItemEntity(level, 0, 0, 0, new ItemStack(Items.IRON_INGOT, 2)), level);
            events.onEntityJoinLevel(crossWorld);
            require(crossWorld.isCanceled() && field(dropType, "itemCount").getLong(farDrops) == 2
                            && field(dropType, "itemCount").getLong(nearDrops) == 4,
                    "A closer collector in another world took the root drop");
            set(nearJob, "level", level);
            flush.invoke(nearDrops, level, player);
            require(level.items == 4 && level.experience == 7 && (boolean) empty.invoke(nearDrops)
                            && field(dropType, "itemCount").getLong(farDrops) == 2 && pending.size() == 2
                            && releasing.get() == null,
                    "Released item/XP was recaptured by a pending or direct collector, or the release guard leaked");
            releasing.set(false);
            capturing.set(farDrops);
            try { flush.invoke(farDrops, level, player); } finally { capturing.remove(); }
            require(level.items == 6 && level.experience == 7 && (boolean) empty.invoke(farDrops)
                            && Boolean.FALSE.equals(releasing.get()), "Release did not restore the previous guard state");
            int emitted = level.entities;
            flush.invoke(nearDrops, level, player);
            require(level.entities == emitted, "A repeated direct flush duplicated items");
        } finally {
            jobs.remove(first);
            jobs.remove(second);
            pending.remove(first);
            pending.remove(second);
            origins.remove(first);
            origins.remove(second);
            capturing.remove();
            releasing.remove();
        }
    }

    private static void checkQuartzAfterDebris(Class<?> jobType, TestPlayer player, Object drops) throws Exception {
        TestLevel level = level();
        player.testLevel = level;
        level.chunk = allocate(TestChunk.class);
        level.chunk.state = Blocks.NETHER_QUARTZ_ORE.defaultBlockState();
        BlockPos center = new BlockPos(-16, 0, 0);
        var constructor = jobType.getDeclaredConstructor(ServerLevel.class, ServerPlayer.class, BlockPos.class,
                Block.class, Direction.class, ChainMode.class, drops.getClass(), int.class);
        constructor.setAccessible(true);
        Method scan = method(jobType, "scanSparseChunk", BlockPos.class, int.class, int.class);
        Field targets = field(jobType, "sparseTargets");
        Object debris = constructor.newInstance(level, player, center, Blocks.ANCIENT_DEBRIS, Direction.UP,
                ChainMode.BLAST_SAME, drops, 0);
        scan.invoke(debris, center, 0, 0);
        require(((Queue<?>) targets.get(debris)).isEmpty(), "Debris blast matched quartz");

        Object quartz = constructor.newInstance(level, player, center, Blocks.NETHER_QUARTZ_ORE, Direction.UP,
                ChainMode.BLAST_SAME, drops, 0);
        scan.invoke(quartz, center, 0, 0);
        Queue<?> found = (Queue<?>) targets.get(quartz);
        require(ORIGIN.equals(found.poll()), "Quartz blast missed a nearby chunk previously scanned for debris");
        require(!(boolean) scan.invoke(quartz, center, 0, 0) && found.isEmpty(),
                "Revisiting a chunk in one blast rescanned it or queued the same quartz twice");
    }

    private static void checkHarvestPermission(TestPlayer player, Map<UUID, Object> jobs) throws Exception {
        TestLevel level = level();
        player.testLevel = level;
        setBase(player, Player.class, "inventory", new Inventory(player));
        setBase(player, Player.class, "foodData", new FoodData());
        setBase(player, ServerPlayer.class, "gameMode", allocate(TestGameMode.class));
        player.getInventory().setItem(0, new ItemStack(Items.IRON_AXE));
        player.getInventory().setItem(1, new ItemStack(Items.IRON_PICKAXE));
        Block guarded;
        Field frozen = field(Class.forName("net.minecraftforge.registries.NamespacedWrapper"), "frozen");
        boolean wasFrozen = frozen.getBoolean(BuiltInRegistries.BLOCK);
        frozen.setBoolean(BuiltInRegistries.BLOCK, false);
        try {
            guarded = new Block(BlockBehaviour.Properties.of()) {
                @Override public boolean canHarvestBlock(BlockState state, BlockGetter world, BlockPos pos, Player miner) {
                    return miner.getMainHandItem().is(Items.IRON_PICKAXE);
                }
            };
        } finally {
            frozen.setBoolean(BuiltInRegistries.BLOCK, wasFrozen);
        }
        BlockState state = guarded.defaultBlockState();
        require(ForgeHooks.isCorrectToolForDrops(state, player), "Fixture did not reproduce the old permissive tool check");
        require(!state.canHarvestBlock(level, ORIGIN, player), "Custom harvest override was not exercised");
        Object rejection = method(ChainEvents.class, "eligibilityFailure", ServerLevel.class, ServerPlayer.class,
                BlockPos.class, BlockState.class, Block.class, ChainMode.class, Set.class)
                .invoke(null, level, player, ORIGIN, state, guarded, ChainMode.REGION, Set.of());
        require("harvestCheck=false".equals(rejection), "Mining accepted a block whose own harvest check denied drops");

        level.chunk = allocate(TestChunk.class);
        level.chunk.state = state;
        ChainEvents.setMode(player, ChainMode.REGION.id());
        for (boolean changeTool : List.of(false, true)) {
            level.chunk.reads = 0;
            ChainEvents.selectRegion(player, ORIGIN, ORIGIN);
            ChainEvents.controlRegion(player, RegionAction.START, false, -1);
            Object job = jobs.get(player.getUUID());
            Method tick = method(job.getClass(), "tick");
            Field paused = field(job.getClass(), "paused");
            tick.invoke(job);
            require(!paused.getBoolean(job), "Region paused before the player could switch tools");
            if (changeTool) {
                ChainEvents.stopAutomaticBlast(player);
                player.getInventory().selected = 1;
            }
            for (int i = 0; i < 29; i++) tick.invoke(job);
            require(level.chunk.reads == 1 && !paused.getBoolean(job) && jobs.get(player.getUUID()) == job,
                    "Region paused, finished or retried before tick 30");
            tick.invoke(job);
            require(level.chunk.reads == 2 && paused.getBoolean(job) == !changeTool
                            && ((TestGameMode) player.gameMode).breaks == (changeTool ? 1 : 0),
                    "Tick 30 did not retry the blocked position using the currently selected tool");
            ChainEvents.controlRegion(player, RegionAction.CLEAR, false, -1);
        }
    }

    private static void checkRegionReplacement(TestPlayer player, Map<UUID, Object> jobs) throws Exception {
        Replacement materials = new Replacement();
        var level = (TestLevel) player.testLevel;
        var mode = (TestGameMode) player.gameMode;
        mode.chunk = level.chunk;
        mode.breaks = 0;
        setBase(level, ServerLevel.class, "server", allocate(TestServer.class));
        setBase(level, Level.class, "capturedBlockSnapshots", new java.util.ArrayList<>());
        setBase(player, Player.class, "abilities", new Abilities());
        ChainEvents.setMode(player, ChainMode.REPLACE.id());
        ChainEvents.selectRegion(player, ORIGIN, ORIGIN);
        ChainEvents.controlRegion(player, RegionAction.START, false, 1);
        require(!jobs.containsKey(player.getUUID()), "A pickaxe was accepted as a replacement block");
        player.getInventory().setItem(9, new ItemStack(Blocks.DIRT));
        ChainEvents.controlRegion(player, RegionAction.START, true, 9);
        Object job = jobs.get(player.getUUID());
        Method tick = method(job.getClass(), "tick");
        Field paused = field(job.getClass(), "paused");
        player.getInventory().setItem(9, new ItemStack(Blocks.GLASS));
        tick.invoke(job);
        require(paused.getBoolean(job) && mode.breaks == 0, "Missing material destroyed or skipped the source");
        var dirt = new ItemStack(Blocks.DIRT, 3);
        player.getInventory().setItem(25, dirt);
        level.rejectPlacement = true;
        ChainEvents.controlRegion(player, RegionAction.START, false, -1);
        tick.invoke(job);
        require(paused.getBoolean(job) && mode.breaks == 1 && dirt.getCount() == 3,
                "Rejected placement: paused=" + paused.getBoolean(job) + ", breaks=" + mode.breaks
                        + ", material=" + dirt.getCount());
        level.rejectPlacement = false;
        ChainEvents.controlRegion(player, RegionAction.START, false, -1);
        tick.invoke(job);
        require(!paused.getBoolean(job) && mode.breaks == 1 && level.chunk.state.is(Blocks.DIRT)
                        && dirt.getCount() == 2 && player.getInventory().getItem(9).is(Blocks.GLASS.asItem()),
                "Replacement did not place exactly one matching item at the original position");
        tick.invoke(job);
        require(!jobs.containsKey(player.getUUID()), "Finished replacement remained active");

        int selected = player.getInventory().selected;
        ItemStack tool = new ItemStack(Items.DIAMOND_PICKAXE);
        player.getInventory().setItem(selected, tool);
        level.expectedTool = tool;
        ItemStack target = Replacement.target(player, 25);
        dirt.setCount(1);
        ItemStack reserve = target.copyWithCount(3);
        player.getInventory().setItem(26, reserve);
        var destroyed = new java.util.ArrayList<PlayerDestroyItemEvent>();
        Consumer<PlayerDestroyItemEvent> onDestroy = destroyed::add;
        MinecraftForge.EVENT_BUS.addListener(EventPriority.NORMAL, false, PlayerDestroyItemEvent.class, onDestroy);
        MinecraftForge.EVENT_BUS.start();
        try {
            level.chunk.state = Blocks.AIR.defaultBlockState();
            player.getInventory().offhand.set(0, target.copy());
            var hit = new BlockHitResult(Vec3.atCenterOf(ORIGIN), net.minecraft.core.Direction.UP, ORIGIN, false);
            player.getOffhandItem().useOn(new UseOnContext(level, player, InteractionHand.OFF_HAND,
                    player.getOffhandItem(), hit));
            require(destroyed.size() == 1 && destroyed.get(0).getHand() == InteractionHand.OFF_HAND,
                    "Normal placement did not notify the restock listener");
            destroyed.clear();
            level.chunk.state = Blocks.AIR.defaultBlockState();
            require(materials.place(level, player, ORIGIN, target) && dirt.isEmpty() && reserve.getCount() == 3,
                    "Did not consume the last block from the first stack");
            require(destroyed.isEmpty(), "Backpack material triggered a hand restock event");
            level.chunk.state = Blocks.AIR.defaultBlockState();
            require(materials.place(level, player, ORIGIN, target) && reserve.getCount() == 2
                            && player.getInventory().selected == selected && player.getMainHandItem() == tool,
                    "Restocking from a second stack changed the held tool");
            player.getInventory().setItem(selected, target.copy());
            require(materials.find(player, target) == reserve, "Selected hotbar slot used as backpack material");
            player.getInventory().setItem(selected, tool);

            level.chunk.state = Blocks.CAVE_AIR.defaultBlockState();
            ChainEvents.selectRegion(player, ORIGIN, ORIGIN);
            ChainEvents.controlRegion(player, RegionAction.START, false, 26);
            job = jobs.get(player.getUUID());
            player.getInventory().setItem(26, ItemStack.EMPTY);
            tick.invoke(job);
            require(paused.getBoolean(job) && level.chunk.state.isAir() && mode.breaks == 1,
                    "An air-only region did not pause for missing material");
            player.getInventory().setItem(27, reserve);
            ChainEvents.controlRegion(player, RegionAction.START, false, -1);
            tick.invoke(job);
            require(level.chunk.state.is(Blocks.DIRT) && reserve.getCount() == 1 && mode.breaks == 1
                            && player.getMainHandItem() == tool && !paused.getBoolean(job),
                    "Resuming an air fill mined the empty cell, changed tools or consumed the wrong amount");
            tick.invoke(job);
            require(!jobs.containsKey(player.getUUID()), "Air fill did not finish after resuming");

            level.chunk.state = Blocks.AIR.defaultBlockState();
            level.rejectPlacement = true;
            ChainEvents.selectRegion(player, ORIGIN, ORIGIN);
            ChainEvents.controlRegion(player, RegionAction.START, false, 27);
            job = jobs.get(player.getUUID());
            tick.invoke(job);
            require(paused.getBoolean(job) && reserve.getCount() == 1 && mode.breaks == 1,
                    "Blocked air fill did not pause without consuming material");
            ChainEvents.controlRegion(player, RegionAction.START, true, -1);
            tick.invoke(job);
            tick.invoke(job);
            require(!jobs.containsKey(player.getUUID()) && level.chunk.state.isAir() && reserve.getCount() == 1,
                    "Skip mode got stuck at a blocked air cell");
            level.rejectPlacement = false;
            ChainEvents.selectRegion(player, ORIGIN, ORIGIN);
            ChainEvents.controlRegion(player, RegionAction.START, false, 27);
            tick.invoke(jobs.get(player.getUUID()));
            require(level.chunk.state.is(Blocks.DIRT) && reserve.isEmpty() && mode.breaks == 1
                            && destroyed.isEmpty() && player.getMainHandItem() == tool,
                    "Filling ordinary air must use exactly one block without mining or triggering restock");
            checkBackpack(player, level, jobs, target);
            require(destroyed.isEmpty() && player.getMainHandItem() == tool && player.getInventory().selected == selected,
                    "Backpack extraction changed the pickaxe or triggered hand restock");
        } finally {
            level.expectedTool = null;
            MinecraftForge.EVENT_BUS.unregister(onDestroy);
        }
    }

    private static void checkBackpack(TestPlayer player, TestLevel level, Map<UUID, Object> jobs, ItemStack target)
            throws Exception {
        Replacement materials = new Replacement();
        var bag = new ItemStackHandler(3) {
            boolean locked;
            int inspected;
            @Override public ItemStack getStackInSlot(int slot) {
                inspected++;
                return super.getStackInSlot(slot);
            }
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                return slot == 1 || locked ? ItemStack.EMPTY : super.extractItem(slot, amount, simulate);
            }
        };
        bag.setStackInSlot(0, target.copy().setHoverName(Component.literal("Reserved")));
        bag.setStackInSlot(1, target.copy());
        bag.setStackInSlot(2, target.copyWithCount(2));
        Field frozen = field(Class.forName("net.minecraftforge.registries.NamespacedWrapper"), "frozen");
        boolean wasFrozen = frozen.getBoolean(BuiltInRegistries.ITEM);
        var registry = (ForgeRegistry<Item>) ForgeRegistries.ITEMS;
        boolean locked = registry.isLocked();
        registry.unfreeze();
        frozen.setBoolean(BuiltInRegistries.ITEM, false);
        try {
            var backpack = Registry.register(BuiltInRegistries.ITEM, "sophisticatedbackpacks:iron_backpack",
                    new Item(new Item.Properties()) {
                        @Override public ICapabilityProvider initCapabilities(ItemStack stack, net.minecraft.nbt.CompoundTag tag) {
                            return new ICapabilityProvider() {
                                @Override public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
                                    return cap == ForgeCapabilities.ITEM_HANDLER ? LazyOptional.of(() -> bag).cast()
                                            : LazyOptional.empty();
                                }
                            };
                        }
                    });
            player.getInventory().setItem(10, new ItemStack(backpack));
        } finally {
            frozen.setBoolean(BuiltInRegistries.ITEM, wasFrozen);
            if (locked) registry.freeze();
        }
        require(BackpackMaterial.hasBackpack(player), "Carried backpack not detected");
        player.getInventory().setItem(9, target.copy());
        level.chunk.state = Blocks.AIR.defaultBlockState();
        require(materials.place(level, player, ORIGIN, target) && player.getInventory().getItem(9).isEmpty()
                        && bag.getStackInSlot(2).getCount() == 2, "Backpack took priority over ordinary inventory");
        level.chunk.state = Blocks.AIR.defaultBlockState();
        level.rejectPlacement = true;
        require(!materials.place(level, player, ORIGIN, target) && bag.getStackInSlot(2).getCount() == 2,
                "Rejected placement lost backpack material");
        level.rejectPlacement = false;
        require(materials.place(level, player, ORIGIN, target) && bag.getStackInSlot(2).getCount() == 1,
                "Did not switch to the backpack when normal inventory ran out");
        bag.inspected = 0;
        require(!materials.find(player, target).isEmpty() && bag.inspected < 3, "Rescanned the entire backpack");
        bag.locked = true;
        require(materials.find(player, target).isEmpty(), "Cached material bypassed an extraction lock");
        bag.locked = false;
        require(!materials.find(player, target).isEmpty(), "Could not reselect an unlocked material");
        ItemStack equipped = player.getInventory().removeItemNoUpdate(10);
        require(materials.find(player, target).isEmpty(), "Cached material accessed a removed backpack");
        player.getInventory().setItem(10, equipped);
        level.chunk.state = Blocks.CAVE_AIR.defaultBlockState();
        ChainEvents.selectRegion(player, ORIGIN, ORIGIN);
        ChainEvents.controlRegion(player, RegionAction.START, false, Replacement.BACKPACK,
                target.copy().setHoverName(Component.literal("Missing")));
        require(!jobs.containsKey(player.getUUID()), "Server accepted a missing backpack target");
        ChainEvents.controlRegion(player, RegionAction.START, true, Replacement.BACKPACK, target);
        Object job = jobs.get(player.getUUID());
        require(job != null, "Could not start with only the saved target in the backpack");
        Method tick = method(job.getClass(), "tick");
        var last = bag.extractItem(2, 1, false);
        tick.invoke(job);
        require(field(job.getClass(), "paused").getBoolean(job) && level.chunk.state.isAir(),
                "Exhausted backpack did not pause or consumed a locked or renamed item");
        bag.setStackInSlot(2, last);
        ChainEvents.controlRegion(player, RegionAction.START, true, -1);
        tick.invoke(job);
        tick.invoke(job);
        require(!jobs.containsKey(player.getUUID()) && level.chunk.state.is(Blocks.DIRT)
                        && bag.getStackInSlot(2).isEmpty() && bag.getStackInSlot(0).getCount() == 1
                        && bag.getStackInSlot(1).getCount() == 1, "Restocked backpack did not resume correctly");
        player.getInventory().setItem(10, ItemStack.EMPTY);
    }

    private static void checkRegionSpeed(TestPlayer player, Map<UUID, Object> jobs) throws Exception {
        require(ChainEvents.regionBudgetNanos(20_000_000L, 2) * 2 == ChainEvents.regionBudgetNanos(20_000_000L, 1)
                        && ChainEvents.regionBudgetNanos(49_000_000L, 1) < ChainEvents.regionBudgetNanos(20_000_000L, 1)
                        && ChainEvents.regionBudgetNanos(70_000_000L, 1) > 0,
                "Region time did not shrink under load or split between active jobs");
        var level = (TestLevel) player.testLevel;
        var mode = (TestGameMode) player.gameMode;
        TestChunk chunk = level.chunk;
        chunk.emptySection = allocate(LevelChunkSection.class);
        ChainEvents.setMode(player, ChainMode.REGION.id());
        for (BlockPos min : List.of(new BlockPos(-16, 0, 0), new BlockPos(0, 0, -16), new BlockPos(0, -16, 0),
                new BlockPos(-16, -16, -16))) {
            boolean fullSection = min.getX() < 0 && min.getZ() < 0;
            BlockPos max = fullSection ? new BlockPos(-1, -1, -1) : ORIGIN;
            chunk.expectedReads = new ArrayDeque<>(fullSection ? List.of(new BlockPos(-16, -1, -16))
                    : min.getY() < 0 ? List.of(ORIGIN, ORIGIN.below()) : List.of(min, ORIGIN));
            int before = mode.breaks;
            ChainEvents.selectRegion(player, min, max);
            ChainEvents.controlRegion(player, RegionAction.START, false, -1);
            Object job = jobs.get(player.getUUID());
            set(job, "regionBudgetNanos", Long.MAX_VALUE);
            method(job.getClass(), "tick").invoke(job);
            require(chunk.expectedReads.isEmpty(), "Section skip missed positions: " + chunk.expectedReads);
            require(mode.breaks - before == (fullSection ? 0 : 1), "Wrong break count at " + min);
            require(!jobs.containsKey(player.getUUID()), "Finished region still active: " + min);
        }
        chunk.expectedReads = null;
        Config.MAX_BLAST_BLOCKS_PER_TICK.set(1);
        Config.MAX_REGION_BLOCKS_PER_TICK.set(3);
        Config.MAX_REPLACE_BLOCKS_PER_TICK.set(2);
        try {
            for (ChainMode type : List.of(ChainMode.REGION, ChainMode.REPLACE)) {
                boolean replace = type == ChainMode.REPLACE;
                chunk.batch = (replace ? Blocks.AIR : Blocks.DIRT).defaultBlockState();
                var supply = new ItemStack(Blocks.DIRT, 6);
                player.getInventory().setItem(9, supply);
                int before = mode.breaks;
                ChainEvents.setMode(player, type.id());
                ChainEvents.selectRegion(player, ORIGIN, ORIGIN.east(5));
                ChainEvents.controlRegion(player, RegionAction.START, false, replace ? 9 : -1);
                Object job = jobs.get(player.getUUID());
                Method tick = method(job.getClass(), "tick");
                set(job, "regionBudgetNanos", Long.MAX_VALUE);
                tick.invoke(job);
                require(field(job.getClass(), "regionIndex").getInt(job) == (replace ? 2 : 3),
                        "Wrong per-tick limit for " + type);
                set(job, "regionBudgetNanos", 0L);
                tick.invoke(job);
                require(field(job.getClass(), "regionIndex").getInt(job) == (replace ? 3 : 4),
                        "An exhausted time budget stalled or ran past one cell");
                set(job, "regionBudgetNanos", Long.MAX_VALUE);
                tick.invoke(job);
                if (replace) tick.invoke(job);
                require(!jobs.containsKey(player.getUUID()) && mode.breaks - before == (replace ? 0 : 6)
                                && supply.getCount() == (replace ? 0 : 6), "Skipped or duplicated work for " + type);
            }
        } finally {
            chunk.batch = null;
            Config.MAX_BLAST_BLOCKS_PER_TICK.set(Config.DEFAULT_MAX_BLAST_BLOCKS_PER_TICK);
            Config.MAX_REGION_BLOCKS_PER_TICK.set(Config.DEFAULT_MAX_REGION_BLOCKS_PER_TICK);
            Config.MAX_REPLACE_BLOCKS_PER_TICK.set(Config.DEFAULT_MAX_REPLACE_BLOCKS_PER_TICK);
        }
    }

    private static TestLevel level() throws Exception {
        TestLevel level = allocate(TestLevel.class);
        level.rules = new GameRules();
        setBase(level, Level.class, "random", RandomSource.create());
        return level;
    }

    private static Method method(Class<?> type, String name, Class<?>... parameters) throws Exception {
        Method method = type.getDeclaredMethod(name, parameters);
        method.setAccessible(true);
        return method;
    }

    private static void primeEventType(Class<?> type) throws Exception {
        if (type == Event.class) return;
        primeEventType(type.getSuperclass());
        method(EventListenerHelper.class, "getListenerListInternal", Class.class, boolean.class)
                .invoke(null, type, true);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void set(Object target, String name, Object value) throws Exception {
        setBase(target, target.getClass(), name, value);
    }

    private static void setBase(Object target, Class<?> type, String name, Object value) throws Exception {
        field(type, name).set(target, value);
    }

    private static <T> T allocate(Class<T> type) throws Exception {
        Class<?> unsafe = Class.forName("sun.misc.Unsafe");
        return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(field(unsafe, "theUnsafe").get(null), type));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class TestServer extends DedicatedServer {
        private TestServer() { super(null, null, null, null, null, null, null, null); }
        @Override public LootDataManager getLootData() { return new LootDataManager(); }
    }

    private static final class TestGameMode extends ServerPlayerGameMode {
        private int breaks;
        private TestChunk chunk;
        private TestGameMode() { super(null); }
        @Override public boolean destroyBlock(BlockPos pos) {
            require(ORIGIN.equals(pos) || chunk != null && chunk.batch != null, "Retried the wrong block");
            breaks++;
            if (chunk != null) chunk.state = Blocks.AIR.defaultBlockState();
            return true;
        }
    }

    private static final class TestChunk extends LevelChunk {
        private BlockState state;
        private int reads;
        private LevelChunkSection emptySection;
        private Queue<BlockPos> expectedReads;
        private BlockState batch;
        private TestChunk() { super(null, null); }
        @Override public int getMinBuildHeight() { return -64; }
        @Override public LevelChunkSection getSection(int index) { return emptySection; }
        @Override public void findBlocks(Predicate<BlockState> filter, BiConsumer<BlockPos, BlockState> output) {
            if (filter.test(state)) output.accept(ORIGIN, state);
        }
        @Override public BlockState getBlockState(BlockPos pos) {
            if (batch != null) {
                state = batch;
                return state;
            }
            if (expectedReads != null) {
                require(pos.equals(expectedReads.poll()), "Unexpected region read: " + pos);
                return pos.equals(ORIGIN) ? Blocks.DIRT.defaultBlockState() : Blocks.AIR.defaultBlockState();
            }
            require(ORIGIN.equals(pos), "Read past the blocked position");
            reads++;
            return state;
        }
    }

    private static final class TestLevel extends ServerLevel {
        private TestChunk chunk;
        private ItemStack expectedTool;
        private boolean rejectPlacement;
        private GameRules rules;
        private UUID owner;
        private boolean forbidBlockReads;
        private int entities, items, experience;
        private boolean rejectItems;
        private boolean copyOnReject;
        private int consumeOnReject, interceptedItems, rejectedSpawns;
        private SpawnRejection lastRejection;
        private TestLevel() { super(null, null, null, null, null, null, null, false, 0, List.of(), false, null); }
        @Override public GameRules getGameRules() { return rules; }
        @Override public boolean isInWorldBounds(BlockPos pos) { return true; }
        @Override public LevelChunk getChunk(int x, int z) { return chunk; }
        @Override public FeatureFlagSet enabledFeatures() { return FeatureFlags.VANILLA_SET; }
        @Override public boolean isUnobstructed(BlockState state, BlockPos pos, CollisionContext context) { return true; }
        @Override public boolean setBlock(BlockPos pos, BlockState state, int flags) {
            require(ORIGIN.equals(pos) || chunk.batch != null, "Placed outside the selection");
            if (rejectPlacement) return false;
            chunk.state = state;
            return true;
        }
        @Override public void gameEvent(GameEvent event, Vec3 pos, GameEvent.Context context) {}
        @Override public void playSound(Player player, BlockPos pos, net.minecraft.sounds.SoundEvent sound,
                net.minecraft.sounds.SoundSource source, float volume, float pitch) {
            if (expectedTool != null) require(player.getMainHandItem() == expectedTool, "Tool swapped during placement");
        }
        @Override public boolean mayInteract(Player player, BlockPos pos) { return true; }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockState getBlockState(BlockPos pos) {
            require(!forbidBlockReads, "Read the old world before checking the player's dimension");
            return chunk == null ? Blocks.AIR.defaultBlockState() : chunk.state;
        }
        @Override public boolean addFreshEntity(Entity entity) {
            try {
                require(!((Map<?, ?>) field(ChainEvents.class, "PENDING_DROPS").get(null)).containsKey(owner)
                                && !((Map<?, ?>) field(ChainEvents.class, "PENDING_DROP_ORIGINS").get(null)).containsKey(owner),
                        "Drops emitted before capture ownership was removed");
            } catch (Exception exception) { throw new AssertionError(exception); }
            var event = new EntityJoinLevelEvent(entity, this);
            events.onEntityJoinLevel(event);
            require(!event.isCanceled(), "Emitted drops were captured again");
            if (entity instanceof ItemEntity item && rejectItems) {
                if (copyOnReject) {
                    interceptedItems += item.getItem().copy().getCount();
                } else {
                    int consumed = Math.min(consumeOnReject, item.getItem().getCount());
                    item.getItem().shrink(consumed);
                    interceptedItems += consumed;
                }
                rejectedSpawns++;
                lastRejection = new SpawnRejection(false, item.getItem().getCount(), item.isRemoved());
                return false;
            }
            entities++;
            if (entity instanceof ItemEntity item) items += item.getItem().getCount();
            if (entity instanceof ExperienceOrb orb) experience += orb.getValue();
            return true;
        }
        @Override public <T extends Entity> List<T> getEntities(EntityTypeTest<Entity, T> type, AABB bounds,
                Predicate<? super T> predicate) { return List.of(); }
    }

    private static final class TestPlayer extends ServerPlayer {
        private ServerLevel testLevel;
        private TestPlayer() { super(null, null, null); }
        @Override public ServerLevel serverLevel() { return testLevel; }
        @Override public boolean isAlive() { return true; }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
        @Override public boolean isDescending() { return false; }
        @Override public void awardStat(Stat<?> stat, int count) {}
        @Override public GameProfile getGameProfile() { return new GameProfile(getUUID(), "DropDeliveryCheck"); }
        @Override public void displayClientMessage(Component message, boolean overlay) {}
    }

    private static final class TestListener extends ServerGamePacketListenerImpl {
        private TestListener() { super(null, null, null); }
        @Override public void send(Packet<?> packet) {}
    }

    private static final class TestConnection extends Connection {
        private TestConnection() { super(null); }
        @Override public void send(Packet<?> packet) {}
        @Override public void send(Packet<?> packet, PacketSendListener listener) {}
    }
}
