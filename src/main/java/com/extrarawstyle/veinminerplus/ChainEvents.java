package com.extrarawstyle.veinminerplus;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.TagsUpdatedEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.level.BlockDropsEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

public final class ChainEvents {
    // Work is deliberately bounded so one large blast cannot monopolize the server thread.
    private static final int SEARCH_CHECKS_PER_TICK = 16384;
    private static final int SEARCH_CHECKS_PER_CENTER = 256;
    private static final int BLOCK_BREAKS_PER_TICK = 8;
    // Sparse blasts search chunk by chunk so a wide radius cannot stall one tick.
    // A same-block blast that produced no chain re-notifies at most this often.
    private static final int CHAIN_FAIL_NOTICE_COOLDOWN = 40;
    // Ores that differ only by host stone are the same ore to a player, so a vein
    // that crosses the stone/deepslate boundary must still chain as one deposit.
    // These host names are stripped from a block id before families are compared.
    private static final String ORE_SUFFIX = "_ore";
    private static final String[] ORE_HOST_STONES = { "deepslate", "slate", "stone", "endstone", "netherrack",
            "nether", "end", "other", "blackstone", "basalt", "tuff", "granite", "diorite", "andesite", "marble",
            "limestone" };
    // Pre-computed suffixes and prefixes for ore family key computation
    private static final String[] ORE_HOST_SUFFIXES = createOreSuffixes();
    private static final String[] ORE_HOST_PREFIXES = createOrePrefixes();

    private static String[] createOreSuffixes() {
        String[] suffixes = new String[ORE_HOST_STONES.length];
        for (int i = 0; i < ORE_HOST_STONES.length; i++) {
            suffixes[i] = "_" + ORE_HOST_STONES[i];
        }
        return suffixes;
    }

    private static String[] createOrePrefixes() {
        String[] prefixes = new String[ORE_HOST_STONES.length];
        for (int i = 0; i < ORE_HOST_STONES.length; i++) {
            prefixes[i] = ORE_HOST_STONES[i] + "_";
        }
        return prefixes;
    }

