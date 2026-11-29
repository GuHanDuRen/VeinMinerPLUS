package com.extrarawstyle.veinminerplus;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.authlib.GameProfile;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.EncoderException;
import net.minecraft.SharedConstants;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.config.IConfigSpec;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.fluids.FluidType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforgespi.language.IModInfo;

public final class CompatibilityCheck {
    public static void main(String[] arguments) throws Exception {
        checkOptionalClasses();
        checkPackets();
        LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        loadConfig();
        checkDebugCommands();
        checkAePickupIsolation();
        checkDropCounts();
        checkDropDelivery();
        checkBlastTargetParsing();
        checkBlastTargets();
        checkBlastJob();
        checkRegionLifecycle();
        checkBlacklist();
        checkBlacklistCache();
        System.out.println("Compatibility checks passed: optional AE class loading, key/config packet round trips,"
                + " packet limits, debug command permissions and persistence, AE pickup isolation,"
                + " chain drop totals and periodic/pause delivery, blast target suffix parsing and persistence,"
                + " autonomous limits and wheel stop packets,"
                + " region packet round trips and pending-selection cleanup,"
                + " all-mode blacklist priority, wildcard rules, live tag updates"
                + " and cache invalidation.");
    }

    private static void checkOptionalClasses() throws Exception {
        ClassLoader loader = CompatibilityCheck.class.getClassLoader();
        require(loader.getResource("appeng/api/stacks/AEItemKey.class") == null, "AE leaked into runtime dependencies");
        require(loader.getResource("de/mari_023/ae2wtlib/AE2wtlibEvents.class") == null,
                "Wireless terminals leaked into runtime dependencies");
        Class<?> adapter = Class.forName("com.extrarawstyle.veinminerplus.Ae2DropStorage", true, loader);
        require(adapter.getDeclaredMethods().length > 0, "Optional adapter failed to load without AE");
        Class.forName("com.extrarawstyle.veinminerplus.mixin.Ae2MagnetPickupMixin", true, loader);
        Class.forName("com.extrarawstyle.veinminerplus.mixin.ItemEntityMergeMixin", true, loader);
    }

