package com.extrarawstyle.veinminerplus;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.mojang.authlib.GameProfile;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.eventbus.api.EventListenerHelper;
import net.minecraftforge.fluids.FluidType;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.loading.LoadingModList;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.registries.RegistryObject;

public final class DropDeliveryCheck {
    private static ChainEvents events;
    private static final BlockPos ORIGIN = BlockPos.ZERO;

    @SuppressWarnings("unchecked")
    public static void main(String[] arguments) throws Exception {
        LoadingModList.of(List.of(), List.of(), null);
        // Standalone checks do not run Forge's event-constructor bytecode transformer.
        primeEventType(NetworkEvent.class);
        for (Class<?> type : NetworkEvent.class.getDeclaredClasses()) {
            if (Event.class.isAssignableFrom(type)) primeEventType(type);
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        events = new ChainEvents();
        CommentedConfig config = CommentedConfig.inMemory();
        Config.SPEC.correct(config);
        Config.SPEC.setConfig(config);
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
        checkHarvestPermission(player);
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

    private static void checkHarvestPermission(TestPlayer player) throws Exception {
        TestLevel level = level();
        player.testLevel = level;
        Block guarded;
        Field frozen = field(Class.forName("net.minecraftforge.registries.NamespacedWrapper"), "frozen");
        boolean wasFrozen = frozen.getBoolean(BuiltInRegistries.BLOCK);
        frozen.setBoolean(BuiltInRegistries.BLOCK, false);
        try {
            guarded = new Block(BlockBehaviour.Properties.of()) {
                @Override public boolean canHarvestBlock(BlockState state, BlockGetter world, BlockPos pos, Player miner) {
                    return false;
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

    private static final class TestLevel extends ServerLevel {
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
        @Override public boolean mayInteract(Player player, BlockPos pos) { return true; }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public BlockState getBlockState(BlockPos pos) {
            require(!forbidBlockReads, "Read the old world before checking the player's dimension");
            return Blocks.AIR.defaultBlockState();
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