    private static Map<Long, List<BlockPos>> createLRUCache() {
        return Collections.synchronizedMap(new LinkedHashMap<Long, List<BlockPos>>(512, 0.75f, true) {
            private static final long serialVersionUID = 1L;
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, List<BlockPos>> eldest) {
                return size() > 512;
            }
        });
    }

    private static final TagKey<Block> ORE_BLOCKS = TagKey.create(Registries.BLOCK,
            ResourceLocation.withDefaultNamespace("ores"));
    private static final TagKey<Block> COMMON_ORE_BLOCKS = TagKey.create(Registries.BLOCK,
            ResourceLocation.fromNamespaceAndPath("c", "ores"));
    private static final List<BlockPos> NORMAL_OFFSETS = createNormalOffsets();
    private static final Map<String, List<BlockPos>> BLAST_OFFSETS = new ConcurrentHashMap<>();
    private static final Map<String, List<ChunkOffset>> SPARSE_CHUNK_OFFSETS = new ConcurrentHashMap<>();
    // Pure memoisation of oreFamilyKey; bounded by the size of the block registry.
    private static final Map<Block, String> ORE_FAMILY_KEYS = new HashMap<>();
    // Cache for isOre checks; bounded by the size of the block registry.
    private static final Map<Block, Boolean> ORE_CACHE = new HashMap<>();
    // Persistent cache for chunk scan results (LRU with 512 entry limit, auto-managed)
    private static final Map<Long, List<BlockPos>> PERSISTENT_CHUNK_SCAN_CACHE = createLRUCache();
    private static final Map<UUID, ChainFailNotice> CHAIN_FAIL_NOTICES = new HashMap<>();
    private static final Map<UUID, ChainMode> PLAYER_MODES = new HashMap<>();
    private static final Set<UUID> HELD_KEYS = new HashSet<>();
    private static final Set<UUID> AE_STORAGE_BYPASS = new HashSet<>();
    private static final Map<UUID, ChainJob> ACTIVE_JOBS = new HashMap<>();
    private static final Map<UUID, RightClickJob> ACTIVE_RIGHT_CLICK_JOBS = new HashMap<>();
    private static final Set<UUID> RIGHT_CLICK_GUARD = new HashSet<>();
    private static final Set<UUID> PENDING_JOBS = new HashSet<>();
    private static final Map<UUID, DropBuffer> PENDING_DROPS = new HashMap<>();
    private static final Map<UUID, BreakFace> LAST_BREAK_FACES = new HashMap<>();
    private static final Map<UUID, HungerStart> HUNGER_STARTS = new HashMap<>();
    private static final Map<UUID, HungerProtection> HUNGER_PROTECTIONS = new HashMap<>();
    // A selected-but-not-started region. Removed when the job starts or the
    // player leaves region mode.
    private static final Map<UUID, RegionBox> PENDING_REGIONS = new HashMap<>();
    // Cache the compiled whitelist matcher to avoid recreating it every search
    private static volatile WhitelistMatcher cachedWhitelistMatcher = null;
    private static volatile int cachedWhitelistVersion = -1;

    @SubscribeEvent
    public void onTagsUpdated(TagsUpdatedEvent event) {
        if (event.shouldUpdateStaticData()) {
            invalidateChunkScanCache();
        }
    }

    @SubscribeEvent
    public void onPlayerLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            NetworkHandler.syncBlacklist(player);
        }
    }

    @SubscribeEvent
    public void onPlayerClone(PlayerEvent.Clone event) {
        BlastDropSettings.copy(event.getOriginal(), event.getEntity());
        PENDING_REGIONS.remove(event.getOriginal().getUUID());
    }

    @SubscribeEvent
    public void onPlayerChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        RegionBox pending = PENDING_REGIONS.remove(event.getEntity().getUUID());
        if (pending != null && event.getEntity() instanceof ServerPlayer player) {
            NetworkHandler.sendRegionStatus(player, RegionPhase.NONE, pending.min(), pending.max(), null);
        }
    }

    @SubscribeEvent
    public void onPlayerLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.getEntity().getUUID();
        if (event.getEntity() instanceof ServerPlayer player) {
            ChainJob job = ACTIVE_JOBS.get(id);
            if (job != null) {
                job.finish();
            }
            RightClickJob rightClickJob = ACTIVE_RIGHT_CLICK_JOBS.get(id);
            if (rightClickJob != null) {
                rightClickJob.finish();
            }
            DropBuffer pendingDrops = PENDING_DROPS.remove(id);
            if (pendingDrops != null) {
                pendingDrops.flush(player.serverLevel(), player);
            }
            HungerProtection protection = HUNGER_PROTECTIONS.remove(id);
            if (protection != null) {
                protection.restore();
                player.removeEffect(ModEffects.CHAIN_SATURATION);
            }
        }
        PLAYER_MODES.remove(id);
        HELD_KEYS.remove(id);
        AE_STORAGE_BYPASS.remove(id);
        PENDING_JOBS.remove(id);
        PENDING_REGIONS.remove(id);
        LAST_BREAK_FACES.remove(id);
        HUNGER_STARTS.remove(id);
        HUNGER_PROTECTIONS.remove(id);
    }

    @SubscribeEvent
    public void onLeftClickBlock(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntity() instanceof ServerPlayer player
                && event.getAction() == PlayerInteractEvent.LeftClickBlock.Action.START) {
            LAST_BREAK_FACES.put(player.getUUID(), new BreakFace(event.getPos().immutable(), event.getFace()));
            if (!Config.CONSUME_HUNGER.getAsBoolean() && !player.isCreative()) {
                HUNGER_STARTS.put(player.getUUID(),
                        new HungerStart(event.getPos().immutable(), HungerSnapshot.capture(player)));
            }
        }
    }

    // Capture the original block before mods such as Create consume the event.
    // The guarded useItemOn below still runs the full interaction event pipeline.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onRightClickBlock(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntity() instanceof ServerPlayer player)
                || event.isCanceled()
                || RIGHT_CLICK_GUARD.contains(player.getUUID())
                || !HELD_KEYS.contains(player.getUUID())
                || ACTIVE_JOBS.containsKey(player.getUUID())
                || ACTIVE_RIGHT_CLICK_JOBS.containsKey(player.getUUID())
                || event.getItemStack().isEmpty()) {
            return;
        }

        ServerLevel level = player.serverLevel();
        BlockPos origin = event.getPos().immutable();
        BlockState state = level.getBlockState(origin);
        if (state.isAir() || Config.isBlockBlacklisted(state) || !level.mayInteract(player, origin)) {
            return;
        }

        ChainMode mode = PLAYER_MODES.getOrDefault(player.getUUID(), configuredDefaultMode());
        if (mode != ChainMode.USE_BLOCK && !(mode == ChainMode.NORMAL && state.is(BlockTags.LOGS))) {
            return;
        }

        InteractionHand hand = event.getHand();
        ItemStack stack = player.getItemInHand(hand);
        Item item = stack.getItem();
        RIGHT_CLICK_GUARD.add(player.getUUID());
        InteractionResult result;
        try {
            result = player.gameMode.useItemOn(player, level, stack, hand, event.getHitVec());
        } finally {
            RIGHT_CLICK_GUARD.remove(player.getUUID());
        }

        event.setCanceled(true);
        event.setCancellationResult(result);
        if (result.consumesAction()) {
            ACTIVE_RIGHT_CLICK_JOBS.put(player.getUUID(),
                    new RightClickJob(level, player, origin, state.getBlock(), hand, event.getFace(), item));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onBlockBreakStart(BlockEvent.BreakEvent event) {
        if (event.isCanceled()
                || !(event.getPlayer() instanceof ServerPlayer player)
                || !HELD_KEYS.contains(player.getUUID())
                || ACTIVE_JOBS.containsKey(player.getUUID())
                || Config.CONSUME_HUNGER.getAsBoolean()
                || player.isCreative()) {
            return;
        }

        HungerStart start = HUNGER_STARTS.get(player.getUUID());
        if (start == null || !start.pos().equals(event.getPos())) {
            HUNGER_STARTS.put(player.getUUID(),
                    new HungerStart(event.getPos().immutable(), HungerSnapshot.capture(player)));
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBlockBreak(BlockEvent.BreakEvent event) {
        if (!(event.getPlayer() instanceof ServerPlayer player)
                || !(event.getLevel() instanceof ServerLevel level)) {
            return;
        }

        BlockPos target = event.getPos().immutable();
        BlockState state = event.getState();

        // ✅ 优化：块被破坏时清除该区块的缓存
        if (!event.isCanceled()) {
            PERSISTENT_CHUNK_SCAN_CACHE.remove(chunkKey(target.getX() >> 4, target.getZ() >> 4));
        }

        boolean rootBreak = !ACTIVE_JOBS.containsKey(player.getUUID());
        if (rootBreak) {
            debug("break event player={} canceled={} held={} pending={} target={} id={}",
                    player.getGameProfile().getName(), event.isCanceled(), HELD_KEYS.contains(player.getUUID()),
                    PENDING_JOBS.contains(player.getUUID()), target, blockId(state.getBlock()));
        }
        if (event.isCanceled()) {
            debug("break ignored reason=event canceled");
            return;
        }
        if (!HELD_KEYS.contains(player.getUUID())) {
            debug("break ignored reason=key not held");
            return;
        }
        if (ACTIVE_JOBS.containsKey(player.getUUID())) {
            return;
        }
        if (PENDING_JOBS.contains(player.getUUID())) {
            debug("break ignored reason=pending job");
            return;
        }

        ChainMode mode = PLAYER_MODES.getOrDefault(player.getUUID(), configuredDefaultMode());
        if (mode == ChainMode.XRAY) {
            return;
        }
        // Region mode only ever runs from an explicit two-corner selection;
        // holding the chain key while mining must not start a chain job.
        if (mode.isRegion()) {
            return;
        }
        if (mode == ChainMode.USE_BLOCK && !isContainer(level, target, state)) {
            return;
        }
        String rejection = eligibilityFailure(level, player, target, state, state.getBlock(), mode,
                configuredWhitelist());
        if (rejection != null) {
            debug("break ignored reason={} mode={} target={}", rejection, mode, blockId(state.getBlock()));
            return;
        }

        // Keep the chain bound to the selected slot while allowing inventory
        // auto-refill to replace a broken tool in that slot.
        int toolSlot = player.getInventory().selected;

        Direction face = resolveBreakFace(player, target);
        DropBuffer drops = new DropBuffer(AE_STORAGE_BYPASS.contains(player.getUUID()));
        PENDING_DROPS.put(player.getUUID(), drops);
        // ✅ 移除无效操作：立即添加又删除 PENDING_JOBS 没有意义
        HungerStart hungerStart = HUNGER_STARTS.remove(player.getUUID());
        HungerSnapshot hungerBefore = hungerStart != null && hungerStart.pos().equals(target)
                ? hungerStart.snapshot()
                : HungerSnapshot.capture(player);
        if (!Config.CONSUME_HUNGER.getAsBoolean() && !player.isCreative()) {
            HUNGER_PROTECTIONS.put(player.getUUID(), new HungerProtection(player, hungerBefore));
        }
        ACTIVE_JOBS.put(player.getUUID(), new ChainJob(level, player, target, state.getBlock(), face, mode, drops,
                toolSlot));
        showHungerProtectionEffect(player);
        showProgress(player, 1, drops.itemCount);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBlockDrops(BlockDropsEvent event) {
        if (!(event.getBreaker() instanceof ServerPlayer player)) {
            return;
        }

        ChainJob job = ACTIVE_JOBS.get(player.getUUID());
        if (job == null || (!event.getPos().equals(job.collectingDropPos)
                && !(PENDING_DROPS.containsKey(player.getUUID()) && event.getPos().equals(job.origin)))) {
            return;
        }
        DropBuffer drops = PENDING_DROPS.get(player.getUUID());
        if (drops == null) {
            drops = job.drops;
        }
        if (drops == null) {
            return;
        }

        for (ItemEntity item : event.getDrops()) {
            drops.add(item.getItem());
        }
        event.getDrops().clear();
        drops.addExperience(event.getDroppedExperience());
        event.setDroppedExperience(0);
        if (PENDING_DROPS.remove(player.getUUID(), drops)) {
            showProgress(player, 1, drops.itemCount);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onServerTick(ServerTickEvent.Post event) {
        List<ChainJob> jobs = new ArrayList<>(ACTIVE_JOBS.values());
        int runningRegions = 0;
        for (ChainJob job : jobs) {
            if (job.region && !job.paused) runningRegions++;
        }
        long budget = runningRegions == 0 ? 0 : regionBudgetNanos(
                event.getServer().getAverageTickTimeNanos(), runningRegions);
        for (ChainJob job : jobs) {
            job.regionBudgetNanos = budget;
            job.tick();
        }
        for (RightClickJob job : new ArrayList<>(ACTIVE_RIGHT_CLICK_JOBS.values())) {
            job.tick();
        }
    }

    // Share up to 8 ms of a 50 ms tick. Even under load, keep the selection moving.
    static long regionBudgetNanos(long averageTickNanos, int runningRegions) {
        return Math.max(1_000_000L, Math.min(8_000_000L, 50_000_000L - averageTickNanos)) / runningRegions;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        UUID id = player.getUUID();
        HungerProtection protection = HUNGER_PROTECTIONS.get(id);
        if (protection == null) {
            return;
        }
        if (Config.CONSUME_HUNGER.getAsBoolean() || player.isCreative() || player.isRemoved()) {
            HUNGER_PROTECTIONS.remove(id, protection);
            player.removeEffect(ModEffects.CHAIN_SATURATION);
            return;
        }

        protection.restore();
        if (protection.finishPending()) {
            HUNGER_PROTECTIONS.remove(id, protection);
            player.removeEffect(ModEffects.CHAIN_SATURATION);
        }
    }

    static void setKeyHeld(Player player, boolean held, boolean bypassAeStorage) {
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return;
        }

        debug("key state player={} held={}", serverPlayer.getGameProfile().getName(), held);
        UUID id = serverPlayer.getUUID();
        if (held && bypassAeStorage) {
            AE_STORAGE_BYPASS.add(id);
            ChainJob activeJob = ACTIVE_JOBS.get(id);
            if (activeJob != null) {
                activeJob.drops.bypassAeStorage = true;
            }
            DropBuffer pendingDrops = PENDING_DROPS.get(id);
            if (pendingDrops != null) {
                pendingDrops.bypassAeStorage = true;
            }
        } else {
            AE_STORAGE_BYPASS.remove(id);
        }
        if (held) {
            HELD_KEYS.add(serverPlayer.getUUID());
        } else {
            HELD_KEYS.remove(serverPlayer.getUUID());
            HUNGER_STARTS.remove(serverPlayer.getUUID());

            // ✅ 立即清除进度显示，无需等待下一个 tick
            ChainJob activeJob = ACTIVE_JOBS.get(serverPlayer.getUUID());
            if (activeJob != null && activeJob.dropTarget == 0L) {
                serverPlayer.displayClientMessage(Component.empty(), true);
            }
        }
    }

    static void stopAutomaticBlast(Player player) {
        ChainJob job = ACTIVE_JOBS.get(player.getUUID());
        if (job == null) {
            return;
        }
        // The chain key wheel is also the "panic stop" for blast chains. A
        // region keeps its box on screen and pauses instead, so a stray scroll
        // never destroys the selection.
        if (job.region) {
            // Scrolling during the grace period selects the tool for the retry.
            if (job.toolRetryTicks == 0) {
                job.pauseWithoutBlocker();
            }
        } else if (job.dropTarget > 0L) {
            job.finish();
        }
    }

    /**
     * Starts a region job from the two corners the client selected. Region mode
     * is a fixed box, so the whole volume is walked once instead of searching.
     */
    /**
     * Validates and registers a two-corner selection. Nothing is broken here:
     * the player confirms the (possibly changed) tool with the chain-key chord,
     * which calls {@link #controlRegion}.
     */
    static void selectRegion(ServerPlayer player, BlockPos first, BlockPos second) {
        if (!getMode(player).isRegion() || player.isRemoved() || player.isSpectator()) {
            return;
        }

        ServerLevel level = player.serverLevel();
        BlockPos min = new BlockPos(Math.min(first.getX(), second.getX()),
                Math.min(first.getY(), second.getY()), Math.min(first.getZ(), second.getZ()));
        BlockPos max = new BlockPos(Math.max(first.getX(), second.getX()),
                Math.max(first.getY(), second.getY()), Math.max(first.getZ(), second.getZ()));
        if (!level.isInWorldBounds(min) || !level.isInWorldBounds(max)) {
            player.displayClientMessage(Component.translatable("message.veinminerplus.region_out_of_world"), true);
            return;
        }
        if (!level.mayInteract(player, min) || !level.mayInteract(player, max)) {
            player.displayClientMessage(Component.translatable("message.veinminerplus.region_not_allowed"), true);
            return;
        }

        long volume = ((long) max.getX() - min.getX() + 1)
                * ((long) max.getY() - min.getY() + 1)
                * ((long) max.getZ() - min.getZ() + 1);
        int limit = Config.MAX_BLAST_BLOCKS.getAsInt();
        if (volume > limit || volume > Integer.MAX_VALUE) {
            player.displayClientMessage(Component.translatable("message.veinminerplus.region_too_large",
                    volume, limit), true);
            return;
        }

        ChainJob previous = ACTIVE_JOBS.get(player.getUUID());
        if (previous != null) {
            previous.finish();
        }

        // Only remember the box. The job starts on the next chord press so the
        // player can confirm which tool is in hand first.
        PENDING_REGIONS.put(player.getUUID(), new RegionBox(level, min, max));
        NetworkHandler.sendRegionStatus(player, RegionPhase.CONFIRMED, min, max, null);
    }

    /**
     * Handles a chain-key chord in region mode. Resumes a paused run, or starts
     * the region that {@link #selectRegion} registered.
     */
    static void controlRegion(ServerPlayer player, int action, boolean autoSkip, int targetSlot) {
        controlRegion(player, action, autoSkip, targetSlot, ItemStack.EMPTY);
    }

    static void controlRegion(ServerPlayer player, int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) {
        if (!getMode(player).isRegion()) {
            return;
        }

        if (action == RegionAction.PAUSE) {
            ChainJob running = ACTIVE_JOBS.get(player.getUUID());
            if (running != null && running.region) {
                running.pauseWithoutBlocker();
            }
            return;
        }
        if (action == RegionAction.CLEAR) {
            RegionBox pending = PENDING_REGIONS.remove(player.getUUID());
            ChainJob active = ACTIVE_JOBS.get(player.getUUID());
            if (active != null && active.region) {
                active.finish();
            } else if (pending != null) {
                NetworkHandler.sendRegionStatus(player, RegionPhase.NONE, pending.min(), pending.max(), null);
            }
            return;
        }
        if (action != RegionAction.START) {
            return;
        }

        ChainJob active = ACTIVE_JOBS.get(player.getUUID());
        if (active != null && active.region) {
            if (active.paused) {
                // Keep pausedPos: the next tick retries that block first and
                // skips it if the new tool still cannot break it.
                active.autoSkip = autoSkip;
                active.paused = false;
                NetworkHandler.sendRegionStatus(player, RegionPhase.RUNNING,
                        active.regionMin, active.regionMax, null);
            }
            return;
        }

        RegionBox box = PENDING_REGIONS.get(player.getUUID());
        if (box == null) {
            return;
        }
        if (player.getMainHandItem().isEmpty()) {
            player.displayClientMessage(Component.translatable(
                    "message.veinminerplus.region_tool_required"), true);
            return;
        }
        ItemStack replacement = ItemStack.EMPTY;
        if (getMode(player) == ChainMode.REPLACE) {
            if (targetSlot == Replacement.BACKPACK && Replacement.selectable(savedTarget)) {
                replacement = new Replacement().find(player, savedTarget).copyWithCount(1);
                if (replacement.isEmpty()) {
                    player.displayClientMessage(Component.translatable(
                            "screen.veinminerplus.replace.missing", savedTarget.getHoverName()), true);
                    return;
                }
            } else {
                replacement = Replacement.target(player, targetSlot);
            }
            if (replacement.isEmpty()) {
                player.displayClientMessage(Component.translatable("message.veinminerplus.replace_select"), true);
                return;
            }
        } else if (targetSlot != -1) {
            return;
        }
        startRegionJob(player, box, autoSkip, replacement);
    }

    private static void startRegionJob(ServerPlayer player, RegionBox box, boolean autoSkip, ItemStack replacement) {
        ServerLevel level = player.serverLevel();
        BlockPos min = box.min();
        BlockPos max = box.max();
        PENDING_REGIONS.remove(player.getUUID());
        if (box.level() != level) {
            NetworkHandler.sendRegionStatus(player, RegionPhase.NONE, min, max, null);
            return;
        }

        ChainJob previous = ACTIVE_JOBS.get(player.getUUID());
        if (previous != null) {
            previous.finish();
        }

        DropBuffer drops = new DropBuffer(AE_STORAGE_BYPASS.contains(player.getUUID()));
        PENDING_DROPS.put(player.getUUID(), drops);
        HungerSnapshot hungerBefore = Config.CONSUME_HUNGER.getAsBoolean() || player.isCreative()
                ? null : HungerSnapshot.capture(player);
        if (!Config.CONSUME_HUNGER.getAsBoolean() && !player.isCreative()) {
            HUNGER_PROTECTIONS.put(player.getUUID(), new HungerProtection(player, hungerBefore));
        }
        int toolSlot = player.getInventory().selected;
        // Region eligibility ignores the target block, but the job still reports
        // it in debug output, so use the block at the lower corner.
        Block regionBlock = level.getBlockState(min).getBlock();
        ChainJob job = new ChainJob(level, player, min, regionBlock, Direction.UP, getMode(player), drops,
                toolSlot, min, max);
        job.autoSkip = autoSkip;
        job.replacement = replacement;
        ACTIVE_JOBS.put(player.getUUID(), job);
        showHungerProtectionEffect(player);
        NetworkHandler.sendRegionStatus(player, RegionPhase.RUNNING, min, max, null);
        showProgress(player, 0, drops.itemCount);
    }

    static void setMode(Player player, int ordinal) {
        if (player instanceof ServerPlayer serverPlayer) {
            ChainMode mode = ChainMode.fromOrdinal(ordinal);
            ChainMode previous = getMode(serverPlayer);
            PLAYER_MODES.put(serverPlayer.getUUID(), mode);
            if (mode != previous || !mode.isRegion()) {
                // Leaving region mode drops any selected box and stops a run,
                // otherwise the outline would linger with no way to start it.
                RegionBox pending = PENDING_REGIONS.remove(serverPlayer.getUUID());
                ChainJob job = ACTIVE_JOBS.get(serverPlayer.getUUID());
                if (job != null && job.region) {
                    job.finish();
                } else if (pending != null) {
                    NetworkHandler.sendRegionStatus(serverPlayer, RegionPhase.NONE, pending.min(), pending.max(), null);
                }
            }
            debug("mode state player={} requested={} resolved={}", serverPlayer.getGameProfile().getName(), ordinal, mode);
        }
    }

    private record RegionBox(ServerLevel level, BlockPos min, BlockPos max) {
    }

    static void invalidateChunkScanCache() {
        PERSISTENT_CHUNK_SCAN_CACHE.clear();
    }

    private static boolean isEligible(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state,
            Block targetBlock, ChainMode mode) {
        return isEligible(level, player, pos, state, targetBlock, mode, configuredWhitelist());
    }

    private static boolean isEligible(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state,
            Block targetBlock, ChainMode mode, Set<String> whitelist) {
        return eligibilityFailure(level, player, pos, state, targetBlock, mode, whitelist) == null;
    }

    private static String eligibilityFailure(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state,
            Block targetBlock, ChainMode mode, Set<String> whitelist) {
        return eligibilityFailure(level, player, pos, state, targetBlock, mode, whitelist, false);
    }

    private static String eligibilityFailure(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state,
            Block targetBlock, ChainMode mode, Set<String> whitelist, boolean regionPrechecked) {
        if (!regionPrechecked && Config.isBlockBlacklisted(state)) {
            return "blacklisted";
        }
        // 流体永远不算可挖掘目标，区域模式在计数前自行处理它们。
        if (state.getBlock() instanceof LiquidBlock) {
            return "fluid";
        }
        if (mode == ChainMode.XRAY) {
            return "mode unavailable";
        }
        if (state.isAir()) {
            return "air";
        }
        if (!level.mayInteract(player, pos)) {
            return "mayInteract=false";
        }
        boolean modeMatches = switch (mode) {
            case BLAST_ANY, REGION, REPLACE -> true;
            case BLAST_ORES -> isOre(state);
            case BLAST_LOGS -> state.is(BlockTags.LOGS);
            case BLAST_SAME -> sameTarget(state, targetBlock);
            default -> state.getBlock() == targetBlock;
        };
        // Whitelist entries extend only the all-ores blast mode; they do not
        // replace that mode's original rule.
        boolean matches = modeMatches || (mode == ChainMode.BLAST_ORES && isWhitelisted(state, whitelist));
        if (!matches) {
            return "mode mismatch";
        }
        // Do not reject negative destroy speed here. Some mods, including ATM,
        // use a negative base strength and override the player's destroy
        // progress; the actual game-mode break call is the source of truth.
        boolean container = !regionPrechecked && isContainer(level, pos, state);
        if (mode == ChainMode.USE_BLOCK && !container) {
            return "not container";
        }
        if (container && mode != ChainMode.USE_BLOCK) {
            return "container";
        }
        if (!player.isCreative() && !EventHooks.doPlayerHarvestCheck(player, state, level, pos)) {
            return "harvestCheck=false";
        }
        return null;
    }

    private static Set<String> configuredWhitelist() {
        return getWhitelistMatcher().whitelist;
    }

    private static WhitelistMatcher getWhitelistMatcher() {
        int currentVersion = Config.BLOCK_WHITELIST.get().hashCode();
        WhitelistMatcher current = cachedWhitelistMatcher;
        if (current != null && cachedWhitelistVersion == currentVersion) {
            return current;
        }
        current = new WhitelistMatcher(Config.effectiveWhitelist(Config.BLOCK_WHITELIST.get()));
        cachedWhitelistMatcher = current;
        cachedWhitelistVersion = currentVersion;
        return current;
    }

    private static boolean isWhitelisted(BlockState state, Set<String> whitelist) {
        return getWhitelistMatcher().matches(state);
    }

    private static boolean wildcardMatches(String pattern, String value) {
        int patternIndex = 0;
        int valueIndex = 0;
        int starIndex = -1;
        int retryIndex = 0;
        while (valueIndex < value.length()) {
            if (patternIndex < pattern.length()
                    && pattern.charAt(patternIndex) == value.charAt(valueIndex)) {
                patternIndex++;
                valueIndex++;
            } else if (patternIndex < pattern.length() && pattern.charAt(patternIndex) == '*') {
                starIndex = patternIndex++;
                retryIndex = valueIndex;
            } else if (starIndex >= 0) {
                patternIndex = starIndex + 1;
                valueIndex = ++retryIndex;
            } else {
                return false;
            }
        }
        while (patternIndex < pattern.length() && pattern.charAt(patternIndex) == '*') {
            patternIndex++;
        }
        return patternIndex == pattern.length();
    }

    static ChainMode getMode(Player player) {
        return PLAYER_MODES.getOrDefault(player.getUUID(), configuredDefaultMode());
    }

    private static ChainMode configuredDefaultMode() {
        return ChainMode.fromOrdinal(Config.DEFAULT_MODE.getAsInt());
    }

    private static boolean isContainer(ServerLevel level, BlockPos pos, BlockState state) {
        // Check BlockEntity first (usually fastest)
        if (level.getBlockEntity(pos) instanceof Container) {
            return true;
        }
        // Check capabilities (common for modded containers)
        if (level.getCapability(Capabilities.ItemHandler.BLOCK, pos, null) != null) {
            return true;
        }
        // Check menu provider last (usually slowest)
        return state.getMenuProvider(level, pos) != null;
    }

    private static boolean isOre(BlockState state) {
        Block block = state.getBlock();
        Boolean cached = ORE_CACHE.get(block);
        if (cached != null) {
            return cached;
        }

        boolean result = isOreUncached(state);
        ORE_CACHE.put(block, result);
        return result;
    }

    private static boolean isOreUncached(BlockState state) {
        if (state.is(ORE_BLOCKS) || state.is(COMMON_ORE_BLOCKS)) {
            return true;
        }

        // Some mod packs do not add their ores to the shared ore tags.
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id != null && id.getPath().endsWith(ORE_SUFFIX);
    }

    /**
     * Same-block blast match. Ores that differ only by host stone belong to one
     * deposit, so variants such as uranium_ore and deepslate_uranium_ore chain
     * together instead of stopping at a stone boundary.
     */
    private static boolean sameTarget(BlockState state, Block targetBlock) {
        if (state.getBlock() == targetBlock) {
            return true;
        }
        String targetFamily = oreFamilyKey(targetBlock);
        return targetFamily != null && targetFamily.equals(oreFamilyKey(state.getBlock()));
    }

    /** Ore family of a block, or null when the block is not an ore. */
    private static String oreFamilyKey(Block block) {
        if (block == null) {
            return null;
        }
        String cached = ORE_FAMILY_KEYS.get(block);
        if (cached != null) {
            return cached.isEmpty() ? null : cached;
        }

        String family = computeOreFamilyKey(block);
        ORE_FAMILY_KEYS.put(block, family == null ? "" : family);
        return family;
    }

    private static String computeOreFamilyKey(Block block) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        if (id == null) {
            return null;
        }
        String path = id.getPath();
        if (!path.endsWith(ORE_SUFFIX) || path.length() == ORE_SUFFIX.length()) {
            return null;
        }

        String base = path.substring(0, path.length() - ORE_SUFFIX.length());
        // Check pre-computed suffixes and prefixes
        for (int i = 0; i < ORE_HOST_SUFFIXES.length; i++) {
            String suffix = ORE_HOST_SUFFIXES[i];
            if (base.length() > suffix.length() && base.endsWith(suffix)) {
                base = base.substring(0, base.length() - suffix.length());
                break;
            }
            String prefix = ORE_HOST_PREFIXES[i];
            if (base.length() > prefix.length() && base.startsWith(prefix)) {
                base = base.substring(prefix.length());
                break;
            }
        }
        return base.isEmpty() ? null : id.getNamespace() + ":" + base;
    }

    private static boolean breakOne(ServerLevel level, ServerPlayer player, BlockPos pos, Block targetBlock,
            ChainMode mode, Set<String> whitelist, BlockState state) {
        // processRegionBlock already excludes containers and blacklisted blocks before checking supplies.
        if (eligibilityFailure(level, player, pos, state, targetBlock, mode, whitelist, mode.isRegion()) != null) {
            return false;
        }
        // Use the same server-side entry point as a real player break. This keeps
        // BlockEvent, drops, tool damage, block entities, and client updates in sync.
        boolean consumeHunger = Config.CONSUME_HUNGER.getAsBoolean() && !player.isCreative();
        ChainJob job = ACTIVE_JOBS.get(player.getUUID());
        boolean broken;
        if (job != null) {
            job.collectingDropPos = pos;
        }
        try {
            broken = player.gameMode.destroyBlock(pos);
        } finally {
            if (job != null) {
                job.collectingDropPos = null;
            }
        }
        if (broken && consumeHunger) {
            player.getFoodData().addExhaustion(0.005F);
        }
        if (broken) {
            showHungerProtectionEffect(player);
        }
        return broken;
    }

    private static boolean breakOne(ServerLevel level, ServerPlayer player, BlockPos pos, Block targetBlock,
            ChainMode mode, Set<String> whitelist) {
        BlockState state = level.getBlockState(pos);
        return breakOne(level, player, pos, targetBlock, mode, whitelist, state);
    }

    /**
     * 区域爆破清除水或岩浆。流体不能走 destroyBlock 路径，这里直接置为空气；
     * flag 2 只同步客户端、不触发相邻更新，避免自上而下挖掘时旁边的流体回填。
     */
    private static boolean clearFluid(ServerLevel level, ServerPlayer player, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof LiquidBlock) || !level.mayInteract(player, pos)
                || player.blockActionRestricted(level, pos, player.gameMode.getGameModeForPlayer())) {
            return false;
        }
        if (CommonHooks.fireBlockBreak(level, player.gameMode.getGameModeForPlayer(), player, pos, state).isCanceled()) {
            return false;
        }
        return level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
    }

    private static void showHungerProtectionEffect(ServerPlayer player) {
        if (!Config.CONSUME_HUNGER.getAsBoolean() && !player.isCreative()) {
            player.addEffect(new MobEffectInstance(ModEffects.CHAIN_SATURATION, 40, 255, false, true, true));
        }
    }

    private static BlockState getBlockStateForSearch(ServerLevel level, BlockPos pos) {
        // Force a full chunk read so blast searches can cross the loaded-area boundary.
        level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
        return level.getBlockState(pos);
    }

    private static BlockPos areaOffset(BlockPos start, Direction face, int first, int second) {
        return switch (face.getAxis()) {
            case X -> start.offset(0, first, second);
            case Y -> start.offset(first, 0, second);
            case Z -> start.offset(first, second, 0);
        };
    }

    private static Direction resolveBreakFace(ServerPlayer player, BlockPos target) {
        BreakFace breakFace = LAST_BREAK_FACES.remove(player.getUUID());
        if (breakFace != null && breakFace.pos().equals(target) && breakFace.face() != null) {
            return breakFace.face();
        }

        // BreakEvent does not carry the hit face. Derive a fallback from the
        // player's view instead of defaulting to UP, which makes area chains
        // start below the origin when the click event is unavailable.
        var look = player.getLookAngle();
        return Direction.getNearest(look.x, look.y, look.z).getOpposite();
    }

    private static List<BlockPos> createNormalOffsets() {
        List<BlockPos> offsets = new ArrayList<>(26);
        for (int x = -1; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    if (x != 0 || y != 0 || z != 0) {
                        offsets.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        return Collections.unmodifiableList(offsets);
    }

    private static List<BlockPos> interactionOffsets(Direction face) {
        return NORMAL_OFFSETS;
    }

    private static List<BlockPos> interactionMiningOffsets(ServerLevel level, BlockPos origin, Block targetBlock,
            Direction face) {
        return NORMAL_OFFSETS;
    }

    private static List<BlockPos> blastOffsets(int distance, boolean manhattan) {
        String key = distance + ":" + manhattan;
        return BLAST_OFFSETS.computeIfAbsent(key, ignored -> createBlastOffsets(distance, manhattan));
    }

    private static List<BlockPos> createBlastOffsets(int distance, boolean manhattan) {
        List<BlockPos> offsets = new ArrayList<>();
        for (int x = -distance; x <= distance; x++) {
            for (int y = -distance; y <= distance; y++) {
                for (int z = -distance; z <= distance; z++) {
                    long squaredDistance = (long) x * x + (long) y * y + (long) z * z;
                    int manhattanDistance = Math.abs(x) + Math.abs(y) + Math.abs(z);
                    if ((x != 0 || y != 0 || z != 0)
                            && (manhattan ? manhattanDistance <= distance : squaredDistance <= (long) distance * distance)) {
                        offsets.add(new BlockPos(x, y, z));
                    }
                }
            }
        }
        offsets.sort(Comparator
                .comparingLong((BlockPos pos) -> (long) pos.getX() * pos.getX()
                        + (long) pos.getY() * pos.getY()
                        + (long) pos.getZ() * pos.getZ())
                .thenComparingInt(pos -> Math.abs(pos.getY()))
                .thenComparingInt(pos -> Math.abs(pos.getX()))
                .thenComparingInt(BlockPos::getY)
                .thenComparingInt(BlockPos::getX)
                .thenComparingInt(BlockPos::getZ));
        return Collections.unmodifiableList(offsets);
    }

    /**
     * Chunk offsets for sparse blast searches, ordered from the centre chunk
     * outwards so the closest ore is found first.
     *
     * 性能优化：根据距离类型分别缓存和排序，确保排序与过滤算法一致
     */
    private static List<ChunkOffset> sparseChunkOffsets(int distance, boolean manhattan) {
        int radius = (distance >> 4) + 1;
        String cacheKey = radius + (manhattan ? ":m" : ":s");
        return SPARSE_CHUNK_OFFSETS.computeIfAbsent(cacheKey, k -> createSparseChunkOffsets(radius, manhattan));
    }

    private static List<ChunkOffset> createSparseChunkOffsets(int radius, boolean manhattan) {
        List<ChunkOffset> offsets = new ArrayList<>((2 * radius + 1) * (2 * radius + 1));
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                offsets.add(new ChunkOffset(x, z));
            }
        }

        // 根据距离类型使用相应的排序算法
        if (manhattan) {
            // 曼哈顿距离排序：|x| + |z|
            offsets.sort(Comparator
                    .comparingInt((ChunkOffset offset) -> Math.abs(offset.x()) + Math.abs(offset.z()))
                    .thenComparingInt(offset -> Math.max(Math.abs(offset.x()), Math.abs(offset.z()))));
        } else {
            // 球形距离排序：x² + z²
            offsets.sort(Comparator
                    .comparingInt((ChunkOffset offset) -> offset.x() * offset.x() + offset.z() * offset.z())
                    .thenComparingInt(offset -> Math.max(Math.abs(offset.x()), Math.abs(offset.z()))));
        }

        return Collections.unmodifiableList(offsets);
    }

    private static void showProgress(ServerPlayer player, long count, long itemCount) {
        player.displayClientMessage(Component.translatable("message.veinminerplus.progress", count, itemCount), true);
    }

    /**
     * Tells the player that a same-block blast could not find a matching block.
     * The chain key stays held while digging, so repeated notices for the same
     * block are throttled.
     */
    private static void showChainFailed(ServerPlayer player, Block block) {
        if (block == null) {
            return;
        }
        UUID id = player.getUUID();
        long now = player.serverLevel().getGameTime();
        ChainFailNotice last = CHAIN_FAIL_NOTICES.get(id);
        if (last != null && last.block() == block && now - last.tick() < CHAIN_FAIL_NOTICE_COOLDOWN) {
            return;
        }

        CHAIN_FAIL_NOTICES.put(id, new ChainFailNotice(block, now));
        player.displayClientMessage(Component.translatable("message.veinminerplus.chain_failed",
                block.getName()), true);
    }

    private static void debug(String message, Object... args) {
        if (Config.DEBUG_LOGGING.getAsBoolean()) {
            VeinMinerPlus.LOGGER.info("[chain-debug] " + message, args);
        }
    }

    private static String blockId(Block block) {
        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
        return id == null ? "<unregistered>" : id.toString();
    }

    private record ChainFailNotice(Block block, long tick) {
    }

    private static final class DropBuffer {
        private final List<ItemStack> items = new ArrayList<>();
        private boolean bypassAeStorage;
        private int experience;
        private long itemCount;

        private DropBuffer(boolean bypassAeStorage) {
            this.bypassAeStorage = bypassAeStorage;
        }

        private void add(ItemStack stack) {
            if (stack.isEmpty()) {
                return;
            }

            itemCount += stack.getCount();
            int remaining = stack.getCount();
            for (ItemStack existing : items) {
                if (!ItemStack.isSameItemSameComponents(existing, stack)) {
                    continue;
                }
                int space = existing.getMaxStackSize() - existing.getCount();
                if (space <= 0) {
                    continue;
                }

                int amount = Math.min(space, remaining);
                existing.setCount(existing.getCount() + amount);
                remaining -= amount;
                if (remaining == 0) {
                    return;
                }
            }

            int maxStackSize = stack.getMaxStackSize();
            while (remaining > 0) {
                int amount = Math.min(maxStackSize, remaining);
                items.add(stack.copyWithCount(amount));
                remaining -= amount;
            }
        }

        private boolean isEmpty() {
            return items.isEmpty() && experience <= 0;
        }

        private void addExperience(int amount) {
            experience += amount;
        }

        private void flush(ServerLevel level, ServerPlayer player) {
            if (!level.getGameRules().getBoolean(GameRules.RULE_DOBLOCKDROPS)) {
                clear();
                return;
            }

            double x = player.getX();
            double y = player.getY();
            double z = player.getZ();
            if (!bypassAeStorage) {
                Ae2DropStorage.store(player, items);
            }
            boolean protectFromAeMagnet = bypassAeStorage && Ae2DropStorage.hasMagnet(player);
            for (ItemStack stack : items) {
                if (stack.isEmpty()) {
                    continue;
                }
                ItemEntity item = new ItemEntity(level, x, y, z, stack);
                // WTLib's restock pickup can otherwise bypass the terminal's pickup-to-ME setting.
                item.getPersistentData().putBoolean("veinminerplusBypassAeStorage", true);
                if (protectFromAeMagnet) {
                    item.getPersistentData().putBoolean("PreventRemoteMovement", true);
                }
                item.setDefaultPickUpDelay();
                item.setDeltaMovement(0.0D, 0.0D, 0.0D);
                level.addFreshEntity(item);
            }
            if (experience > 0) {
                ExperienceOrb.award(level, player.position(), experience);
            }
            clear();
        }

        private void clear() {
            items.clear();
            experience = 0;
        }
    }

    private static final class RightClickJob {
        private final ServerLevel level;
        private final ServerPlayer player;
        private final Block targetBlock;
        private final InteractionHand hand;
        private final Direction face;
        private final Item item;
        private final int toolSlot;
        private final List<BlockPos> offsets;
        private final Deque<SearchNode> frontier = new ArrayDeque<>();
        private final Set<BlockPos> examined = new HashSet<>();
        private int attempted = 1;
        private boolean finished;

        RightClickJob(ServerLevel level, ServerPlayer player, BlockPos origin, Block targetBlock,
                InteractionHand hand, Direction face, Item item) {
            this.level = level;
            this.player = player;
            this.targetBlock = targetBlock;
            this.hand = hand;
            this.face = face == null ? Direction.UP : face;
            this.item = item;
            this.toolSlot = player.getInventory().selected;
            this.offsets = interactionOffsets(this.face);
            examined.add(origin);
            frontier.addLast(new SearchNode(origin, 0));
        }

        void tick() {
            if (!isHeldItemUnchanged()
                    || !HELD_KEYS.contains(player.getUUID())
                    || player.isRemoved()
                    || player.isSpectator()
                    || player.serverLevel() != level) {
                finish();
                return;
            }

            int attemptsThisTick = 0;
            int checks = 0;
            int attemptLimit = Config.MAX_NORMAL_BLOCKS_PER_TICK.getAsInt();
            int totalLimit = Config.MAX_NORMAL_BLOCKS.getAsInt();
            while (checks < SEARCH_CHECKS_PER_TICK && attemptsThisTick < attemptLimit
                    && attempted < totalLimit
                    && !frontier.isEmpty()
                    && isHeldItemUnchanged()
                    && HELD_KEYS.contains(player.getUUID())) {
                SearchNode node = frontier.peekFirst();
                if (node.nextOffset() == offsets.size()) {
                    frontier.removeFirst();
                    continue;
                }
                BlockPos offset = offsets.get(node.nextOffset());
                node.advance();
                checks++;
                BlockPos candidate = node.position().offset(offset.getX(), offset.getY(), offset.getZ());
                if (!level.isInWorldBounds(candidate) || !examined.add(candidate)
                        || !level.mayInteract(player, candidate)) {
                    continue;
                }
                BlockState state = level.getBlockState(candidate);
                if (!state.is(targetBlock) || Config.isBlockBlacklisted(state)) {
                    continue;
                }

                frontier.addLast(new SearchNode(candidate, 0));
                attempted++;
                attemptsThisTick++;
                useOn(candidate);
            }

            if (!isHeldItemUnchanged() || !HELD_KEYS.contains(player.getUUID())
                    || frontier.isEmpty() || attempted >= totalLimit) {
                finish();
            }
        }

        private boolean isHeldItemUnchanged() {
            ItemStack stack = player.getItemInHand(hand);
            return !stack.isEmpty()
                    && stack.getItem() == item
                    && (hand != InteractionHand.MAIN_HAND || player.getInventory().selected == toolSlot);
        }

        private void useOn(BlockPos pos) {
            Vec3 hitLocation = Vec3.atCenterOf(pos).add(
                    face.getStepX() * 0.5D, face.getStepY() * 0.5D, face.getStepZ() * 0.5D);
            BlockHitResult hit = new BlockHitResult(hitLocation, face, pos, false);
            UUID id = player.getUUID();
            RIGHT_CLICK_GUARD.add(id);
            try {
                player.gameMode.useItemOn(player, level, player.getItemInHand(hand), hand, hit);
            } finally {
                RIGHT_CLICK_GUARD.remove(id);
            }
        }

        void finish() {
            if (finished) {
                return;
            }
            finished = true;
            ACTIVE_RIGHT_CLICK_JOBS.remove(player.getUUID(), this);
        }
    }

    private enum Attempt { FIRST, AUTO_RETRY, RESUME }

    private static final class ChainJob {
        private static final int DROP_FLUSH_INTERVAL_TICKS = 40;
        private static final int TOOL_RETRY_DELAY_TICKS = 30;
        private int ticksSinceDropFlush;
        private final ServerLevel level;
        private final ServerPlayer player;
        private final BlockPos origin;
        private final Block targetBlock;
        private final Direction face;
        private final ChainMode mode;
        private final int toolSlot;
        private final long dropTarget;
        private BlockPos collectingDropPos;
        private final Set<BlockPos> examined = new HashSet<>();
        private final Deque<SearchNode> frontier = new ArrayDeque<>();
        private final Deque<BlockPos> sparseCenters = new ArrayDeque<>();
        private final PriorityQueue<BlockPos> sparseTargets;
        private final Map<Long, List<BlockPos>> sparseChunkMatches = new HashMap<>();
        private final Map<Long, LevelChunk> loadedChunks = new HashMap<>();
        private List<BlockPos> graphOffsets;
        private List<ChunkOffset> sparseScanOffsets;
        private BlockPos sparseScanCenter;
        private int sparseScanOffset;
        private final int totalLimit;
        private final int areaDepthLimit;
        private final boolean sparseBlast;
        private final boolean blastManhattan;
        private final DropBuffer drops;
        private final Set<String> whitelist;
        private int blastDistance;
        private boolean lowTpsWarned;
        private long brokenCount = 1;
        private boolean sawSameTarget;
        private int sparseChunksScanned;
        private int sparseMatchedPositions;
        private int areaDepth = 1;
        private int areaIndex;
        private final boolean region;
        private final BlockPos regionMin;
        private final BlockPos regionMax;
        private final int regionSizeX;
        private final int regionSizeY;
        private final int regionSizeZ;
        private final int regionVolume;
        private int regionIndex;
        private long regionBudgetNanos;
        private final Replacement materials;
        private ItemStack replacement = ItemStack.EMPTY;
        private boolean placementPending;
        private int toolRetryTicks;
        boolean paused;
        // When true, an unbreakable block is skipped instead of pausing.
        boolean autoSkip;
        private BlockPos pausedPos;
        private final Set<BlockPos> skipped = new HashSet<>();

        private ChainJob(ServerLevel level, ServerPlayer player, BlockPos origin, Block targetBlock,
                Direction face, ChainMode mode, DropBuffer drops, int toolSlot) {
            this(level, player, origin, targetBlock, face, mode, drops, toolSlot, null, null);
        }

        private ChainJob(ServerLevel level, ServerPlayer player, BlockPos origin, Block targetBlock,
                Direction face, ChainMode mode, DropBuffer drops, int toolSlot,
                BlockPos regionMin, BlockPos regionMax) {
            this.level = level;
            this.player = player;
            this.origin = origin;
            this.targetBlock = targetBlock;
            this.face = face;
            this.mode = mode;
            this.drops = drops;
            this.toolSlot = toolSlot;
            this.region = regionMin != null && regionMax != null;
            this.materials = mode == ChainMode.REPLACE ? new Replacement() : null;
            this.regionMin = regionMin;
            this.regionMax = regionMax;
            this.regionSizeX = this.region ? regionMax.getX() - regionMin.getX() + 1 : 0;
            this.regionSizeY = this.region ? regionMax.getY() - regionMin.getY() + 1 : 0;
            this.regionSizeZ = this.region ? regionMax.getZ() - regionMin.getZ() + 1 : 0;
            this.regionVolume = this.region ? regionSizeX * regionSizeY * regionSizeZ : 0;
            this.dropTarget = BlastDropSettings.getTarget(player, mode);
            // Area modes larger than 1x1 include the manually mined block's plane;
            // 1x1 continues behind it because the origin is already broken.
            this.areaDepth = mode.isArea() && mode != ChainMode.AREA_1X1 ? 0 : 1;
            this.whitelist = configuredWhitelist();
            this.totalLimit = mode.isBlast() || this.region
                    ? Config.MAX_BLAST_BLOCKS.getAsInt() : Config.MAX_NORMAL_BLOCKS.getAsInt();
            this.areaDepthLimit = Config.MAX_NORMAL_BLOCKS.getAsInt();
            this.blastDistance = Config.BLAST_SEARCH_DISTANCE.getAsInt();
            this.blastManhattan = Config.BLAST_MANHATTAN.getAsBoolean();
            this.sparseBlast = mode == ChainMode.BLAST_SAME
                    || mode == ChainMode.BLAST_ORES
                    || mode == ChainMode.BLAST_LOGS;
            // Sparse blasts never read graphOffsets, and building them for a wide
            // radius costs millions of positions, so only build what gets used.
            this.graphOffsets = mode == ChainMode.USE_BLOCK
                    ? interactionMiningOffsets(level, origin, targetBlock, face)
                    : mode.isBlast() && !sparseBlast
                            ? blastOffsets(blastDistance, blastManhattan)
                            : NORMAL_OFFSETS;
            this.sparseScanOffsets = sparseChunkOffsets(blastDistance, blastManhattan);
            this.sparseTargets = new PriorityQueue<>(Comparator
                    .comparingLong((BlockPos pos) -> squaredDistance(origin, pos))
                    .thenComparingInt(BlockPos::getY)
                    .thenComparingInt(BlockPos::getX)
                    .thenComparingInt(BlockPos::getZ));

            debug("job start player={} mode={} target={} pos={} distance={} manhattan={} region={} volume={}",
                    player.getGameProfile().getName(), mode, blockId(targetBlock), origin, blastDistance,
                    blastManhattan, this.region, regionVolume);

            examined.add(origin);
            loadedChunks.put(chunkKey(origin), level.getChunk(origin.getX() >> 4, origin.getZ() >> 4));
            if (this.region) {
                // The box owns its whole work list; none of the search paths apply.
                brokenCount = 0;
            } else if (!mode.isArea()) {
                if (sparseBlast) {
                    sparseCenters.addLast(origin);
                } else {
                    frontier.addLast(new SearchNode(origin, 0));
                }
            }
        }

        private void tick() {
            PENDING_DROPS.remove(player.getUUID(), drops);
            if (!canContinue() || !isToolUnchanged()) {
                finish();
                return;
            }
            if (!player.isAlive() || player.isRemoved() || player.isSpectator()
                    || player.serverLevel() != level) {
                finish();
                return;
            }
            // Region jobs never depend on a manually broken origin block.
            if (!region && level.getBlockState(origin).is(targetBlock)) {
                maintainHungerProtection();
                finish();
                return;
            }
            maintainHungerProtection();

            if (mode.isBlast()) {
                adjustBlastRadiusForTps();
            }

            if (region) {
                tickRegion();
            } else if (mode.isArea()) {
                tickArea();
            } else if (sparseBlast) {
                tickSparseBlast();
            } else {
                tickGraph();
            }
            if (ACTIVE_JOBS.get(player.getUUID()) == this) {
                flushDropsPeriodically();
            }
        }

        private void flushDropsPeriodically() {
            if (++ticksSinceDropFlush >= DROP_FLUSH_INTERVAL_TICKS) {
                flushDrops();
            }
        }

        private void flushDrops() {
            // Release ownership before spawning so emitted drops cannot be captured again.
            PENDING_DROPS.remove(player.getUUID(), drops);
            ticksSinceDropFlush = 0;
            if (!drops.isEmpty()) {
                drops.flush(player.serverLevel(), player);
            }
        }

        private boolean isToolUnchanged() {
            return dropTarget > 0L || region || player.getInventory().selected == toolSlot;
        }

        private boolean hasReachedDropTarget() {
            return dropTarget > 0L && drops.itemCount >= dropTarget;
        }

        private boolean canContinue() {
            // A region run is started explicitly, so it does not need the chain
            // key to stay held the way connected and blast chains do.
            return (region || dropTarget > 0L || HELD_KEYS.contains(player.getUUID()))
                    && !hasReachedDropTarget();
        }

        /**
         * Walks the selected box from its top layer down. Every layer is visited
         * left to right so the visible crater forms from the top and the player
         * is not left standing on floating blocks. Only replacement fills air.
         */
        private void tickRegion() {
            // A pause holds the region open until the player presses the chord
            // again; nothing is mined while paused.
            if (paused) {
                return;
            }
            if (pausedPos != null) {
                boolean automatic = toolRetryTicks > 0;
                if (!automatic || --toolRetryTicks == 0) {
                    BlockPos candidate = pausedPos;
                    pausedPos = null;
                    if (processRegionBlock(candidate, automatic ? Attempt.AUTO_RETRY : Attempt.RESUME)) {
                        brokenCount++;
                        showProgress(player, brokenCount, drops.itemCount);
                    }
                }
                return;
            }

            int breaks = 0;
            int breakLimit = mode == ChainMode.REPLACE
                    ? Config.MAX_REPLACE_BLOCKS_PER_TICK.getAsInt() : Config.MAX_REGION_BLOCKS_PER_TICK.getAsInt();
            int checks = 0;
            long checkLimit = Math.max(breakLimit * 8L, 512L);
            long start = System.nanoTime();
            int layerSize = regionSizeX * regionSizeZ;

            while (regionIndex < regionVolume && breaks < breakLimit && checks < checkLimit
                    && (checks == 0 || System.nanoTime() - start < regionBudgetNanos)
                    && hasBlockBudget() && canContinue() && isToolUnchanged()
                    && player.isAlive() && !player.isRemoved() && !player.isSpectator()) {
                int layer = regionIndex / layerSize;
                int withinLayer = regionIndex % layerSize;
                int x = regionMin.getX() + withinLayer % regionSizeX;
                int y = regionMax.getY() - layer;
                int z = regionMin.getZ() + withinLayer / regionSizeX;
                regionIndex++;
                checks++;

                BlockPos candidate = new BlockPos(x, y, z);
                if (processRegionBlock(candidate, Attempt.FIRST)) {
                    brokenCount++;
                    breaks++;
                } else if (paused || toolRetryTicks > 0) {
                    return;
                }
            }

            if (breaks > 0) {
                showProgress(player, brokenCount, drops.itemCount);
            }

            if (regionIndex >= regionVolume || !isToolUnchanged() || !canContinue()
                    || !player.isAlive() || !hasBlockBudget()) {
                finish();
            }
        }

        private boolean processRegionBlock(BlockPos candidate, Attempt attempt) {
            if (!level.isInWorldBounds(candidate) || skipped.contains(candidate)) {
                return false;
            }
            BlockState state = getBlockStateForSearch(level, candidate, loadedChunks);
            boolean fluid = state.getBlock() instanceof LiquidBlock;
            boolean air = state.isAir();
            if (placementPending) {
                // The old block was already harvested. Never mine a second block on resume.
                placementPending = false;
                return (air || fluid) && placeReplacement(candidate);
            }
            if (air && mode == ChainMode.REGION) {
                if (attempt == Attempt.FIRST && (candidate.getX() == regionMin.getX() || (candidate.getX() & 15) == 0)) {
                    skipEmptySection(candidate);
                }
                return false;
            }
            if (Config.isBlockBlacklisted(state)
                    || (!air && isContainer(level, candidate, state))) {
                return false;
            }
            if (mode == ChainMode.REPLACE) {
                if (fluid || Replacement.matches(state, replacement)) {
                    return false;
                }
                if (!player.isCreative() && materials.find(player, replacement).isEmpty()) {
                    pauseReplacement(candidate, "message.veinminerplus.replace_empty");
                    return false;
                }
                if (air) {
                    if (Replacement.canPlace(level, player, candidate, replacement)
                            && materials.place(level, player, candidate, replacement)) {
                        return true;
                    }
                    if (!autoSkip) pause(candidate);
                    return false;
                }
            }
            if (fluid && !Config.CLEAR_FLUIDS.getAsBoolean()) {
                return false;
            }
            boolean changed = fluid ? clearFluid(level, player, candidate)
                    : (mode != ChainMode.REPLACE || Replacement.canPlace(level, player, candidate, replacement))
                            && breakOne(level, player, candidate, null, mode, whitelist, state);
            if (changed) {
                return mode != ChainMode.REPLACE || placeReplacement(candidate);
            }
            if (attempt == Attempt.RESUME) {
                skip(candidate);
            } else if (autoSkip) {
                skipped.add(candidate);
            } else if (fluid || attempt == Attempt.AUTO_RETRY) {
                pause(candidate);
            } else {
                pausedPos = candidate;
                toolRetryTicks = TOOL_RETRY_DELAY_TICKS;
            }
            return false;
        }

        // The cursor already consumed pos. Skip only contiguous cells in this 16³ section,
        // stopping at the first row or layer that could belong to another chunk.
        private void skipEmptySection(BlockPos pos) {
            LevelChunk chunk = loadedChunks.get(chunkKey(pos));
            if (!chunk.getSection(chunk.getSectionIndex(pos.getY())).hasOnlyAir()) return;
            regionIndex += Math.min(regionMax.getX(), pos.getX() | 15) - pos.getX();
            if ((regionMin.getX() >> 4) != (regionMax.getX() >> 4)) return;
            regionIndex += (Math.min(regionMax.getZ(), pos.getZ() | 15) - pos.getZ()) * regionSizeX;
            if ((regionMin.getZ() >> 4) != (regionMax.getZ() >> 4)) return;
            regionIndex += (pos.getY() - Math.max(regionMin.getY(), pos.getY() & ~15)) * regionSizeX * regionSizeZ;
        }

        private boolean placeReplacement(BlockPos pos) {
            if (materials.place(level, player, pos, replacement)) {
                return true;
            }
            placementPending = true;
            pauseReplacement(pos, "message.veinminerplus.replace_failed");
            return false;
        }

        private void pauseReplacement(BlockPos pos, String message) {
            pausedPos = pos;
            pauseWithoutBlocker();
            player.displayClientMessage(Component.translatable(message, replacement.getHoverName()), true);
        }

        private void pause(BlockPos pos) {
            paused = true;
            pausedPos = pos;
            flushDrops();
            NetworkHandler.sendRegionStatus(player, RegionPhase.PAUSED, regionMin, regionMax, pos);
            player.displayClientMessage(Component.translatable(
                    mode == ChainMode.REPLACE ? "message.veinminerplus.replace_paused"
                            : "message.veinminerplus.region_paused", pos.getX(), pos.getY(), pos.getZ()), true);
        }

        /** Pauses without a blocking position, e.g. when the player scrolls. */
        void pauseWithoutBlocker() {
            if (!region || paused) {
                return;
            }
            paused = true;
            toolRetryTicks = 0;
            flushDrops();
            NetworkHandler.sendRegionStatus(player, RegionPhase.PAUSED, regionMin, regionMax, pausedPos);
        }

        private void skip(BlockPos pos) {
            skipped.add(pos);
            player.displayClientMessage(Component.translatable(
                    "message.veinminerplus.region_skipped", pos.getX(), pos.getY(), pos.getZ()), true);
        }

        private boolean hasBlockBudget() {
            return dropTarget > 0L || brokenCount < totalLimit;
        }

        private void tickGraph() {
            int checks = 0;
            int breaks = 0;
            int breakLimit = mode.isBlast() ? Config.MAX_BLAST_BLOCKS_PER_TICK.getAsInt()
                    : mode == ChainMode.NORMAL || mode == ChainMode.USE_BLOCK
                            ? Config.MAX_NORMAL_BLOCKS_PER_TICK.getAsInt()
                    : BLOCK_BREAKS_PER_TICK;
            while (checks < SEARCH_CHECKS_PER_TICK && breaks < breakLimit
                    && !frontier.isEmpty() && hasBlockBudget()
                    && canContinue() && isToolUnchanged() && player.isAlive()) {
                SearchNode node = frontier.removeFirst();
                int centerChecks = 0;
                while (centerChecks < SEARCH_CHECKS_PER_CENTER
                        && checks < SEARCH_CHECKS_PER_TICK
                        && breaks < breakLimit
                        && hasBlockBudget() && canContinue() && isToolUnchanged() && player.isAlive()
                        && node.nextOffset() < graphOffsets.size()) {
                    BlockPos offset = graphOffsets.get(node.nextOffset());
                    node.advance();
                    BlockPos candidate = node.position().offset(offset.getX(), offset.getY(), offset.getZ());
                    checks++;
                    centerChecks++;
                    if (!examined.add(candidate) || !level.isInWorldBounds(candidate)) {
                        continue;
                    }

                    BlockState state = getBlockStateForSearch(level, candidate, loadedChunks);
                    if (mode == ChainMode.BLAST_SAME && sameTarget(state, targetBlock)) {
                        sawSameTarget = true;
                    }
                    if (isEligible(level, player, candidate, state, targetBlock, mode, whitelist)
                            && breakOne(level, player, candidate, targetBlock, mode, whitelist, state)) {
                        brokenCount++;
                        breaks++;
                        frontier.addLast(new SearchNode(candidate, 0));
                    }
                }
                if (node.nextOffset() < graphOffsets.size()) {
                    frontier.addLast(node);
                }
            }

            if (breaks > 0) {
                showProgress(player, brokenCount, drops.itemCount);
            }

            if (!isToolUnchanged() || !canContinue() || !player.isAlive() || frontier.isEmpty()
                    || !hasBlockBudget()) {
                finish();
            }
        }

        private void tickArea() {
            int size = mode.areaSize();
            int planeSize = size * size;
            int breaks = 0;
            // Area modes share the configurable normal per-tick budget instead of a
            // fixed low constant, so they are no longer throttled to 8 blocks per tick.
            int breakLimit = Config.MAX_NORMAL_BLOCKS_PER_TICK.getAsInt();
            UUID playerId = player.getUUID();
            boolean heldKey = HELD_KEYS.contains(playerId);

            while (breaks < breakLimit && areaDepth <= areaDepthLimit
                    && heldKey && isToolUnchanged()) {
                if (areaIndex >= planeSize) {
                    areaDepth++;
                    areaIndex = 0;
                    continue;
                }

                int startOffset = -(size / 2);
                int first = startOffset + areaIndex / size;
                int second = startOffset + areaIndex % size;
                areaIndex++;
                // The hit face points back toward the player. Advance into the block instead.
                BlockPos candidate = areaOffset(origin, face, first, second).relative(face.getOpposite(), areaDepth);
                if (!level.isInWorldBounds(candidate) || !examined.add(candidate)) {
                    continue;
                }

                BlockState state = getBlockStateForSearch(level, candidate, loadedChunks);
                if (isEligible(level, player, candidate, state, targetBlock, mode, whitelist)
                        && breakOne(level, player, candidate, targetBlock, mode, whitelist, state)) {
                    brokenCount++;
                    breaks++;
                }
            }

            if (breaks > 0) {
                showProgress(player, brokenCount, drops.itemCount);
            }

            if (!isToolUnchanged() || !heldKey || areaDepth > areaDepthLimit) {
                finish();
            }
        }

        private void tickSparseBlast() {
            int breaks = 0;
            int breakLimit = Config.MAX_BLAST_BLOCKS_PER_TICK.getAsInt();
            int scanBudget = Config.BLAST_CHUNK_SCANS_PER_TICK.getAsInt();
            // ✅ 修复：先用完扫描预算填充目标队列，避免过早退出
            scanBudget = fillSparseTargets(scanBudget);

            while (breaks < breakLimit && hasBlockBudget() && canContinue()
                    && isToolUnchanged() && player.isAlive() && !sparseTargets.isEmpty()) {
                BlockPos candidate = sparseTargets.poll();
                BlockState state = getBlockStateForSearch(level, candidate, loadedChunks);
                String rejection = eligibilityFailure(level, player, candidate, state, targetBlock, mode, whitelist);
                debug("candidate mode={} target={} pos={} actual={} eligible={} reason={}", mode,
                        blockId(targetBlock), candidate, blockId(state.getBlock()), rejection == null,
                        rejection == null ? "-" : rejection);
                if (rejection == null) {
                    boolean broken = breakOne(level, player, candidate, targetBlock, mode, whitelist, state);
                    debug("candidate break mode={} target={} pos={} broken={}", mode,
                            blockId(targetBlock), candidate, broken);
                    if (broken) {
                        brokenCount++;
                        breaks++;
                        sparseCenters.addLast(candidate);
                    }
                }

                // ✅ 破坏方块后尝试填充更多目标（如果扫描预算还有剩余）
                if (sparseTargets.isEmpty() && scanBudget > 0 && canContinue() && isToolUnchanged()
                        && player.isAlive()) {
                    scanBudget = fillSparseTargets(scanBudget);
                }
            }

            if (breaks > 0) {
                showProgress(player, brokenCount, drops.itemCount);
            }
            if (!isToolUnchanged() || !canContinue() || !player.isAlive()
                    || sparseSearchExhausted()
                    || !hasBlockBudget()) {
                finish();
            }
        }

        /**
         * Searches the nearest chunks first and stops once something is queued, so
         * the chain starts breaking blocks immediately instead of scanning the whole
         * blast radius in one tick.
         */
        private int fillSparseTargets(int budget) {
            while (sparseTargets.isEmpty() && budget > 0) {
                if (sparseScanCenter == null && !beginSparseCenter()) {
                    break;
                }
                if (sparseScanOffset >= sparseScanOffsets.size()) {
                    sparseScanCenter = null;
                    continue;
                }

                ChunkOffset offset = sparseScanOffsets.get(sparseScanOffset++);
                int chunkX = (sparseScanCenter.getX() >> 4) + offset.x();
                int chunkZ = (sparseScanCenter.getZ() >> 4) + offset.z();
                if (outsideSparseScanBox(sparseScanCenter, chunkX, chunkZ)) {
                    continue;
                }
                if (scanSparseChunk(sparseScanCenter, chunkX, chunkZ)) {
                    budget--;
                }
            }
            return budget;
        }

        private boolean beginSparseCenter() {
            BlockPos center = sparseCenters.pollFirst();
            if (center == null) {
                return false;
            }
            sparseScanCenter = center;
            sparseScanOffset = 0;
            return true;
        }

        private boolean outsideSparseScanBox(BlockPos center, int chunkX, int chunkZ) {
            return chunkX < (center.getX() - blastDistance) >> 4
                    || chunkX > (center.getX() + blastDistance) >> 4
                    || chunkZ < (center.getZ() - blastDistance) >> 4
                    || chunkZ > (center.getZ() + blastDistance) >> 4;
        }

        /** Scans one chunk; returns true when that chunk had to be searched for the first time. */
        private boolean scanSparseChunk(BlockPos center, int chunkX, int chunkZ) {
            long key = chunkKey(chunkX, chunkZ);

            // ✅ 优化1：快速区块距离检查（跳过范围外的区块）
            if (!isChunkWithinDistance(center, chunkX, chunkZ, blastDistance, blastManhattan)) {
                return false;
            }

            // ✅ 优化2：检查持久化缓存（第二次及以后的相同区块）
            List<BlockPos> cachedMatches = PERSISTENT_CHUNK_SCAN_CACHE.get(key);
            if (cachedMatches != null) {
                int added = 0;
                int alreadyExamined = 0;
                int outOfRange = 0;
                for (BlockPos pos : cachedMatches) {
                    if (!withinBlastDistance(center, pos, blastDistance, blastManhattan)) {
                        outOfRange++;
                        continue;
                    }
                    if (!examined.add(pos)) {
                        alreadyExamined++;
                        continue;
                    }
                    // ⚠️ 验证缓存的方块是否仍然有效（可能已被破坏）
                    BlockState cachedState = getBlockStateForSearch(level, pos, loadedChunks);
                    if (!matchesSparseState(cachedState)) {
                        debug("stale cache entry mode={} chunk=({}, {}) pos={} expected={} actual={}",
                                mode, chunkX, chunkZ, pos, blockId(targetBlock), blockId(cachedState.getBlock()));
                        continue;
                    }
                    if (mode == ChainMode.BLAST_SAME) {
                        sawSameTarget = true;
                    }
                    sparseTargets.add(pos);
                    added++;
                }
                debug("cache hit mode={} chunk=({}, {}) total={} added={} examined={} outOfRange={}",
                        mode, chunkX, chunkZ, cachedMatches.size(), added, alreadyExamined, outOfRange);
                return false;  // 不是第一次扫描
            }

            // 获取区块，优先使用已加载的区块（不同步生成）
            LevelChunk chunk = loadedChunks.get(key);
            if (chunk == null) {
                chunk = level.getChunk(chunkX, chunkZ);
                loadedChunks.put(key, chunk);
            }

            List<BlockPos> matches = sparseChunkMatches.get(key);
            boolean firstScan = false;
            if (matches == null) {
                matches = new ArrayList<>();
                List<BlockPos> positions = matches;
                chunk.findBlocks(this::matchesSparseState,
                        (pos, state) -> positions.add(pos.immutable()));
                sparseChunkMatches.put(key, matches);
                // ✅ 优化3：保存到持久化缓存（LinkedHashMap 自动管理 LRU）
                PERSISTENT_CHUNK_SCAN_CACHE.put(key, matches);
                firstScan = true;
                sparseChunksScanned++;
                sparseMatchedPositions += matches.size();
                if (!matches.isEmpty()) {
                    debug("chunk matches mode={} target={} chunk=({}, {}) count={}", mode,
                            blockId(targetBlock), chunkX, chunkZ, matches.size());
                }
            }

            for (BlockPos pos : matches) {
                if (withinBlastDistance(center, pos, blastDistance, blastManhattan) && examined.add(pos)) {
                    if (mode == ChainMode.BLAST_SAME) {
                        sawSameTarget = true;
                    }
                    sparseTargets.add(pos);
                }
            }
            return firstScan;
        }

        /**
         * 快速区块距离检查（修复版）
         * 计算区块内最近点到中心的距离，避免误排除包含有效方块的区块
         */
        private boolean isChunkWithinDistance(BlockPos center, int chunkX, int chunkZ,
                                              int distance, boolean manhattan) {
            // 计算区块的世界坐标边界
            int chunkMinX = chunkX << 4;
            int chunkMinZ = chunkZ << 4;
            int chunkMaxX = chunkMinX + 15;
            int chunkMaxZ = chunkMinZ + 15;

            // 找到区块内最接近center的点（clamp到区块边界）
            int closestX = Math.max(chunkMinX, Math.min(center.getX(), chunkMaxX));
            int closestZ = Math.max(chunkMinZ, Math.min(center.getZ(), chunkMaxZ));

            if (manhattan) {
                // 曼哈顿距离：|dx| + |dz|
                int dist = Math.abs(center.getX() - closestX) + Math.abs(center.getZ() - closestZ);
                return dist <= distance;
            } else {
                // 球形距离：sqrt(dx² + dz²)
                int dx = center.getX() - closestX;
                int dz = center.getZ() - closestZ;
                long distSq = (long) dx * dx + (long) dz * dz;
                return distSq <= (long) distance * distance;
            }
        }

        private void adjustBlastRadiusForTps() {
            double tps = currentTps(level);
            if (lowTpsWarned || tps >= Config.BLAST_LOW_TPS_THRESHOLD.getAsInt()) {
                return;
            }

            lowTpsWarned = true;
            if (Config.BLAST_AUTO_REDUCE_RADIUS.getAsBoolean() && blastDistance > 3) {
                int oldDistance = blastDistance;
                blastDistance = Math.max(3, blastDistance / 2);
                if (!sparseBlast) {
                    graphOffsets = blastOffsets(blastDistance, blastManhattan);
                }
                sparseScanOffsets = sparseChunkOffsets(blastDistance, blastManhattan);
                // 性能优化：不清空已找到的目标，只停止扫描新区块
                // sparseTargets.clear();  // 移除这行，避免丢失已找到的方块
                NetworkHandler.sendBlastRadiusReduced(player, tps, oldDistance, blastDistance);
            } else {
                player.displayClientMessage(Component.translatable("message.veinminerplus.blast_radius_too_large",
                        String.format("%.1f", tps), blastDistance), true);
            }
        }

        private boolean matchesSparseState(BlockState state) {
            if (Config.isBlockBlacklisted(state)) {
                return false;
            }
            boolean modeMatches = switch (mode) {
                case BLAST_ANY -> !state.isAir();
                case BLAST_ORES -> isOre(state);
                case BLAST_LOGS -> state.is(BlockTags.LOGS);
                case BLAST_SAME -> sameTarget(state, targetBlock);
                default -> state.is(targetBlock);
            };
            return modeMatches || (mode == ChainMode.BLAST_ORES && isWhitelisted(state, whitelist));
        }

        private void finish() {
            // Only report when the search really saw no matching block nearby. If one
            // was found but could not be broken, "no matching blocks" would be false.
            if (mode == ChainMode.BLAST_SAME && brokenCount <= 1 && !sawSameTarget && searchExhausted()) {
                showChainFailed(player, targetBlock);
            }
            debug("job finish player={} mode={} target={} broken={} sawSame={} chunksScanned={} matchedPositions={} exhausted={}",
                    player.getGameProfile().getName(), mode, blockId(targetBlock), brokenCount, sawSameTarget,
                    sparseChunksScanned, sparseMatchedPositions, searchExhausted());

            if (hasReachedDropTarget()) {
                player.displayClientMessage(Component.translatable("message.veinminerplus.blast_target_reached",
                        drops.itemCount, dropTarget), true);
            } else {
                showProgress(player, brokenCount, drops.itemCount);
            }

            flushDrops();
            ACTIVE_JOBS.remove(player.getUUID(), this);
            if (region) {
                NetworkHandler.sendRegionStatus(player, RegionPhase.NONE, regionMin, regionMax, null);
            }
            HungerProtection protection = HUNGER_PROTECTIONS.get(player.getUUID());
            if (protection != null) {
                protection.requestFinalRestore();
            }
        }

        /** True once the search queues have been drained without work left to do. */
        private boolean searchExhausted() {
            return sparseBlast ? sparseSearchExhausted() : frontier.isEmpty();
        }

        private boolean sparseSearchExhausted() {
            return sparseTargets.isEmpty() && sparseCenters.isEmpty() && sparseScanCenter == null;
        }

        private void maintainHungerProtection() {
            if (!Config.CONSUME_HUNGER.getAsBoolean() && !player.isCreative()) {
                showHungerProtectionEffect(player);
            }
        }

    }

    private static BlockState getBlockStateForSearch(ServerLevel level, BlockPos pos,
            Map<Long, LevelChunk> loadedChunks) {
        int chunkX = pos.getX() >> 4;
        int chunkZ = pos.getZ() >> 4;
        LevelChunk chunk = loadedChunks.computeIfAbsent(chunkKey(chunkX, chunkZ),
                key -> level.getChunk(chunkX, chunkZ));
        return chunk.getBlockState(pos);
    }

    private static long chunkKey(BlockPos pos) {
        return chunkKey(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xffffffffL);
    }

    private static long squaredDistance(BlockPos first, BlockPos second) {
        long dx = (long) first.getX() - second.getX();
        long dy = (long) first.getY() - second.getY();
        long dz = (long) first.getZ() - second.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    private static boolean withinBlastDistance(BlockPos first, BlockPos second, int distance, boolean manhattan) {
        if (manhattan) {
            return Math.abs(first.getX() - second.getX())
                    + Math.abs(first.getY() - second.getY())
                    + Math.abs(first.getZ() - second.getZ()) <= distance;
        }
        return squaredDistance(first, second) <= (long) distance * distance;
    }

    private static double currentTps(ServerLevel level) {
        long nanos = level.getServer().getAverageTickTimeNanos();
        return nanos <= 0L ? 20.0D : Math.min(20.0D, 1_000_000_000.0D / nanos);
    }

    private static final class SearchNode {
        private final BlockPos position;
        private int nextOffset;

        private SearchNode(BlockPos position, int nextOffset) {
            this.position = position;
            this.nextOffset = nextOffset;
        }

        private BlockPos position() {
            return position;
        }

        private int nextOffset() {
            return nextOffset;
        }

        private void advance() {
            nextOffset++;
        }
    }

    private record BreakFace(BlockPos pos, Direction face) {
    }

    private record ChunkOffset(int x, int z) {
    }

    private record HungerStart(BlockPos pos, HungerSnapshot snapshot) {
    }

    private record HungerSnapshot(int foodLevel, float saturation, float exhaustion) {
        private static HungerSnapshot capture(ServerPlayer player) {
            var food = player.getFoodData();
            return new HungerSnapshot(food.getFoodLevel(), food.getSaturationLevel(), food.getExhaustionLevel());
        }

        private void restore(ServerPlayer player) {
            var food = player.getFoodData();
            food.setFoodLevel(foodLevel);
            food.setSaturation(saturation);
            food.setExhaustion(exhaustion);
        }
    }

    private static final class HungerProtection {
        private final ServerPlayer player;
        private final HungerSnapshot snapshot;
        private boolean finalRestorePending;

        private HungerProtection(ServerPlayer player, HungerSnapshot snapshot) {
            this.player = player;
            this.snapshot = snapshot;
        }

        private void restore() {
            snapshot.restore(player);
        }

        private void requestFinalRestore() {
            finalRestorePending = true;
        }

        private boolean finishPending() {
            return finalRestorePending;
        }
    }

    /**
     * Pre-compiled whitelist matcher for efficient block filtering.
     * Separates tags, exact matches, and wildcards to minimize repeated work.
     */
    static final class WhitelistMatcher {
        private final Set<String> whitelist;
        private final List<TagKey<Block>> tagRules;
        private final List<String> exactRules;
        private final List<String> wildcardRules;
        private final Map<Block, Boolean> matchCache = new HashMap<>();

        WhitelistMatcher(Iterable<?> rules) {
            this.whitelist = Collections.unmodifiableSet(new LinkedHashSet<>(
                    Config.effectiveWhitelist(rules)));
            this.tagRules = new ArrayList<>();
            this.exactRules = new ArrayList<>();
            this.wildcardRules = new ArrayList<>();

            for (String rule : whitelist) {
                if (rule.startsWith("#")) {
                    ResourceLocation tagId = ResourceLocation.tryParse(rule.substring(1));
                    if (tagId != null) {
                        tagRules.add(TagKey.create(Registries.BLOCK, tagId));
                    }
                } else if (rule.indexOf('*') >= 0) {
                    wildcardRules.add(rule);
                } else {
                    exactRules.add(rule);
                }
            }
        }

        boolean matches(BlockState state) {
            if (whitelist.isEmpty()) {
                return false;
            }

            // Check cache first
            Block block = state.getBlock();
            Boolean cached = matchCache.get(block);
            if (cached != null) {
                return cached;
            }

            boolean result = matchesUncached(state, block);
            matchCache.put(block, result);
            return result;
        }

        boolean matchesLive(BlockState state) {
            return tagRules.isEmpty() ? matches(state) : matchesUncached(state, state.getBlock());
        }

        private boolean matchesUncached(BlockState state, Block block) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            if (id == null) {
                return false;
            }

            // Check tag rules
            for (TagKey<Block> tag : tagRules) {
                if (state.is(tag)) {
                    return true;
                }
            }

            // Check exact matches
            String fullId = id.toString();
            if (exactRules.contains(fullId)) {
                return true;
            }

            // Check wildcard rules
            String pathId = id.getPath();
            for (String wildcard : wildcardRules) {
                String candidate = wildcard.indexOf(':') >= 0 ? fullId : pathId;
                if (wildcardMatches(wildcard, candidate)) {
                    return true;
                }
            }

            return false;
        }
    }
}