    private static void checkPackets() {
        for (boolean held : List.of(false, true)) {
            for (boolean bypass : List.of(false, true)) {
                roundTrip(NetworkHandler.KeyStatePayload.STREAM_CODEC,
                        new NetworkHandler.KeyStatePayload(held, bypass));
            }
        }
        roundTrip(NetworkHandler.ConfigUpdatePayload.STREAM_CODEC, update("minecraft:*_ore", "minecraft:bedrock"));
        roundTrip(NetworkHandler.ConfigSnapshotPayload.STREAM_CODEC, snapshot("", ""));
        String maximumUpdate = "x".repeat(NetworkHandler.MAX_WHITELIST_TEXT_LENGTH);
        roundTrip(NetworkHandler.ConfigUpdatePayload.STREAM_CODEC, update(maximumUpdate, maximumUpdate));
        String maximumSnapshot = "x".repeat(NetworkHandler.MAX_CONFIG_SNAPSHOT_TEXT_LENGTH);
        roundTrip(NetworkHandler.ConfigSnapshotPayload.STREAM_CODEC, snapshot(maximumSnapshot, maximumSnapshot));
        roundTrip(NetworkHandler.BlacklistSyncPayload.STREAM_CODEC,
                new NetworkHandler.BlacklistSyncPayload(maximumSnapshot));
        roundTrip(NetworkHandler.BlastStopPayload.STREAM_CODEC, new NetworkHandler.BlastStopPayload());
        BlockPos first = new BlockPos(-3, 64, 8);
        BlockPos second = new BlockPos(5, 70, 15);
        roundTrip(NetworkHandler.RegionSelectPayload.STREAM_CODEC,
                new NetworkHandler.RegionSelectPayload(first.asLong(), second.asLong()));
        for (int action : List.of(RegionAction.START, RegionAction.PAUSE, RegionAction.CLEAR)) {
            for (boolean autoSkip : List.of(false, true)) {
                roundTrip(NetworkHandler.RegionControlPayload.STREAM_CODEC,
                        new NetworkHandler.RegionControlPayload(action, autoSkip));
            }
        }
        for (RegionPhase phase : RegionPhase.values()) {
            roundTrip(NetworkHandler.RegionStatusPayload.STREAM_CODEC,
                    new NetworkHandler.RegionStatusPayload(phase.id(), first.asLong(), second.asLong(), false, 0L));
        }
        roundTrip(NetworkHandler.RegionStatusPayload.STREAM_CODEC,
                new NetworkHandler.RegionStatusPayload(RegionPhase.PAUSED.id(), first.asLong(), second.asLong(),
                        true, second.asLong()));
        for (int mode : List.of(-1, ChainMode.NORMAL.id(), ChainMode.BLAST_SAME.id(),
                ChainMode.BLAST_ORES.id(), ChainMode.BLAST_ANY.id(), ChainMode.BLAST_LOGS.id(),
                Integer.MAX_VALUE)) {
            roundTrip(NetworkHandler.BlastTargetRequestPayload.STREAM_CODEC,
                    new NetworkHandler.BlastTargetRequestPayload(mode));
            for (long target : List.of(-1L, 0L, 1L, BlastDropSettings.parseTarget("20K"),
                    (long) Integer.MAX_VALUE + 1L, Long.MAX_VALUE)) {
                roundTrip(NetworkHandler.BlastTargetSnapshotPayload.STREAM_CODEC,
                        new NetworkHandler.BlastTargetSnapshotPayload(mode, target));
                roundTrip(NetworkHandler.BlastTargetUpdatePayload.STREAM_CODEC,
                        new NetworkHandler.BlastTargetUpdatePayload(mode, target));
            }
        }
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            try {
                NetworkHandler.ConfigUpdatePayload.STREAM_CODEC.encode(buffer, update("", maximumUpdate + "x"));
                throw new AssertionError("Oversized client blacklist was accepted");
            } catch (EncoderException expected) {
                // Client updates must stay within the serverbound payload budget.
            }
        } finally {
            buffer.release();
        }
    }

    private static NetworkHandler.ConfigUpdatePayload update(String whitelist, String blacklist) {
        return new NetworkHandler.ConfigUpdatePayload(1024, 32, 32767, 64, 48, 8, 15,
                true, true, false, true, ChainMode.BLAST_ORES.id(), whitelist, blacklist);
    }

    private static NetworkHandler.ConfigSnapshotPayload snapshot(String whitelist, String blacklist) {
        return new NetworkHandler.ConfigSnapshotPayload(1024, 32, 32767, 64, 48, 8, 15,
                true, true, false, true, ChainMode.BLAST_ORES.id(), whitelist, blacklist);
    }

    private static <T> void roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T payload) {
        RegistryFriendlyByteBuf buffer = buffer();
        try {
            codec.encode(buffer, payload);
            require(payload.equals(codec.decode(buffer)), "Packet round trip changed " + payload.getClass().getName());
            require(buffer.readableBytes() == 0, "Packet decoder left unread fields");
        } finally {
            buffer.release();
        }
    }

    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    private static void loadConfig() throws ReflectiveOperationException {
        CommentedConfig values = CommentedConfig.inMemory();
        Config.SPEC.correct(values);
        var constructor = Class.forName("net.neoforged.fml.config.LoadedConfig")
                .getDeclaredConstructor(CommentedConfig.class, Path.class, ModConfig.class);
        constructor.setAccessible(true);
        Config.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) constructor.newInstance(values, null, null));
    }

    private static void checkDebugCommands() throws Exception {
        var modInfo = (IModInfo) Proxy.newProxyInstance(CompatibilityCheck.class.getClassLoader(),
                new Class<?>[] { IModInfo.class }, (proxy, method, args) ->
                        "getModId".equals(method.getName()) ? "veinminerplus" : null);
        var container = new ModContainer(modInfo) {
            @Override
            public IEventBus getEventBus() {
                return null;
            }
        };
        var configConstructor = ModConfig.class.getDeclaredConstructor(ModConfig.Type.class, IConfigSpec.class,
                ModContainer.class, String.class, ReentrantLock.class);
        configConstructor.setAccessible(true);
        var modConfig = configConstructor.newInstance(ModConfig.Type.COMMON, Config.SPEC, container,
                "veinminerplus-common.toml", new ReentrantLock());
        var loadedConstructor = Class.forName("net.neoforged.fml.config.LoadedConfig")
                .getDeclaredConstructor(CommentedConfig.class, Path.class, ModConfig.class);
        loadedConstructor.setAccessible(true);
        Path directory = Path.of("debug-command-check").toAbsolutePath();
        FMLPaths.loadAbsolutePaths(directory);
        Path path = directory.resolve("config/veinminerplus-common.toml");
        try {
            CommentedConfig values = CommentedConfig.inMemory();
            Config.SPEC.correct(values);
            Config.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) loadedConstructor.newInstance(values, path, modConfig));
            var dispatcher = new CommandDispatcher<CommandSourceStack>();
            new CommandEvents().onRegisterCommands(new RegisterCommandsEvent(dispatcher,
                    Commands.CommandSelection.DEDICATED, null));
            var source = new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null, 2,
                    "console", Component.literal("console"), null, null);
            require(dispatcher.getRoot().getChild("veinminerplus").getChild("gui") != null,
                    "Adding debug removed the gui command");
            var suggestions = dispatcher.getCompletionSuggestions(
                    dispatcher.parse("veinminerplus debug ", source)).get().getList();
            require(suggestions.stream().map(suggestion -> suggestion.getText()).collect(
                    java.util.stream.Collectors.toSet()).equals(Set.of("true", "false")),
                    "Debug boolean completion is incomplete");
            for (boolean enabled : List.of(true, false)) {
                require(dispatcher.execute("veinminerplus debug " + enabled, source) == 1,
                        "Debug command failed from a non-player console");
                require(Config.DEBUG_LOGGING.getAsBoolean() == enabled, "Debug state did not change immediately");
                try (var reader = Files.newBufferedReader(path)) {
                    CommentedConfig saved = new TomlParser().parse(reader);
                    require(Boolean.valueOf(enabled).equals(saved.get("debugLogging")),
                            "Debug command did not persist to TOML");
                    Config.SPEC.acceptConfig((IConfigSpec.ILoadedConfig) loadedConstructor.newInstance(
                            saved, path, modConfig));
                    require(Config.DEBUG_LOGGING.getAsBoolean() == enabled, "Debug state did not survive config reload");
                }
            }
            for (String invalid : List.of("veinminerplus debug", "veinminerplus debug yes",
                    "veinminerplus debug true extra")) {
                try {
                    dispatcher.execute(invalid, source);
                    throw new AssertionError("Invalid debug command was accepted: " + invalid);
                } catch (CommandSyntaxException expected) {
                    require(!Config.DEBUG_LOGGING.getAsBoolean(), "Invalid command changed debug state");
                }
            }
            try {
                dispatcher.execute("veinminerplus debug true", source.withPermission(1));
                throw new AssertionError("Non-admin changed global debug logging");
            } catch (CommandSyntaxException expected) {
                require(!Config.DEBUG_LOGGING.getAsBoolean(), "Rejected command changed debug state");
            }
        } finally {
            Files.deleteIfExists(path);
            loadConfig();
        }
    }

    private static void checkAePickupIsolation() throws Exception {
        // Allocate only the entity data needed by the listener, without starting a world or loading AE.
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field unsafeField = unsafeClass.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        ItemEntity item = (ItemEntity) unsafeClass.getMethod("allocateInstance", Class.class)
                .invoke(unsafe, ItemEntity.class);
        Method listener = Class.forName("com.extrarawstyle.veinminerplus.mixin.Ae2MagnetPickupMixin")
                .getDeclaredMethod("veinminerplus$skipBypassedDrop", ItemEntityPickupEvent.Pre.class,
                        CallbackInfo.class);
        listener.setAccessible(true);
        for (boolean protectedDrop : List.of(false, true)) {
            item.getPersistentData().putBoolean("veinminerplusBypassAeStorage", protectedDrop);
            for (TriState pickup : TriState.values()) {
                var event = new ItemEntityPickupEvent.Pre(null, item);
                event.setCanPickup(pickup);
                var callback = new CallbackInfo("handle", true);
                listener.invoke(null, event, callback);
                require(callback.isCancelled() == protectedDrop, "AE listener protection ignored the drop marker");
                require(event.canPickup() == pickup, "Skipping AE storage changed normal inventory pickup");
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void checkDropCounts() throws Exception {
        Class<?> type = Class.forName("com.extrarawstyle.veinminerplus.ChainEvents$DropBuffer");
        var constructor = type.getDeclaredConstructor(boolean.class);
        constructor.setAccessible(true);
        Object drops = constructor.newInstance(false);
        Method add = type.getDeclaredMethod("add", ItemStack.class);
        Method addExperience = type.getDeclaredMethod("addExperience", int.class);
        Method clear = type.getDeclaredMethod("clear");
        Field itemCount = type.getDeclaredField("itemCount");
        Field items = type.getDeclaredField("items");
        for (var member : List.of(add, addExperience, clear, itemCount, items)) {
            member.setAccessible(true);
        }

        require(itemCount.getLong(drops) == 0, "New chain inherited a previous drop total");
        add.invoke(drops, ItemStack.EMPTY);
        require(itemCount.getLong(drops) == 0, "Empty stack counted as a drop");
        add.invoke(drops, new ItemStack(Items.DIAMOND, 48));
        add.invoke(drops, new ItemStack(Items.DIAMOND, 8));
        require(itemCount.getLong(drops) == 56, "Merging into an existing stack lost drop units");
        add.invoke(drops, new ItemStack(Items.DIAMOND, 80));
        ItemStack source = new ItemStack(Items.IRON_INGOT, 130);
        add.invoke(drops, source);
        source.setCount(0);
        List<ItemStack> buffered = (List<ItemStack>) items.get(drops);
        require(itemCount.getLong(drops) == 266
                        && buffered.stream().mapToLong(ItemStack::getCount).sum() == 266,
                "Mixed items or split stacks changed the drop total");
        addExperience.invoke(drops, 1000);
        require(itemCount.getLong(drops) == 266, "Experience counted as dropped items");
        buffered.getFirst().shrink(20);
        require(itemCount.getLong(drops) == 266, "Storage insertion changed the original drop total");
        clear.invoke(drops);
        require(buffered.isEmpty() && itemCount.getLong(drops) == 266,
                "Flushing drops discarded the chain's final total");
    }

    @SuppressWarnings("unchecked")
    private static void checkDropDelivery() throws Exception {
        Class<?> dropType = Class.forName("com.extrarawstyle.veinminerplus.ChainEvents$DropBuffer");
        Class<?> jobType = Class.forName("com.extrarawstyle.veinminerplus.ChainEvents$ChainJob");
        var constructor = dropType.getDeclaredConstructor(boolean.class);
        Method add = dropType.getDeclaredMethod("add", ItemStack.class);
        Method addExperience = dropType.getDeclaredMethod("addExperience", int.class);
        Method empty = dropType.getDeclaredMethod("isEmpty");
        Method tickJob = jobType.getDeclaredMethod("tick");
        Method flush = jobType.getDeclaredMethod("flushDrops");
        Method pause = jobType.getDeclaredMethod("pauseWithoutBlocker");
        Method pauseAtBlock = jobType.getDeclaredMethod("pause", BlockPos.class);
        Field count = dropType.getDeclaredField("itemCount");
        Field pendingField = ChainEvents.class.getDeclaredField("PENDING_DROPS");
        Field jobsField = ChainEvents.class.getDeclaredField("ACTIVE_JOBS");
        Field modListField = ModList.class.getDeclaredField("INSTANCE");
        Field fluidHolderField = DeferredHolder.class.getDeclaredField("holder");
        for (var member : List.of(constructor, add, addExperience, empty, tickJob, flush, pause, pauseAtBlock,
                count, pendingField, jobsField, modListField, fluidHolderField)) {
            member.setAccessible(true);
        }
        Map<UUID, Object> pending = (Map<UUID, Object>) pendingField.get(null);
        Map<UUID, Object> jobs = (Map<UUID, Object>) jobsField.get(null);
        Object previousModList = modListField.get(null);
        Object previousFluidHolder = fluidHolderField.get(NeoForgeMod.EMPTY_TYPE);
        // Entity construction needs the empty-fluid holder, but no world/registry loader runs in this check.
        fluidHolderField.set(NeoForgeMod.EMPTY_TYPE, Holder.direct(new FluidType(FluidType.Properties.create())));
        ModList.of(List.of(), List.of());
        setField(ModList.get(), "indexedMods", Map.of());
        DropTestLevel level = allocateWithoutConstructor(DropTestLevel.class);
        level.rules = new GameRules();
        Field random = Level.class.getDeclaredField("random");
        random.setAccessible(true);
        random.set(level, RandomSource.create());
        DropTestPlayer player = allocateWithoutConstructor(DropTestPlayer.class);
        player.setUUID(UUID.randomUUID());
        player.testLevel = level;
        player.connection = allocateWithoutConstructor(DropTestConnection.class);
        Field position = Entity.class.getDeclaredField("position");
        position.setAccessible(true);
        position.set(player, Vec3.ZERO);
        level.owner = player.getUUID();
        Object drops = constructor.newInstance(false);
        Object job = allocateWithoutConstructor(jobType);
        setField(job, "player", player);
        setField(job, "drops", drops);
        setField(job, "level", level);
        setField(job, "mode", ChainMode.REGION);
        setField(job, "targetBlock", Blocks.STONE);
        setField(job, "frontier", new ArrayDeque<>());
        setField(job, "region", true);
        setField(job, "paused", true);
        setField(job, "regionMin", BlockPos.ZERO);
        setField(job, "regionMax", new BlockPos(1, 1, 1));
        boolean consumeHunger = Config.CONSUME_HUNGER.getAsBoolean();
        Config.CONSUME_HUNGER.set(true);
        jobs.put(player.getUUID(), job);
        try {
            add.invoke(drops, new ItemStack(Items.DIAMOND, 48));
            pending.put(player.getUUID(), drops);
            for (int tick = 0; tick < 39; tick++) {
                tickJob.invoke(job);
            }
            require(level.entities == 0 && !(boolean) empty.invoke(drops),
                    "Periodic delivery emitted drops before tick 40");
            tickJob.invoke(job);
            require(level.entities == 1 && level.itemCount == 48 && (boolean) empty.invoke(drops),
                    "Periodic delivery did not emit the buffered items at tick 40");
            require(count.getLong(drops) == 48 && !pending.containsKey(player.getUUID()),
                    "Periodic delivery reset the target counter or retained capture ownership");
            flush.invoke(job);
            require(level.entities == 1, "Repeated delivery duplicated emitted drops");

            addExperience.invoke(drops, 7);
            require(!(boolean) empty.invoke(drops), "Experience-only buffer was treated as empty");
            pending.put(player.getUUID(), drops);
            for (int tick = 0; tick < 40; tick++) {
                tickJob.invoke(job);
            }
            require(level.experience == 7 && (boolean) empty.invoke(drops) && count.getLong(drops) == 48,
                    "Experience-only delivery lost XP or changed the item target counter");

            add.invoke(drops, new ItemStack(Items.IRON_INGOT, 5));
            pending.put(player.getUUID(), drops);
            int beforePause = level.entities;
            setField(job, "paused", false);
            pause.invoke(job);
            require(level.entities == beforePause + 1 && level.itemCount == 53
                            && (boolean) empty.invoke(drops) && count.getLong(drops) == 53,
                    "Pausing a region did not immediately release its earned items");
            pause.invoke(job);
            flush.invoke(job);
            require(level.entities == beforePause + 1, "Repeated pause or finish delivery duplicated items");

            add.invoke(drops, new ItemStack(Items.IRON_INGOT, 3));
            pending.put(player.getUUID(), drops);
            pauseAtBlock.invoke(job, new BlockPos(1, 0, 0));
            require(level.itemCount == 56 && (boolean) empty.invoke(drops),
                    "A blocking block pause retained its earned items");

            add.invoke(drops, new ItemStack(Items.IRON_INGOT, 2));
            pending.put(player.getUUID(), drops);
            player.testLevel = allocateWithoutConstructor(DropTestLevel.class);
            ((DropTestLevel) player.testLevel).rules = new GameRules();
            ((DropTestLevel) player.testLevel).owner = player.getUUID();
            random.set(player.testLevel, RandomSource.create());
            tickJob.invoke(job);
            DropTestLevel destination = (DropTestLevel) player.testLevel;
            require(destination.itemCount == 2 && (boolean) empty.invoke(drops)
                            && count.getLong(drops) == 58 && !jobs.containsKey(player.getUUID()),
                    "Changing dimensions discarded buffered drops or retained the old job");
        } finally {
            pending.remove(player.getUUID(), drops);
            jobs.remove(player.getUUID(), job);
            Config.CONSUME_HUNGER.set(consumeHunger);
            modListField.set(null, previousModList);
            fluidHolderField.set(NeoForgeMod.EMPTY_TYPE, previousFluidHolder);
        }
    }

    private static final class DropTestLevel extends ServerLevel {
        private GameRules rules;
        private UUID owner;
        private int entities;
        private int itemCount;
        private int experience;

        private DropTestLevel() {
            super(null, null, null, null, null, null, null, false, 0L, List.of(), false, null);
        }

        @Override
        public GameRules getGameRules() {
            return rules;
        }

        @Override
        public boolean addFreshEntity(Entity entity) {
            try {
                Field field = ChainEvents.class.getDeclaredField("PENDING_DROPS");
                field.setAccessible(true);
                require(!((Map<?, ?>) field.get(null)).containsKey(owner),
                        "Emitted drops still belonged to a pending capture buffer");
            } catch (ReflectiveOperationException exception) {
                throw new AssertionError(exception);
            }
            entities++;
            if (entity instanceof ItemEntity item) {
                itemCount += item.getItem().getCount();
            } else if (entity instanceof ExperienceOrb orb) {
                experience += orb.getValue();
            }
            return true;
        }

        @Override
        public <T extends Entity> List<T> getEntities(EntityTypeTest<Entity, T> type, AABB bounds,
                java.util.function.Predicate<? super T> predicate) {
            return List.of();
        }
    }

    private static final class DropTestPlayer extends ServerPlayer {
        private ServerLevel testLevel;

        private DropTestPlayer() {
            super(null, null, null, null);
        }

        @Override
        public ServerLevel serverLevel() {
            return testLevel;
        }

        @Override
        public boolean isAlive() {
            return true;
        }

        @Override
        public boolean isSpectator() {
            return false;
        }

        @Override
        public GameProfile getGameProfile() {
            return new GameProfile(getUUID(), "DropDeliveryCheck");
        }

        @Override
        public void displayClientMessage(Component component, boolean actionBar) {
        }
    }

    private static final class DropTestConnection extends ServerGamePacketListenerImpl {
        private DropTestConnection() {
            super(null, null, null, null);
        }

        @Override
        public void send(Packet<?> packet) {
        }
    }

    private static void checkBlastTargetParsing() {
        var valid = Map.ofEntries(
                Map.entry("20k", 20_000L), Map.entry("20K", 20_000L),
                Map.entry("20m", 20_000_000L), Map.entry("20M", 20_000_000L),
                Map.entry("1m", 1_000_000L), Map.entry("0m", 0L),
                Map.entry("20", 20L), Map.entry("20000", 20_000L),
                Map.entry("0", 0L), Map.entry("0k", 0L), Map.entry("0K", 0L),
                Map.entry("00020", 20L), Map.entry("00020k", 20_000L), Map.entry("00020m", 20_000_000L),
                Map.entry("0000", 0L),
                Map.entry(Long.toString(Long.MAX_VALUE), Long.MAX_VALUE),
                Map.entry("9223372036854775k", 9_223_372_036_854_775_000L),
                Map.entry("9223372036854775K", 9_223_372_036_854_775_000L),
                Map.entry("9223372036854m", 9_223_372_036_854_000_000L));
        for (var sample : valid.entrySet()) {
            require(BlastDropSettings.parseTarget(sample.getKey()) == sample.getValue(),
                    "Blast target parsing changed the count: " + sample.getKey());
        }
        for (String invalid : List.of("", "k", "K", "m", "M", "-1", "-20k", "+20k", "1.5k", "20.0",
                "1.5m", "20mm", "m20", "20mK", "k20", "20k1", "20kk", "20kK", "20Kk", "20KK",
                "20 k", " 20k", "20k ", "20\n", "20k\n", "1e3",
                "9223372036854775808", "9223372036854775808k", "9223372036854776k",
                "9223372036855m", Long.toString(Long.MAX_VALUE) + "k")) {
            require(BlastDropSettings.parseTarget(invalid) == -1L,
                    "Malformed or overflowing blast target was accepted: " + invalid);
        }
    }

    private static void checkBlastTargets() throws Exception {
        CompoundTag data = new CompoundTag();
        data.putString("unrelated", "preserved");
        var modes = List.of(ChainMode.BLAST_SAME, ChainMode.BLAST_ORES,
                ChainMode.BLAST_ANY, ChainMode.BLAST_LOGS);
        var targets = List.of(BlastDropSettings.parseTarget("20k"), 64L,
                (long) Integer.MAX_VALUE + 1L, Long.MAX_VALUE);
        for (int index = 0; index < modes.size(); index++) {
            ChainMode mode = modes.get(index);
            require(BlastDropSettings.getTarget(data, mode) == 0L,
                    "Unconfigured blast target should preserve held-key behavior");
            BlastDropSettings.setTarget(data, mode, targets.get(index));
        }
        CompoundTag reloaded = TagParser.parseTag(data.toString());
        for (int index = 0; index < modes.size(); index++) {
            require(BlastDropSettings.getTarget(reloaded, modes.get(index)) == targets.get(index),
                    "Blast targets were coupled or lost during persistence: " + modes.get(index));
        }
        require("preserved".equals(reloaded.getString("unrelated")),
                "Saving blast targets overwrote unrelated player data");
        CompoundTag beforeInvalid = reloaded.copy();
        for (ChainMode mode : ChainMode.values()) {
            if (!mode.isBlast()) {
                BlastDropSettings.setTarget(reloaded, mode, 128L);
                require(BlastDropSettings.getTarget(reloaded, mode) == 0L,
                        "A non-blast mode accepted an automatic drop target");
            }
        }
        for (long invalid : List.of(-1L, Long.MIN_VALUE)) {
            for (ChainMode mode : modes) {
                BlastDropSettings.setTarget(reloaded, mode, invalid);
            }
        }
        require(beforeInvalid.equals(reloaded), "Invalid blast settings mutated player data");
        BlastDropSettings.setTarget(reloaded, ChainMode.BLAST_SAME, 0L);
        require(BlastDropSettings.getTarget(reloaded, ChainMode.BLAST_SAME) == 0L,
                "Setting zero did not restore held-key behavior");
        require(BlastDropSettings.getTarget(reloaded, ChainMode.BLAST_ORES) == 64L,
                "Disabling one blast target changed another mode");
        reloaded.getCompound("veinminerplusBlastDropTargets")
                .putLong(ChainMode.BLAST_ANY.name(), -1L);
        require(BlastDropSettings.getTarget(reloaded, ChainMode.BLAST_ANY) == 0L,
                "Negative persisted blast target enabled autonomous mining");

        ServerPlayer original = testPlayer();
        original.getPersistentData().put("veinminerplusBlastDropTargets",
                data.getCompound("veinminerplusBlastDropTargets").copy());
        ServerPlayer respawned = testPlayer();
        respawned.getPersistentData().putString("unrelated", "respawned");
        BlastDropSettings.copy(original, respawned);
        for (int index = 0; index < modes.size(); index++) {
            require(BlastDropSettings.getTarget(respawned, modes.get(index)) == targets.get(index),
                    "Player clone lost a blast target");
        }
        require("respawned".equals(respawned.getPersistentData().getString("unrelated")),
                "Copying blast targets overwrote unrelated respawn data");
        BlastDropSettings.setTarget(original, ChainMode.BLAST_ORES, 999L);
        require(BlastDropSettings.getTarget(respawned, ChainMode.BLAST_ORES) == 64L,
                "Player clone retained a mutable reference to the old targets");
    }

    @SuppressWarnings("unchecked")
    private static void checkBlastJob() throws Exception {
        Class<?> type = Class.forName("com.extrarawstyle.veinminerplus.ChainEvents$ChainJob");
        Class<?> dropType = Class.forName("com.extrarawstyle.veinminerplus.ChainEvents$DropBuffer");
        var dropConstructor = dropType.getDeclaredConstructor(boolean.class);
        dropConstructor.setAccessible(true);
        Object drops = dropConstructor.newInstance(false);
        Method add = dropType.getDeclaredMethod("add", ItemStack.class);
        Method reached = type.getDeclaredMethod("hasReachedDropTarget");
        Method canContinue = type.getDeclaredMethod("canContinue");
        Method blockBudget = type.getDeclaredMethod("hasBlockBudget");
        Method toolUnchanged = type.getDeclaredMethod("isToolUnchanged");
        Field items = dropType.getDeclaredField("items");
        for (var member : List.of(add, reached, canContinue, blockBudget, toolUnchanged, items)) {
            member.setAccessible(true);
        }

        ServerPlayer player = testPlayer();
        ItemStack tool = new ItemStack(Items.DIAMOND_PICKAXE);
        player.getInventory().setItem(0, tool);
        Object job = allocateWithoutConstructor(type);
        setField(job, "player", player);
        setField(job, "drops", drops);
        setField(job, "mode", ChainMode.BLAST_SAME);
        setField(job, "toolSlot", 0);
        setField(job, "dropTarget", 0L);
        setField(job, "brokenCount", 1L);
        setField(job, "totalLimit", 1);
        Field heldField = ChainEvents.class.getDeclaredField("HELD_KEYS");
        heldField.setAccessible(true);
        Set<UUID> held = (Set<UUID>) heldField.get(null);
        Field jobsField = ChainEvents.class.getDeclaredField("ACTIVE_JOBS");
        jobsField.setAccessible(true);
        Map<UUID, Object> jobs = (Map<UUID, Object>) jobsField.get(null);
        try {
            require(!(boolean) canContinue.invoke(job), "Unconfigured blast continued after key release");
            require(!(boolean) blockBudget.invoke(job), "Unconfigured blast ignored the block cap");
            held.add(player.getUUID());
            require((boolean) canContinue.invoke(job), "Held-key blast could not continue");
            held.remove(player.getUUID());

            setField(job, "dropTarget", 10L);
            require((boolean) canContinue.invoke(job), "Configured blast stopped after key release");
            require((boolean) blockBudget.invoke(job), "Configured target was cut short by the block cap");
            require(!(boolean) reached.invoke(job), "Empty drop buffer reached a positive target");
            add.invoke(drops, new ItemStack(Items.DIAMOND, 9));
            require(!(boolean) reached.invoke(job), "Blast stopped before the actual item target");
            add.invoke(drops, new ItemStack(Items.DIAMOND, 4));
            require((boolean) reached.invoke(job) && !(boolean) canContinue.invoke(job),
                    "A multi-item drop that crossed the target did not stop the blast");
            List<ItemStack> buffered = (List<ItemStack>) items.get(drops);
            require(buffered.stream().mapToLong(ItemStack::getCount).sum() == 13L,
                    "Stopping at a crossed target trimmed earned drops");
            setField(job, "dropTarget", 13L);
            require((boolean) reached.invoke(job), "Exactly meeting a drop target did not stop the blast");
            setField(job, "dropTarget", 0L);
            require(!(boolean) reached.invoke(job), "Zero target treated existing drops as a stop condition");

            Object rootDrops = dropConstructor.newInstance(false);
            setField(job, "drops", rootDrops);
            setField(job, "dropTarget", 1L);
            add.invoke(rootDrops, new ItemStack(Items.DIAMOND, 1));
            require((boolean) reached.invoke(job) && !(boolean) canContinue.invoke(job),
                    "The manually mined root block did not count toward the target");

            setField(job, "drops", dropConstructor.newInstance(false));
            setField(job, "dropTarget", 10L);
            require((boolean) toolUnchanged.invoke(job), "Unchanged held tool interrupted autonomous mining");
            tool.setDamageValue(4);
            require((boolean) toolUnchanged.invoke(job), "Ordinary durability loss interrupted autonomous mining");
            CompoundTag energy = new CompoundTag();
            energy.putLong("energy", 1000L);
            tool.set(DataComponents.CUSTOM_DATA, CustomData.of(energy));
            require((boolean) toolUnchanged.invoke(job), "Charging a held tool interrupted autonomous mining");
            energy.putLong("energy", 999L);
            tool.set(DataComponents.CUSTOM_DATA, CustomData.of(energy));
            require((boolean) toolUnchanged.invoke(job), "Energy consumption interrupted autonomous mining");
            tool.setCount(2);
            require((boolean) toolUnchanged.invoke(job), "Changing held stack count interrupted autonomous mining");
            tool.setCount(1);
            player.getInventory().setItem(0, tool.copy());
            require((boolean) toolUnchanged.invoke(job), "Replacing a held stack interrupted autonomous mining");
            ItemStack replacement = tool.copy();
            replacement.set(DataComponents.CUSTOM_NAME, Component.literal("changed"));
            player.getInventory().setItem(0, replacement);
            require((boolean) toolUnchanged.invoke(job), "Changing held item components interrupted autonomous mining");
            player.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
            require((boolean) toolUnchanged.invoke(job), "Changing held item type interrupted autonomous mining");
            player.getInventory().setItem(0, ItemStack.EMPTY);
            require((boolean) toolUnchanged.invoke(job), "Removing the held item interrupted autonomous mining");
            player.getInventory().setItem(0, tool);
            player.getInventory().setItem(1, new ItemStack(Items.DIAMOND_PICKAXE));
            player.getInventory().selected = 1;
            require((boolean) toolUnchanged.invoke(job) && (boolean) canContinue.invoke(job),
                    "Changing selected slot interrupted autonomous mining");
            setField(job, "dropTarget", 0L);
            require(!(boolean) toolUnchanged.invoke(job), "Held-key mining lost its original selected-slot guard");
            player.getInventory().selected = 0;
            player.getInventory().setItem(0, new ItemStack(Items.IRON_PICKAXE));
            require((boolean) toolUnchanged.invoke(job), "Held-key mining lost its existing same-slot refill behavior");
            jobs.put(player.getUUID(), job);
            setField(job, "dropTarget", 10L);
            ChainEvents.stopAutomaticBlast(testPlayer());
            require(jobs.get(player.getUUID()) == job, "Wheel stop affected another player's automatic blast");
            setField(job, "dropTarget", 0L);
            ChainEvents.stopAutomaticBlast(player);
            require(jobs.get(player.getUUID()) == job, "Wheel stop cancelled a held-key job without a target");
        } finally {
            held.remove(player.getUUID());
            jobs.remove(player.getUUID(), job);
        }
    }

    @SuppressWarnings("unchecked")
    private static void checkRegionLifecycle() throws Exception {
        Class<?> boxType = Class.forName("com.extrarawstyle.veinminerplus.ChainEvents$RegionBox");
        var boxConstructor = boxType.getDeclaredConstructor(ServerLevel.class, BlockPos.class, BlockPos.class);
        boxConstructor.setAccessible(true);
        Object box = boxConstructor.newInstance(null, BlockPos.ZERO, new BlockPos(1, 1, 1));
        Field regionsField = ChainEvents.class.getDeclaredField("PENDING_REGIONS");
        regionsField.setAccessible(true);
        Map<UUID, Object> regions = (Map<UUID, Object>) regionsField.get(null);
        ServerPlayer player = testPlayer();
        ServerPlayer other = testPlayer();
        ChainEvents events = new ChainEvents();
        try {
            regions.put(player.getUUID(), box);
            regions.put(other.getUUID(), box);
            events.onPlayerClone(new PlayerEvent.Clone(testPlayer(), player, true));
            require(!regions.containsKey(player.getUUID()), "Respawn retained a pending region selection");
            require(regions.containsKey(other.getUUID()), "Respawn cleared another player's region selection");
            regions.put(player.getUUID(), box);
            events.onPlayerLogout(new PlayerEvent.PlayerLoggedOutEvent(player));
            require(!regions.containsKey(player.getUUID()), "Logout retained a pending region selection");
            require(regions.containsKey(other.getUUID()), "Logout cleared another player's region selection");
        } finally {
            regions.remove(player.getUUID());
            regions.remove(other.getUUID());
        }
    }

    private static ServerPlayer testPlayer() throws Exception {
        ServerPlayer player = allocateWithoutConstructor(ServerPlayer.class);
        player.setUUID(UUID.randomUUID());
        Field inventory = Player.class.getDeclaredField("inventory");
        inventory.setAccessible(true);
        inventory.set(player, new Inventory(player));
        return player;
    }

    private static <T> T allocateWithoutConstructor(Class<T> type) throws Exception {
        // Job constructors require a live level; these checks need only their decision fields.
        Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
        Field unsafeField = unsafeClass.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        Object unsafe = unsafeField.get(null);
        return type.cast(unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static void checkBlacklist() throws Exception {
        BlockState stone = Blocks.STONE.defaultBlockState();
        BlockState dirt = Blocks.DIRT.defaultBlockState();
        require(Config.parseWhitelistText("x".repeat(Config.MAX_WHITELIST_ENTRY_LENGTH)).isEmpty(),
                "Namespace expansion exceeded the rule length bound");
        require(Config.BLOCK_BLACKLIST.get().isEmpty(), "Blacklist should default to empty");
        Config.BLOCK_BLACKLIST.set(List.of("minecraft:stone"));
        require(Config.isBlockBlacklisted(stone), "Exact blacklist ID did not match");
        require(!Config.isBlockBlacklisted(dirt), "Unlisted block was rejected");
        Method eligibility = ChainEvents.class.getDeclaredMethod("eligibilityFailure", ServerLevel.class,
                ServerPlayer.class, BlockPos.class, BlockState.class, Block.class, ChainMode.class, Set.class);
        eligibility.setAccessible(true);
        for (ChainMode mode : ChainMode.values()) {
            String reason = (String) eligibility.invoke(null, null, null, BlockPos.ZERO, stone, Blocks.STONE,
                    mode, Set.of("*"));
            require("blacklisted".equals(reason), "Blacklist did not take priority in " + mode);
        }
        Config.BLOCK_BLACKLIST.set(List.of("*_ore"));
        require(Config.isBlockBlacklisted(Blocks.IRON_ORE.defaultBlockState()), "Path wildcard did not match");
        require(!Config.isBlockBlacklisted(stone), "Changing rules kept a stale blacklist match");
        Config.BLOCK_BLACKLIST.set(List.of("minecraft:*"));
        require(Config.isBlockBlacklisted(stone) && Config.isBlockBlacklisted(dirt),
                "Namespaced wildcard did not match");
        TagKey<Block> testTag = TagKey.create(Registries.BLOCK,
                ResourceLocation.fromNamespaceAndPath("veinminerplus", "blacklist_test"));
        BuiltInRegistries.BLOCK.bindTags(Map.of(testTag, List.of(BuiltInRegistries.BLOCK.wrapAsHolder(Blocks.STONE))));
        Config.BLOCK_BLACKLIST.set(List.of("#veinminerplus:blacklist_test"));
        require(Config.isBlockBlacklisted(stone), "Blacklist block tag did not match");
        BuiltInRegistries.BLOCK.bindTags(Map.of(testTag, List.of(BuiltInRegistries.BLOCK.wrapAsHolder(Blocks.DIRT))));
        require(!Config.isBlockBlacklisted(stone) && Config.isBlockBlacklisted(dirt),
                "Tag reload kept a stale blacklist match");
        Config.setClientBlacklist("minecraft:stone");
        require(Config.isClientBlockBlacklisted(stone) && !Config.isClientBlockBlacklisted(dirt),
                "Client blacklist did not use server rules");
        Config.resetClientBlacklist();
        Config.BLOCK_BLACKLIST.set(List.of());
        require(!Config.isBlockBlacklisted(stone), "Clearing blacklist kept a stale match");
    }

    @SuppressWarnings("unchecked")
    private static void checkBlacklistCache() throws Exception {
        Field field = ChainEvents.class.getDeclaredField("PERSISTENT_CHUNK_SCAN_CACHE");
        field.setAccessible(true);
        Map<Long, List<BlockPos>> cache = (Map<Long, List<BlockPos>>) field.get(null);
        BlockState stone = Blocks.STONE.defaultBlockState();
        Config.BLOCK_BLACKLIST.set(List.of("minecraft:stone"));
        require(Config.isBlockBlacklisted(stone), "Blacklist cache setup failed");
        cache.put(1L, List.of(BlockPos.ZERO));
        cache.put(2L, List.of());
        require(Config.isBlockBlacklisted(stone) && cache.size() == 2,
                "Unchanged blacklist discarded useful scan results");
        Config.BLOCK_BLACKLIST.set(List.of());
        require(!Config.isBlockBlacklisted(stone) && cache.isEmpty(),
                "Removing a blacklist rule kept filtered chunk results");
        Config.BLOCK_BLACKLIST.set(List.of("minecraft:stone"));
        require(Config.isBlockBlacklisted(stone), "Blacklist reload setup failed");
        cache.put(1L, List.of(BlockPos.ZERO));
        cache.put(2L, List.of());
        loadConfig();
        require(!Config.isBlockBlacklisted(stone) && cache.isEmpty(),
                "Reloading the config kept filtered chunk results");
        cache.put(1L, List.of(BlockPos.ZERO));
        cache.put(2L, List.of());
        ChainEvents events = new ChainEvents();
        events.onTagsUpdated(new TagsUpdatedEvent(RegistryAccess.EMPTY, true, true));
        require(cache.size() == 2, "Integrated client tag notification discarded server scan results");
        events.onTagsUpdated(new TagsUpdatedEvent(RegistryAccess.EMPTY, false, false));
        require(cache.isEmpty(), "Reloading block tags kept filtered chunk results");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
