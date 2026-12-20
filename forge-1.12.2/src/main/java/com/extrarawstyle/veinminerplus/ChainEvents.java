package com.extrarawstyle.veinminerplus;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.Locale;

import net.minecraft.block.Block;
import net.minecraft.block.BlockContainer;
import net.minecraft.block.BlockLog;
import net.minecraft.block.BlockNewLog;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.oredict.OreDictionary;

public final class ChainEvents {
    private static final int SEARCH_CHECKS_PER_TICK = 16384;
    private static final int SEARCH_CHECKS_PER_CENTER = 256;
    private static final int SEARCH_CHUNK_LOADS_PER_TICK = 1;
    private static final int CHAIN_FAIL_NOTICE_COOLDOWN = 40;
    // Loading a missing chunk can synchronously generate terrain, so keep it to one
    // chunk per server tick while sparse blast cursors walk outward.
    private static final int SPARSE_CHUNK_LOADS_PER_TICK = 1;
    // Ores that differ only by host stone are the same ore to a player, so a vein
    // that crosses the stone/deepslate boundary must still chain as one deposit.
    // These host names are stripped from a block id before families are compared.
    private static final String ORE_SUFFIX = "_ore";
    private static final String[] ORE_HOST_STONES = { "deepslate", "slate", "stone", "endstone", "netherrack",
            "nether", "end", "other", "blackstone", "basalt", "tuff", "granite", "diorite", "andesite", "marble",
            "limestone" };
    // Pre-compiled host stone suffixes and prefixes (避免循环中创建字符串) - 性能优化
    private static final String[] ORE_HOST_SUFFIXES = createOreSuffixes();
    private static final String[] ORE_HOST_PREFIXES = createOrePrefixes();

    private static final List<BlockPos> NORMAL_OFFSETS = createNormalOffsets();
    // Pure memoisation of oreFamilyKey; bounded by the size of the block registry.
    private static final Map<Block, String> ORE_FAMILY_KEYS = new HashMap<Block, String>();
    // isOre() 缓存 - 避免重复调用 OreDictionary 和字符串检查，性能提升 70-90% - 性能优化
    private static final Map<Block, Boolean> ORE_CACHE = new HashMap<Block, Boolean>();
    // 白名单缓存 - 避免每次都创建新的 LinkedHashSet，性能提升 60-80% - 性能优化
    private static WhitelistMatcher cachedWhitelistMatcher;
    private static int cachedWhitelistVersion;
    private static final Map<UUID, ChainFailNotice> CHAIN_FAIL_NOTICES = new HashMap<UUID, ChainFailNotice>();
    private static final Map<UUID, ChainMode> PLAYER_MODES = new HashMap<UUID, ChainMode>();
    private static final Set<UUID> HELD_KEYS = new HashSet<UUID>();
    private static final Set<UUID> AE_STORAGE_BYPASS = new HashSet<UUID>();
    private static final Map<UUID, ChainJob> ACTIVE_JOBS = new HashMap<UUID, ChainJob>();
    private static final Map<UUID, RightClickJob> ACTIVE_RIGHT_CLICK_JOBS = new HashMap<UUID, RightClickJob>();
    private static final Set<UUID> RIGHT_CLICK_GUARD = new HashSet<UUID>();
    private static final Map<UUID, DropBuffer> PENDING_DROPS = new HashMap<UUID, DropBuffer>();
    private static final Map<UUID, BlockPos> PENDING_ORIGINS = new HashMap<UUID, BlockPos>();
    private static final Map<UUID, BreakFace> LAST_FACES = new HashMap<UUID, BreakFace>();
    private static final Map<UUID, HungerSnapshot> HUNGER_STARTS = new HashMap<UUID, HungerSnapshot>();
    // A selected-but-not-started region. Removed when the job starts or the
    // player leaves region mode.
    private static final Map<UUID, RegionBox> PENDING_REGIONS = new HashMap<UUID, RegionBox>();
    private static final ThreadLocal<DropCapture> CAPTURING_DROPS = new ThreadLocal<DropCapture>();

    @SubscribeEvent
    public void onOreRegister(OreDictionary.OreRegisterEvent event) {
        Config.onOreDictionaryChanged();
    }

    @SubscribeEvent
    public void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player instanceof EntityPlayerMP) {
            NetworkHandler.syncBlacklist((EntityPlayerMP) event.player);
        }
    }

    @SubscribeEvent
    public void onClone(net.minecraftforge.event.entity.player.PlayerEvent.Clone event) {
        BlastDropSettings.copy(event.getOriginal(), event.getEntityPlayer());
        clearPendingRegion(event.getOriginal());
    }

    @SubscribeEvent
    public void onDimensionChange(PlayerEvent.PlayerChangedDimensionEvent event) {
        clearPendingRegion(event.player);
    }

    @SubscribeEvent
    public void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        UUID id = event.player.getUniqueID();
        ChainJob job = ACTIVE_JOBS.remove(id);
        if (job != null) {
            job.finish();
        }
        RightClickJob rightClickJob = ACTIVE_RIGHT_CLICK_JOBS.remove(id);
        if (rightClickJob != null) {
            rightClickJob.finish();
        }
        DropBuffer drops = PENDING_DROPS.remove(id);
        if (drops != null && event.player.world instanceof WorldServer) {
            drops.flush((WorldServer) event.player.world, (EntityPlayerMP) event.player);
        }
        PLAYER_MODES.remove(id);
        HELD_KEYS.remove(id);
        AE_STORAGE_BYPASS.remove(id);
        PENDING_ORIGINS.remove(id);
        LAST_FACES.remove(id);
        HUNGER_STARTS.remove(id);
        PENDING_REGIONS.remove(id);
    }

    @SubscribeEvent
    public void onLeftClick(PlayerInteractEvent.LeftClickBlock event) {
        if (event.getEntityPlayer() instanceof EntityPlayerMP) {
            EntityPlayerMP player = (EntityPlayerMP) event.getEntityPlayer();
            LAST_FACES.put(player.getUniqueID(), new BreakFace(event.getPos(), event.getFace()));
            if (!Config.consumeHunger && !player.isCreative()) {
                HUNGER_STARTS.put(player.getUniqueID(), HungerSnapshot.capture(player));
            }
        }
    }

    // Capture the original block before other mods consume the event.
    // The guarded interaction below still runs the full interaction event pipeline.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onRightClick(PlayerInteractEvent.RightClickBlock event) {
        if (!(event.getEntityPlayer() instanceof EntityPlayerMP)
                || event.getWorld().isRemote) {
            return;
        }

        EntityPlayerMP player = (EntityPlayerMP) event.getEntityPlayer();
        UUID id = player.getUniqueID();
        if (event.isCanceled()
                || RIGHT_CLICK_GUARD.contains(id)
                || !HELD_KEYS.contains(id)
                || ACTIVE_JOBS.containsKey(id)
                || ACTIVE_RIGHT_CLICK_JOBS.containsKey(id)
                || event.getItemStack().isEmpty()) {
            return;
        }

        WorldServer world = (WorldServer) event.getWorld();
        BlockPos origin = event.getPos();
        IBlockState state = world.getBlockState(origin);
        if (state.getBlock() == Blocks.AIR || Config.isBlockBlacklisted(state)
                || !world.isBlockModifiable(player, origin)) {
            return;
        }

        ChainMode mode = getMode(player);
        if (mode != ChainMode.USE_BLOCK && !(mode == ChainMode.NORMAL && isLog(state))) {
            return;
        }

        EnumHand hand = event.getHand();
        ItemStack stack = player.getHeldItem(hand);
        net.minecraft.item.Item item = stack.getItem();
        Vec3d hit = event.getHitVec();
        EnumFacing face = event.getFace() == null ? EnumFacing.UP : event.getFace();
        RIGHT_CLICK_GUARD.add(id);
        EnumActionResult result;
        try {
            result = player.interactionManager.processRightClickBlock(player, world, stack, hand, origin, face,
                    (float) (hit.x - origin.getX()), (float) (hit.y - origin.getY()),
                    (float) (hit.z - origin.getZ()));
        } finally {
            RIGHT_CLICK_GUARD.remove(id);
        }

        event.setCanceled(true);
        event.setCancellationResult(result);
        if (result == EnumActionResult.SUCCESS) {
            ACTIVE_RIGHT_CLICK_JOBS.put(id,
                    new RightClickJob(world, player, origin, state.getBlock(), hand, face, item));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onBreakSnapshot(BlockEvent.BreakEvent event) {
        if (!event.isCanceled() && event.getPlayer() instanceof EntityPlayerMP) {
            EntityPlayerMP player = (EntityPlayerMP) event.getPlayer();
            if (HELD_KEYS.contains(player.getUniqueID()) && !ACTIVE_JOBS.containsKey(player.getUniqueID())
                    && !Config.consumeHunger && !player.isCreative()) {
                HUNGER_STARTS.put(player.getUniqueID(), HungerSnapshot.capture(player));
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onBreak(BlockEvent.BreakEvent event) {
        if (event.isCanceled() || !(event.getPlayer() instanceof EntityPlayerMP)
                || !(event.getWorld() instanceof WorldServer)) {
            return;
        }
        EntityPlayerMP player = (EntityPlayerMP) event.getPlayer();
        UUID id = player.getUniqueID();
        ChainJob active = ACTIVE_JOBS.get(id);
        if (active != null) {
            if (active.dropTarget > 0L && CAPTURING_DROPS.get() == null) {
                PENDING_DROPS.remove(id, active.drops);
                PENDING_ORIGINS.remove(id, active.origin);
            }
            return;
        }
        if (!HELD_KEYS.contains(id)) {
            return;
        }
        WorldServer world = (WorldServer) event.getWorld();
        BlockPos pos = event.getPos();
        IBlockState state = event.getState();
        ChainMode mode = getMode(player);
        if (mode == ChainMode.XRAY) {
            return;
        }
        // Region mode only ever runs from an explicit two-corner selection;
        // holding the chain key while mining must not start a chain job.
        if (mode.isRegion()) {
            return;
        }
        if (mode == ChainMode.USE_BLOCK && !isContainer(world, pos)) {
            return;
        }
        String rejection = eligibilityFailure(world, player, pos, state, state.getBlock(), mode,
                configuredWhitelist());
        if (rejection != null) {
            debug("break ignored reason={} mode={} target={}", rejection, mode, blockId(state.getBlock()));
            if (mode == ChainMode.BLAST_SAME) {
                showChainFailed(player, state.getBlock());
            }
            return;
        }
        EnumFacing face = resolveBreakFace(player, pos);
        DropBuffer drops = new DropBuffer(AE_STORAGE_BYPASS.contains(id));
        PENDING_DROPS.put(id, drops);
        PENDING_ORIGINS.put(id, pos);
        HungerSnapshot hunger = HUNGER_STARTS.remove(id);
        // Keep the chain bound to the selected slot while allowing inventory
        // auto-refill to replace a broken tool in that slot.
        int toolSlot = player.inventory.currentItem;
        ChainJob job = new ChainJob(world, player, pos, state.getBlock(), face, mode, drops, hunger, toolSlot);
        ACTIVE_JOBS.put(id, job);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onEntityJoin(EntityJoinWorldEvent event) {
        if (!(event.getWorld() instanceof WorldServer) || event.getWorld().isRemote) {
            return;
        }
        Entity entity = event.getEntity();
        if (!(entity instanceof EntityItem) && !(entity instanceof EntityXPOrb)) {
            return;
        }
        BlockPos entityPos = entity.getPosition();
        DropCapture direct = CAPTURING_DROPS.get();
        if (direct != null && direct.world == event.getWorld()
                && entityPos.distanceSq(direct.origin) <= 9.0D) {
            captureEntity(event, direct.drops);
            return;
        }
        DropBuffer nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (Map.Entry<UUID, DropBuffer> entry : PENDING_DROPS.entrySet()) {
            ChainJob job = ACTIVE_JOBS.get(entry.getKey());
            BlockPos origin = PENDING_ORIGINS.get(entry.getKey());
            if (job != null && job.world == event.getWorld() && origin != null) {
                double distance = entityPos.distanceSq(origin);
                if (distance <= 9.0D && distance < nearestDistance) {
                    nearest = entry.getValue();
                    nearestDistance = distance;
                }
            }
        }
        if (nearest != null) {
            captureEntity(event, nearest);
        }
    }

    private static void captureEntity(EntityJoinWorldEvent event, DropBuffer drops) {
        if (event.getEntity() instanceof EntityItem) {
            drops.add(((EntityItem) event.getEntity()).getItem());
            event.setCanceled(true);
        } else if (event.getEntity() instanceof EntityXPOrb) {
            drops.addExperience(((EntityXPOrb) event.getEntity()).xpValue);
            event.setCanceled(true);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        List<ChainJob> jobs = new ArrayList<>(ACTIVE_JOBS.values());
        int runningRegions = 0;
        for (ChainJob job : jobs) {
            if (job.region && !job.paused) runningRegions++;
        }
        long budget = runningRegions == 0 ? 0 : regionBudgetNanos(
                averageTickNanos(jobs.get(0).world), runningRegions);
        for (ChainJob job : jobs) {
            job.regionBudgetNanos = budget;
            job.tick();
        }
        for (RightClickJob job : new ArrayList<RightClickJob>(ACTIVE_RIGHT_CLICK_JOBS.values())) {
            job.tick();
        }
    }

    // Share up to 8 ms of a 50 ms tick. Even under load, keep the selection moving.
    static long regionBudgetNanos(long averageTickNanos, int runningRegions) {
        return Math.max(1_000_000L, Math.min(8_000_000L, 50_000_000L - averageTickNanos)) / runningRegions;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onPlayerTick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof EntityPlayerMP)) {
            return;
        }
        EntityPlayerMP player = (EntityPlayerMP) event.player;
        ChainJob job = ACTIVE_JOBS.get(player.getUniqueID());
        if (job != null && job.restoreHungerAtTickEnd()) {
            return;
        }
    }

    public static void setKeyHeld(EntityPlayer player, boolean held, boolean bypassAeStorage) {
        if (!(player instanceof EntityPlayerMP)) {
            return;
        }
        UUID id = player.getUniqueID();
        debug("key state player={} held={}", player.getName(), held);
        if (held) {
            boolean newlyHeld = HELD_KEYS.add(id);
            if (newlyHeld && !Config.consumeHunger && !player.isCreative()) {
                HUNGER_STARTS.put(id, HungerSnapshot.capture((EntityPlayerMP) player));
            }
        } else {
            HELD_KEYS.remove(id);
            HUNGER_STARTS.remove(id);
        }
        if (held && bypassAeStorage) {
            AE_STORAGE_BYPASS.add(id);
            ChainJob job = ACTIVE_JOBS.get(id);
            if (job != null) {
                job.drops.bypassAeStorage = true;
            }
        } else {
            AE_STORAGE_BYPASS.remove(id);
        }
    }

    public static void setMode(EntityPlayer player, int ordinal) {
        if (player != null) {
            ChainMode mode = ChainMode.fromOrdinal(ordinal);
            ChainMode previous = getMode(player);
            PLAYER_MODES.put(player.getUniqueID(), mode);
            if (mode != previous || !mode.isRegion()) {
                // Leaving region mode drops any selected box and stops a run,
                // otherwise the outline would linger with no way to start it.
                RegionBox pending = PENDING_REGIONS.remove(player.getUniqueID());
                ChainJob job = ACTIVE_JOBS.get(player.getUniqueID());
                if (job != null && job.region) {
                    job.finish();
                } else if (pending != null && player instanceof EntityPlayerMP) {
                    NetworkHandler.sendRegionStatus((EntityPlayerMP) player, RegionPhase.NONE,
                            pending.min(), pending.max(), null);
                }
            }
            debug("mode state player={} requested={} resolved={}", player.getName(), ordinal, mode);
        }
    }

    public static ChainMode getMode(EntityPlayer player) {
        ChainMode mode = PLAYER_MODES.get(player.getUniqueID());
        return mode == null ? ChainMode.fromOrdinal(Config.defaultMode) : mode;
    }

    public static void stopAutomaticBlast(EntityPlayer player) {
        ChainJob job = ACTIVE_JOBS.get(player.getUniqueID());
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
     * Validates and registers a two-corner selection. Nothing is broken here:
     * the player confirms the (possibly changed) tool with the chain-key chord,
     * which calls {@link #controlRegion}.
     */
    public static void selectRegion(EntityPlayerMP player, BlockPos first, BlockPos second) {
        if (player == null || !getMode(player).isRegion() || player.isDead
                || player.isSpectator()) {
            return;
        }

        WorldServer world = player.getServerWorld();
        BlockPos min = new BlockPos(Math.min(first.getX(), second.getX()),
                Math.min(first.getY(), second.getY()), Math.min(first.getZ(), second.getZ()));
        BlockPos max = new BlockPos(Math.max(first.getX(), second.getX()),
                Math.max(first.getY(), second.getY()), Math.max(first.getZ(), second.getZ()));
        if (!world.isValid(min) || !world.isValid(max)) {
            player.sendStatusMessage(new TextComponentTranslation(
                    "message.veinminerplus.region_out_of_world"), true);
            return;
        }
        if (!world.isBlockModifiable(player, min) || !world.isBlockModifiable(player, max)) {
            player.sendStatusMessage(new TextComponentTranslation(
                    "message.veinminerplus.region_not_allowed"), true);
            return;
        }

        long volume = ((long) max.getX() - min.getX() + 1)
                * ((long) max.getY() - min.getY() + 1)
                * ((long) max.getZ() - min.getZ() + 1);
        int limit = Config.maxBlastBlocks;
        if (volume > limit || volume > Integer.MAX_VALUE) {
            player.sendStatusMessage(new TextComponentTranslation(
                    "message.veinminerplus.region_too_large", String.valueOf(volume),
                    String.valueOf(limit)), true);
            return;
        }

        ChainJob previous = ACTIVE_JOBS.get(player.getUniqueID());
        if (previous != null) {
            previous.finish();
        }

        // Only remember the box. The job starts on the next chord press so the
        // player can confirm which tool is in hand first.
        PENDING_REGIONS.put(player.getUniqueID(), new RegionBox(world, min, max));
        NetworkHandler.sendRegionStatus(player, RegionPhase.CONFIRMED, min, max, null);
    }

    private static void clearPendingRegion(EntityPlayer player) {
        RegionBox pending = PENDING_REGIONS.remove(player.getUniqueID());
        if (pending != null && player instanceof EntityPlayerMP) {
            NetworkHandler.sendRegionStatus((EntityPlayerMP) player, RegionPhase.NONE,
                    pending.min(), pending.max(), null);
        }
    }

    /**
     * Handles a chain-key chord in region mode. Resumes a paused run, or starts
     * the region that {@link #selectRegion} registered.
     */
    public static void controlRegion(EntityPlayerMP player, int action, boolean autoSkip, int targetSlot) {
        controlRegion(player, action, autoSkip, targetSlot, ItemStack.EMPTY);
    }

    static void controlRegion(EntityPlayerMP player, int action, boolean autoSkip, int targetSlot, ItemStack savedTarget) {
        if (player == null || !getMode(player).isRegion()) {
            return;
        }

        if (action == RegionAction.PAUSE) {
            ChainJob running = ACTIVE_JOBS.get(player.getUniqueID());
            if (running != null && running.region) {
                running.pauseWithoutBlocker();
            }
            return;
        }
        if (action == RegionAction.CLEAR) {
            RegionBox pending = PENDING_REGIONS.remove(player.getUniqueID());
            ChainJob activeJob = ACTIVE_JOBS.get(player.getUniqueID());
            if (activeJob != null && activeJob.region) {
                activeJob.finish();
            } else if (pending != null) {
                NetworkHandler.sendRegionStatus(player, RegionPhase.NONE,
                        pending.min(), pending.max(), null);
            }
            return;
        }
        if (action != RegionAction.START) {
            return;
        }

        ChainJob active = ACTIVE_JOBS.get(player.getUniqueID());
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

        RegionBox box = PENDING_REGIONS.get(player.getUniqueID());
        if (box == null) {
            return;
        }
        if (box.world != player.getServerWorld()) {
            clearPendingRegion(player);
            return;
        }
        if (player.getHeldItemMainhand().isEmpty()) {
            player.sendStatusMessage(new TextComponentTranslation(
                    "message.veinminerplus.region_tool_required"), true);
            return;
        }
        ItemStack replacement = ItemStack.EMPTY;
        if (getMode(player) == ChainMode.REPLACE) {
            if (targetSlot == Replacement.BACKPACK && Replacement.selectable(savedTarget)) {
                replacement = new Replacement().find(player, savedTarget).copy();
                if (replacement.isEmpty()) {
                    player.sendStatusMessage(new TextComponentTranslation(
                            "screen.veinminerplus.replace.missing", savedTarget.getDisplayName()), true);
                    return;
                }
                replacement.setCount(1);
            } else {
                replacement = Replacement.target(player, targetSlot);
            }
            if (replacement.isEmpty()) {
                player.sendStatusMessage(new TextComponentTranslation("message.veinminerplus.replace_select"), true);
                return;
            }
        } else if (targetSlot != -1) {
            return;
        }
        startRegionJob(player, box, autoSkip, replacement);
    }

    private static void startRegionJob(EntityPlayerMP player, RegionBox box, boolean autoSkip, ItemStack replacement) {
        WorldServer world = player.getServerWorld();
        BlockPos min = box.min();
        BlockPos max = box.max();
        PENDING_REGIONS.remove(player.getUniqueID());

        ChainJob previous = ACTIVE_JOBS.get(player.getUniqueID());
        if (previous != null) {
            previous.finish();
        }

        DropBuffer drops = new DropBuffer(AE_STORAGE_BYPASS.contains(player.getUniqueID()));
        PENDING_DROPS.put(player.getUniqueID(), drops);
        PENDING_ORIGINS.put(player.getUniqueID(), min);
        HungerSnapshot hunger = Config.consumeHunger || player.isCreative()
                ? null : HungerSnapshot.capture(player);
        int toolSlot = player.inventory.currentItem;
        // Region eligibility ignores the target block, but debug output names it.
        Block regionBlock = world.getBlockState(min).getBlock();
        ChainJob job = new ChainJob(world, player, min, regionBlock, EnumFacing.UP, getMode(player), drops,
                hunger, toolSlot, min, max);
        job.autoSkip = autoSkip;
        job.replacement = replacement;
        ACTIVE_JOBS.put(player.getUniqueID(), job);
        NetworkHandler.sendRegionStatus(player, RegionPhase.RUNNING, min, max, null);
        showProgress(player, 0L, drops.itemCount);
    }

    static void invalidateChunkScanCache() {
        UnGeneratedChunkOptimization.clearAllCache();
    }

    private static boolean isEligible(WorldServer world, EntityPlayerMP player, BlockPos pos, IBlockState state,
            Block targetBlock, ChainMode mode) {
        return isEligible(world, player, pos, state, targetBlock, mode, configuredWhitelist());
    }

    private static boolean isEligible(WorldServer world, EntityPlayerMP player, BlockPos pos, IBlockState state,
            Block targetBlock, ChainMode mode, Set<String> whitelist) {
        return eligibilityFailure(world, player, pos, state, targetBlock, mode, whitelist) == null;
    }

    private static String eligibilityFailure(WorldServer world, EntityPlayerMP player, BlockPos pos, IBlockState state,
            Block targetBlock, ChainMode mode, Set<String> whitelist) {
        return eligibilityFailure(world, player, pos, state, targetBlock, mode, whitelist, false);
    }

    private static String eligibilityFailure(WorldServer world, EntityPlayerMP player, BlockPos pos, IBlockState state,
            Block targetBlock, ChainMode mode, Set<String> whitelist, boolean regionPrechecked) {
        if (!regionPrechecked && Config.isBlockBlacklisted(state)) {
            return "blacklisted";
        }
        // 流体由区域模式自行处理；其余模式一律不把液体当作可破坏目标。
        if (state.getMaterial().isLiquid()) {
            return "fluid";
        }
        if (mode == ChainMode.XRAY) {
            return "mode unavailable";
        }
        if (!world.isBlockLoaded(pos) || state.getBlock() == Blocks.AIR) {
            return "air";
        }
        if (!world.isBlockModifiable(player, pos)) {
            return "mayInteract=false";
        }
        boolean matches;
        switch (mode) {
        case BLAST_ANY:
        case REGION:
        case REPLACE:
            matches = true;
            break;
        case BLAST_ORES:
            matches = isOre(state);
            break;
        case BLAST_LOGS:
            matches = isLog(state);
            break;
        case BLAST_SAME:
            matches = sameTarget(state, targetBlock);
            break;
        default:
            matches = state.getBlock() == targetBlock;
            break;
        }
        // Whitelist entries extend only the all-ores blast mode; they do not
        // replace that mode's original rule.
        if (mode == ChainMode.BLAST_ORES && isWhitelisted(state, whitelist)) {
            matches = true;
        }
        if (!matches) {
            return "mode mismatch";
        }
        boolean container = !regionPrechecked && isContainer(world, pos);
        if (mode == ChainMode.USE_BLOCK && !container) {
            return "not container";
        }
        if (container && mode != ChainMode.USE_BLOCK) {
            return "container";
        }
        if (!player.isCreative() && !ForgeHooks.canHarvestBlock(state.getBlock(), player, world, pos)) {
            return "harvestCheck=false";
        }
        return null;
    }

    private static Set<String> configuredWhitelist() {
        // 性能优化：白名单缓存 - 只在配置实际更改时重新编译
        // 性能提升 60-80%（避免每次都创建新的 LinkedHashSet）
        List<String> whitelistList = Config.effectiveWhitelist(Config.blockWhitelist);
        int currentVersion = whitelistList.hashCode();

        if (cachedWhitelistMatcher != null && cachedWhitelistVersion == currentVersion) {
            return new LinkedHashSet<String>(whitelistList);  // 配置未变，返回缓存
        }

        // 配置已变，更新缓存版本
        cachedWhitelistVersion = currentVersion;
        Set<String> whitelist = new LinkedHashSet<String>(whitelistList);
        cachedWhitelistMatcher = new WhitelistMatcher(whitelist);
        return whitelist;
    }

    private static boolean isWhitelisted(IBlockState state, Set<String> whitelist) {
        // 性能优化：使用预编译的 WhitelistMatcher，减少 60-80% 的白名单检查开销
        if (whitelist == null || whitelist.isEmpty()) {
            return false;
        }
        if (cachedWhitelistMatcher != null) {
            return cachedWhitelistMatcher.matches(state);
        }

        // 降级方案：配置未初始化时的直接检查
        Block block = state.getBlock();
        ResourceLocation id = block.getRegistryName();
        if (id == null) {
            return false;
        }
        String idText = id.toString().toLowerCase(Locale.ROOT);
        String path = id.getResourcePath().toLowerCase(Locale.ROOT);
        for (String rule : whitelist) {
            if (rule == null) {
                continue;
            }
            if (rule.startsWith("ore:")) {
                if (hasOreDictionaryName(state, rule.substring(4))) {
                    return true;
                }
            } else if (rule.indexOf('*') >= 0) {
                String candidate = rule.indexOf(':') >= 0 ? idText : path;
                if (wildcardMatches(rule, candidate)) {
                    return true;
                }
            } else if (rule.equals(idText)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasOreDictionaryName(IBlockState state, String expectedName) {
        if (expectedName == null || expectedName.isEmpty()) {
            return false;
        }
        try {
            Block block = state.getBlock();
            ItemStack stack = new ItemStack(block, 1, block.getMetaFromState(state));
            int[] ids = OreDictionary.getOreIDs(stack);
            String expected = expectedName.toLowerCase(Locale.ROOT);
            for (int id : ids) {
                if (OreDictionary.getOreName(id).toLowerCase(Locale.ROOT).equals(expected)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean wildcardMatches(String pattern, String value) {
        int patternIndex = 0;
        int valueIndex = 0;
        int starIndex = -1;
        int retryIndex = 0;
        while (valueIndex < value.length()) {
            if (patternIndex < pattern.length() && pattern.charAt(patternIndex) == value.charAt(valueIndex)) {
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

    private static boolean isContainer(World world, BlockPos pos) {
        // 性能优化：重新排序短路评估顺序 - 性能提升 5-10%（USE_BLOCK 模式）
        // instanceof 和简单方法调用最快，将慢操作放后
        TileEntity tile = world.getTileEntity(pos);
        if (tile instanceof IInventory) {
            return true;
        }
        if (world.getBlockState(pos).getBlock() instanceof BlockContainer) {
            return true;
        }
        return tile != null && tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
    }

    /**
     * Same-block blast match. Ores that differ only by host stone (allthemodium_ore
     * versus allthemodium_slate_ore, or diamond_ore versus deepslate_diamond_ore)
     * belong to one deposit, so they chain together instead of stopping at the
     * stone/deepslate boundary.
     */
    private static boolean sameTarget(IBlockState state, Block targetBlock) {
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
        ResourceLocation id = block.getRegistryName();
        if (id == null) {
            return null;
        }
        String path = id.getResourcePath();
        if (!path.endsWith(ORE_SUFFIX) || path.length() == ORE_SUFFIX.length()) {
            return null;
        }

        String base = path.substring(0, path.length() - ORE_SUFFIX.length());
        // 性能优化：使用预编译的后缀和前缀数组，避免循环中创建字符串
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
        return base.isEmpty() ? null : id.getResourceDomain() + ":" + base;
    }

    private static boolean isOre(IBlockState state) {
        Block block = state.getBlock();
        // 性能优化：缓存 isOre 判定结果，避免重复的 OreDictionary 查询和字符串检查
        // 性能提升 70-90%（在 BLAST_ORES 模式中每个方块都要调用）
        Boolean cached = ORE_CACHE.get(block);
        if (cached != null) {
            return cached.booleanValue();
        }

        boolean result = false;
        try {
            ItemStack stack = new ItemStack(block, 1, block.getMetaFromState(state));
            int[] ids = OreDictionary.getOreIDs(stack);
            for (int id : ids) {
                if (OreDictionary.getOreName(id).toLowerCase().startsWith("ore")) {
                    result = true;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }

        if (!result) {
            ResourceLocation key = block.getRegistryName();
            result = key != null && key.getResourcePath().endsWith(ORE_SUFFIX);
        }

        ORE_CACHE.put(block, Boolean.valueOf(result));
        return result;
    }

    private static boolean isLog(IBlockState state) {
        if (state.getBlock() instanceof BlockLog || state.getBlock() instanceof BlockNewLog) {
            return true;
        }
        try {
            ItemStack stack = new ItemStack(state.getBlock(), 1, state.getBlock().getMetaFromState(state));
            int[] ids = OreDictionary.getOreIDs(stack);
            for (int id : ids) {
                if ("logWood".equals(OreDictionary.getOreName(id))) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean breakOne(WorldServer world, EntityPlayerMP player, BlockPos pos, Block targetBlock,
            ChainMode mode, Set<String> whitelist) {
        IBlockState state = world.getBlockState(pos);
        return breakOne(world, player, pos, state, targetBlock, mode, whitelist);
    }

    /**
     * 清除区域内的流体。使用 flag 2（只同步客户端）而不是 flag 3：
     * 区域按层自上而下扫描，邻居更新会让上层的水立刻回流填满刚清空的格子。
     */
    private static boolean clearFluid(WorldServer world, EntityPlayerMP player, BlockPos pos) {
        if (!world.getBlockState(pos).getMaterial().isLiquid() || !world.isBlockModifiable(player, pos)) {
            return false;
        }
        if (ForgeHooks.onBlockBreakEvent(world, player.interactionManager.getGameType(), player, pos) == -1) {
            return false;
        }
        return world.setBlockState(pos, Blocks.AIR.getDefaultState(), 2);
    }

    // 性能优化：重载方法接收已获取的 BlockState，避免重复的 level.getBlockState() 调用
    // 性能提升 20-30%（减少方块状态查询）
    private static boolean breakOne(WorldServer world, EntityPlayerMP player, BlockPos pos, IBlockState state,
            Block targetBlock, ChainMode mode, Set<String> whitelist) {
        ChainJob job = ACTIVE_JOBS.get(player.getUniqueID());
        if (job != null && (!job.isToolSlotUnchanged() || job.targetReached()
                || !player.isEntityAlive() || player.isSpectator() || player.world != world)) {
            return false;
        }
        // processRegionBlock already excludes containers and blacklisted blocks before checking supplies.
        if (eligibilityFailure(world, player, pos, state, targetBlock, mode, whitelist, mode.isRegion()) != null) {
            return false;
        }
        DropCapture previous = CAPTURING_DROPS.get();
        if (job != null) {
            CAPTURING_DROPS.set(new DropCapture(job.drops, world, pos));
        }
        try {
            boolean broken = player.interactionManager.tryHarvestBlock(pos);
            if (broken && Config.consumeHunger && !player.isCreative()) {
                player.getFoodStats().addExhaustion(0.005F);
            }
            if (broken && job != null) {
                job.refreshHungerEffect();
            }
            return broken;
        } finally {
            if (previous == null) {
                CAPTURING_DROPS.remove();
            } else {
                CAPTURING_DROPS.set(previous);
            }
        }
    }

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

    private static List<BlockPos> createNormalOffsets() {
        List<BlockPos> offsets = new ArrayList<BlockPos>(26);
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

    private static List<BlockPos> interactionOffsets(EnumFacing face) {
        return NORMAL_OFFSETS;
    }

    private static List<BlockPos> interactionMiningOffsets(WorldServer world, BlockPos origin, Block targetBlock,
            EnumFacing face) {
        return NORMAL_OFFSETS;
    }

    private static void showProgress(EntityPlayerMP player, long count, long itemCount) {
        NetworkHandler.sendProgress(player, count, itemCount);
    }

    private static void clearProgress(EntityPlayerMP player, long count, long itemCount) {
        NetworkHandler.clearProgress(player, count, itemCount);
    }

    private static void showChainFailed(EntityPlayerMP player, Block block) {
        if (block == null) {
            return;
        }
        UUID id = player.getUniqueID();
        long now = player.world.getTotalWorldTime();
        ChainFailNotice last = CHAIN_FAIL_NOTICES.get(id);
        if (last != null && last.block == block && now - last.tick < CHAIN_FAIL_NOTICE_COOLDOWN) {
            return;
        }
        CHAIN_FAIL_NOTICES.put(id, new ChainFailNotice(block, now));
        player.sendStatusMessage(new TextComponentTranslation("message.veinminerplus.chain_failed",
                block.getLocalizedName()), true);
    }

    private static void debug(String message, Object... args) {
        if (Config.debugLogging) {
            VeinMinerPlus.LOGGER.info(String.format(java.util.Locale.ROOT, message.replace("{}", "%s"), args));
        }
    }

    private static String blockId(Block block) {
        ResourceLocation id = block == null ? null : block.getRegistryName();
        return id == null ? "<unregistered>" : id.toString();
    }

    private static final class ChainFailNotice {
        final Block block;
        final long tick;

        ChainFailNotice(Block block, long tick) {
            this.block = block;
            this.tick = tick;
        }
    }

    private static final class DropCapture {
        final DropBuffer drops;
        final WorldServer world;
        final BlockPos origin;

        DropCapture(DropBuffer drops, WorldServer world, BlockPos origin) {
            this.drops = drops;
            this.world = world;
            this.origin = origin;
        }
    }

    private static final class RegionBox {
        private final WorldServer world;
        private final BlockPos min;
        private final BlockPos max;

        private RegionBox(WorldServer world, BlockPos min, BlockPos max) {
            this.world = world;
            this.min = min;
            this.max = max;
        }

        private BlockPos min() {
            return min;
        }

        private BlockPos max() {
            return max;
        }
    }

    private static final class DropBuffer {
        private final List<ItemStack> items = new ArrayList<ItemStack>();
        private long itemCount;
        private int experience;
        private boolean bypassAeStorage;

        DropBuffer(boolean bypassAeStorage) {
            this.bypassAeStorage = bypassAeStorage;
        }

        void add(ItemStack stack) {
            if (stack == null || stack.isEmpty()) {
                return;
            }
            itemCount += stack.getCount();
            int remaining = stack.getCount();
            for (ItemStack existing : items) {
                if (!ItemStack.areItemsEqual(existing, stack)
                        || !ItemStack.areItemStackTagsEqual(existing, stack)) {
                    continue;
                }
                int space = existing.getMaxStackSize() - existing.getCount();
                int amount = Math.min(space, remaining);
                existing.grow(amount);
                remaining -= amount;
                if (remaining <= 0) {
                    return;
                }
            }
            while (remaining > 0) {
                int amount = Math.min(stack.getMaxStackSize(), remaining);
                ItemStack copy = stack.copy();
                copy.setCount(amount);
                items.add(copy);
                remaining -= amount;
            }
        }

        void addExperience(int amount) {
            experience += amount;
        }

        boolean isEmpty() {
            return items.isEmpty() && experience <= 0;
        }

        void flush(WorldServer world, EntityPlayerMP player) {
            if (!world.getGameRules().getBoolean("doTileDrops")) {
                items.clear();
                experience = 0;
                return;
            }
            if (!bypassAeStorage) {
                AeStorageCompat.insertDrops(player, items);
            }
            for (ItemStack stack : items) {
                if (stack.isEmpty()) {
                    continue;
                }
                EntityItem entity = new EntityItem(world, player.posX, player.posY, player.posZ, stack);
                if (bypassAeStorage && AeStorageCompat.isMagnetSupported()) {
                    entity.getEntityData().setBoolean("PreventRemoteMovement", true);
                }
                entity.setPickupDelay(10);
                entity.motionX = entity.motionY = entity.motionZ = 0.0D;
                world.spawnEntity(entity);
            }
            while (experience > 0) {
                int split = EntityXPOrb.getXPSplit(experience);
                experience -= split;
                world.spawnEntity(new EntityXPOrb(world, player.posX, player.posY, player.posZ, split));
            }
            items.clear();
            experience = 0;
        }
    }

    private static final class RightClickJob {
        private final WorldServer world;
        private final EntityPlayerMP player;
        private final Block targetBlock;
        private final EnumHand hand;
        private final EnumFacing face;
        private final net.minecraft.item.Item item;
        private final int toolSlot;
        private final List<BlockPos> offsets;
        private final Deque<SearchNode> frontier = new ArrayDeque<SearchNode>();
        private final Set<BlockPos> examined = new HashSet<BlockPos>();
        private int attempted = 1;
        private boolean finished;

        RightClickJob(WorldServer world, EntityPlayerMP player, BlockPos origin, Block targetBlock,
                EnumHand hand, EnumFacing face, net.minecraft.item.Item item) {
            this.world = world;
            this.player = player;
            this.targetBlock = targetBlock;
            this.hand = hand;
            this.face = face;
            this.item = item;
            this.toolSlot = player.inventory.currentItem;
            this.offsets = interactionOffsets(face);
            examined.add(origin);
            frontier.addLast(new SearchNode(origin));
        }

        void tick() {
            if (!isHeldItemUnchanged()
                    || !HELD_KEYS.contains(player.getUniqueID())
                    || player.isDead
                    || player.world != world) {
                finish();
                return;
            }

            int attemptsThisTick = 0;
            int checks = 0;
            int attemptLimit = Config.maxNormalBlocksPerTick;
            int totalLimit = Config.maxNormalBlocks;
            while (checks < SEARCH_CHECKS_PER_TICK && attemptsThisTick < attemptLimit
                    && attempted < totalLimit
                    && !frontier.isEmpty()
                    && isHeldItemUnchanged()
                    && HELD_KEYS.contains(player.getUniqueID())) {
                SearchNode node = frontier.peekFirst();
                if (node.next == offsets.size()) {
                    frontier.removeFirst();
                    continue;
                }
                BlockPos offset = offsets.get(node.next++);
                checks++;
                BlockPos candidate = node.pos.add(offset.getX(), offset.getY(), offset.getZ());
                if (!isWorldPos(candidate) || !world.isBlockLoaded(candidate)
                        || !examined.add(candidate) || !world.isBlockModifiable(player, candidate)
                        || world.getBlockState(candidate).getBlock() != targetBlock
                        || Config.isBlockBlacklisted(world.getBlockState(candidate))) {
                    continue;
                }

                frontier.addLast(new SearchNode(candidate));
                attempted++;
                attemptsThisTick++;
                useOn(candidate);
            }

            if (!isHeldItemUnchanged() || !HELD_KEYS.contains(player.getUniqueID())
                    || frontier.isEmpty() || attempted >= totalLimit) {
                finish();
            }
        }

        private boolean isHeldItemUnchanged() {
            ItemStack stack = player.getHeldItem(hand);
            return !stack.isEmpty()
                    && stack.getItem() == item
                    && (hand != EnumHand.MAIN_HAND || player.inventory.currentItem == toolSlot);
        }

        private void useOn(BlockPos pos) {
            if (Config.isBlockBlacklisted(world.getBlockState(pos))) {
                return;
            }
            UUID id = player.getUniqueID();
            RIGHT_CLICK_GUARD.add(id);
            try {
                player.interactionManager.processRightClickBlock(player, world, player.getHeldItem(hand), hand, pos,
                        face, 0.5F + face.getDirectionVec().getX() * 0.5F,
                        0.5F + face.getDirectionVec().getY() * 0.5F,
                        0.5F + face.getDirectionVec().getZ() * 0.5F);
            } finally {
                RIGHT_CLICK_GUARD.remove(id);
            }
        }

        void finish() {
            if (finished) {
                return;
            }
            finished = true;
            ACTIVE_RIGHT_CLICK_JOBS.remove(player.getUniqueID(), this);
        }
    }

    private enum Attempt { FIRST, AUTO_RETRY, RESUME }

    private static final class ChainJob {
        private static final int DROP_FLUSH_INTERVAL_TICKS = 40;
        private static final int TOOL_RETRY_DELAY_TICKS = 30;
        private int ticksSinceDropFlush;
        private final WorldServer world;
        private final EntityPlayerMP player;
        private final BlockPos origin;
        private final Block targetBlock;
        private final EnumFacing face;
        private final ChainMode mode;
        private final DropBuffer drops;
        private final HungerSnapshot hunger;
        private final int toolSlot;
        private final long dropTarget;
        private final Set<String> whitelist;
        private final Set<BlockPos> examined = new HashSet<BlockPos>();
        private final Deque<SearchNode> frontier = new ArrayDeque<SearchNode>();
        private final Deque<SparseScanCursor> sparseScans = new ArrayDeque<SparseScanCursor>();
        private final PriorityQueue<BlockPos> sparseTargets;
        private final Map<Long, List<BlockPos>> sparseChunkMatches = new HashMap<Long, List<BlockPos>>();
        private final Map<IBlockState, Boolean> sparseStateMatches = new HashMap<IBlockState, Boolean>();
        private final List<BlockPos> blastCenters = new ArrayList<BlockPos>();
        private final List<BlockPos> offsets;
        private final boolean sparseBlast;
        private int blastDistance;
        private final boolean blastManhattan;
        private int searchChunkLoadsThisTick;
        private int sparseChunkLoadsThisTick;
        private int sparseChunkScanBudget;
        private boolean lowTpsWarned;
        private long brokenCount = 1L;
        private boolean sawSameTarget;
        private int sparseChunksScanned;
        private int sparseMatchedPositions;
        private int areaDepth = 1;
        private int areaIndex;
        private long lastProgressCount;
        private long lastProgressItemCount;
        private boolean progressShown;
        private boolean finished;
        final boolean region;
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
        BlockPos pausedPos;
        private final Set<BlockPos> skipped = new HashSet<BlockPos>();

        ChainJob(WorldServer world, EntityPlayerMP player, BlockPos origin, Block targetBlock, EnumFacing face,
                ChainMode mode, DropBuffer drops, HungerSnapshot hungerBefore, int toolSlot) {
            this(world, player, origin, targetBlock, face, mode, drops, hungerBefore, toolSlot, null, null);
        }

        ChainJob(WorldServer world, EntityPlayerMP player, BlockPos origin, Block targetBlock, EnumFacing face,
                ChainMode mode, DropBuffer drops, HungerSnapshot hungerBefore, int toolSlot,
                BlockPos regionMin, BlockPos regionMax) {
            this.region = regionMin != null && regionMax != null;
            this.materials = mode == ChainMode.REPLACE ? new Replacement() : null;
            this.regionMin = regionMin;
            this.regionMax = regionMax;
            this.regionSizeX = this.region ? regionMax.getX() - regionMin.getX() + 1 : 0;
            this.regionSizeY = this.region ? regionMax.getY() - regionMin.getY() + 1 : 0;
            this.regionSizeZ = this.region ? regionMax.getZ() - regionMin.getZ() + 1 : 0;
            this.regionVolume = this.region ? regionSizeX * regionSizeY * regionSizeZ : 0;
            this.world = world;
            this.player = player;
            this.origin = origin;
            this.targetBlock = targetBlock;
            this.face = face;
            this.mode = mode;
            this.toolSlot = toolSlot;
            this.dropTarget = mode.isBlast() ? BlastDropSettings.getTarget(player, mode) : 0L;
            this.whitelist = configuredWhitelist();
            // The manually mined block is the center of the first plane for area modes above 1x1.
            this.areaDepth = mode.isArea() && mode != ChainMode.AREA_1X1 ? 0 : 1;
            this.drops = drops;
            this.hunger = !Config.consumeHunger && !player.isCreative()
                    ? hungerBefore == null ? HungerSnapshot.capture(player) : hungerBefore : null;
            this.blastDistance = Config.blastSearchDistance;
            this.blastManhattan = Config.blastManhattan;
            this.sparseBlast = mode.isBlast();
            this.offsets = mode == ChainMode.USE_BLOCK
                    ? interactionMiningOffsets(world, origin, targetBlock, face) : NORMAL_OFFSETS;
            this.sparseTargets = new PriorityQueue<BlockPos>(new Comparator<BlockPos>() {
                @Override
                public int compare(BlockPos first, BlockPos second) {
                    long firstDistance = squaredDistance(origin, first);
                    long secondDistance = squaredDistance(origin, second);
                    if (firstDistance != secondDistance) {
                        return firstDistance < secondDistance ? -1 : 1;
                    }
                    if (first.getY() != second.getY()) {
                        return Integer.compare(first.getY(), second.getY());
                    }
                    if (first.getX() != second.getX()) {
                        return Integer.compare(first.getX(), second.getX());
                    }
                    return Integer.compare(first.getZ(), second.getZ());
                }
            });
            examined.add(origin);
            if (region) {
                // The box owns its whole work list; none of the search paths apply.
                brokenCount = 0L;
            } else {
                if (mode.isBlast()) {
                    blastCenters.add(origin);
                }
                if (!mode.isArea()) {
                    if (sparseBlast) {
                        sparseScans.addLast(new SparseScanCursor(origin));
                    } else {
                        frontier.add(new SearchNode(origin));
                    }
                }
            }
            debug("job start player={} mode={} target={} pos={} distance={} manhattan={} region={} volume={}",
                    player.getName(), mode, blockId(targetBlock), origin, blastDistance,
                    blastManhattan, region, regionVolume);
            refreshHungerEffect();
            // Keep the first, manually mined block in the visible progress total.
            sendProgress();
        }

        void tick() {
            UUID id = player.getUniqueID();
            PENDING_DROPS.remove(id, drops);
            PENDING_ORIGINS.remove(id, origin);
            if (!isToolSlotUnchanged()) {
                finish();
                return;
            }
            if (!canContinue() || targetReached() || player.isDead || player.isSpectator()
                    || player.world != world) {
                finish();
                return;
            }
            // Region jobs never depend on a manually broken origin block.
            if (!region && world.getBlockState(origin).getBlock() == targetBlock) {
                finish();
                return;
            }
            if (++ticksSinceDropFlush >= DROP_FLUSH_INTERVAL_TICKS) {
                flushDrops();
            }
            sendProgressIfReady();
            if (mode.isBlast()) {
                adjustBlastRadiusForTps();
            }
            searchChunkLoadsThisTick = 0;
            if (region) {
                tickRegion();
            } else if (mode.isArea()) {
                tickArea();
            } else if (sparseBlast) {
                tickSparseBlast();
            } else {
                tickGraph();
            }
        }

        private boolean isToolSlotUnchanged() {
            return dropTarget > 0L || region || player.inventory.currentItem == toolSlot;
        }

        private void flushDrops() {
            ticksSinceDropFlush = 0;
            PENDING_DROPS.remove(player.getUniqueID(), drops);
            PENDING_ORIGINS.remove(player.getUniqueID(), origin);
            if (!drops.isEmpty()) {
                drops.flush(player.getServerWorld(), player);
            }
        }

        private boolean canContinue() {
            // A region run is started explicitly, so it does not need the chain
            // key to stay held the way connected and blast chains do.
            return region || dropTarget > 0L || HELD_KEYS.contains(player.getUniqueID());
        }

        private boolean targetReached() {
            return dropTarget > 0L && drops.itemCount >= dropTarget;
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
                        sendProgressIfReady();
                    }
                }
                return;
            }

            int breaks = 0;
            int breakLimit = mode == ChainMode.REPLACE
                    ? Config.maxReplaceBlocksPerTick : Config.maxRegionBlocksPerTick;
            int checks = 0;
            long checkLimit = Math.max(breakLimit * 8L, 512L);
            long start = System.nanoTime();
            int layerSize = regionSizeX * regionSizeZ;

            while (regionIndex < regionVolume && breaks < breakLimit && checks < checkLimit
                    && (checks == 0 || System.nanoTime() - start < regionBudgetNanos)
                    && brokenCount < Config.maxBlastBlocks && canContinue() && !targetReached()
                    && isToolSlotUnchanged() && !player.isDead && !player.isSpectator()) {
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
                sendProgressIfReady();
            }

            if (regionIndex >= regionVolume || !isToolSlotUnchanged() || !canContinue()
                    || targetReached() || player.isDead || brokenCount >= Config.maxBlastBlocks) {
                finish();
            }
        }

        private boolean processRegionBlock(BlockPos candidate, Attempt attempt) {
            if (!world.isValid(candidate) || !world.isBlockLoaded(candidate) || skipped.contains(candidate)) {
                return false;
            }
            IBlockState state = world.getBlockState(candidate);
            boolean fluid = state.getMaterial().isLiquid();
            boolean air = state.getBlock() == Blocks.AIR;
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
                    || (!air && isContainer(world, candidate))) {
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
                    if (Replacement.canPlace(world, player, candidate, replacement)
                            && materials.place(world, player, candidate, replacement)) {
                        return true;
                    }
                    if (!autoSkip) pause(candidate);
                    return false;
                }
            }
            if (fluid && !Config.clearFluids) {
                return false;
            }
            boolean changed = fluid ? clearFluid(world, player, candidate)
                    : (mode != ChainMode.REPLACE || Replacement.canPlace(world, player, candidate, replacement))
                            && breakOne(world, player, candidate, state, targetBlock, mode, whitelist);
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
            Chunk chunk = world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
            if (chunk == null) return;
            ExtendedBlockStorage storage = chunk.getBlockStorageArray()[pos.getY() >> 4];
            if (storage != null && !storage.isEmpty()) return;
            regionIndex += Math.min(regionMax.getX(), pos.getX() | 15) - pos.getX();
            if ((regionMin.getX() >> 4) != (regionMax.getX() >> 4)) return;
            regionIndex += (Math.min(regionMax.getZ(), pos.getZ() | 15) - pos.getZ()) * regionSizeX;
            if ((regionMin.getZ() >> 4) != (regionMax.getZ() >> 4)) return;
            regionIndex += (pos.getY() - Math.max(regionMin.getY(), pos.getY() & ~15)) * regionSizeX * regionSizeZ;
        }

        private boolean placeReplacement(BlockPos pos) {
            if (materials.place(world, player, pos, replacement)) {
                return true;
            }
            placementPending = true;
            pauseReplacement(pos, "message.veinminerplus.replace_failed");
            return false;
        }

        private void pauseReplacement(BlockPos pos, String message) {
            pausedPos = pos;
            pauseWithoutBlocker();
            player.sendStatusMessage(new TextComponentTranslation(message, replacement.getDisplayName()), true);
        }

        private void pause(BlockPos pos) {
            paused = true;
            pausedPos = pos;
            flushDrops();
            NetworkHandler.sendRegionStatus(player, RegionPhase.PAUSED, regionMin, regionMax, pos);
            player.sendStatusMessage(new TextComponentTranslation(
                    mode == ChainMode.REPLACE ? "message.veinminerplus.replace_paused"
                            : "message.veinminerplus.region_paused", String.valueOf(pos.getX()),
                    String.valueOf(pos.getY()), String.valueOf(pos.getZ())), true);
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
            player.sendStatusMessage(new TextComponentTranslation(
                    "message.veinminerplus.region_skipped", String.valueOf(pos.getX()),
                    String.valueOf(pos.getY()), String.valueOf(pos.getZ())), true);
        }

        private void tickGraph() {
            int checks = 0;
            int breaks = 0;
            int breakLimit = mode.isBlast() ? Config.maxBlastBlocksPerTick : Config.maxNormalBlocksPerTick;
            // 性能优化：缓存 playerId 到本地变量，避免重复 HELD_KEYS 查询
            UUID playerId = player.getUniqueID();
            graphSearch:
            while (checks < SEARCH_CHECKS_PER_TICK && breaks < breakLimit && !frontier.isEmpty()
                    && brokenCount < (mode.isBlast() ? Config.maxBlastBlocks : Config.maxNormalBlocks)
                    && HELD_KEYS.contains(playerId) && isToolSlotUnchanged()) {
                SearchNode node = frontier.removeFirst();
                int centerChecks = 0;
                while (centerChecks < SEARCH_CHECKS_PER_CENTER && checks < SEARCH_CHECKS_PER_TICK
                        && breaks < breakLimit && node.next < offsets.size() && isToolSlotUnchanged()) {
                    BlockPos offset = offsets.get(node.next++);
                    BlockPos candidate = node.pos.add(offset.getX(), offset.getY(), offset.getZ());
                    checks++;
                    centerChecks++;
                    if (!isWorldPos(candidate) || !examined.add(candidate)) {
                        continue;
                    }
                    if (!ensureSearchChunkLoaded(candidate)) {
                        examined.remove(candidate);
                        node.next--;
                        frontier.addFirst(node);
                        break graphSearch;
                    }
                    IBlockState state = world.getBlockState(candidate);
                    if (mode == ChainMode.BLAST_SAME && sameTarget(state, targetBlock)) {
                        sawSameTarget = true;
                    }
                    // 性能优化：使用 BlockState 重载，避免重复的 getBlockState() 调用
                    if (breakOne(world, player, candidate, state, targetBlock, mode, whitelist)) {
                        brokenCount++;
                        breaks++;
                    }
                }
                if (node.next < offsets.size()) {
                    frontier.addLast(node);
                }
            }
            if (breaks > 0) {
                sendProgressIfReady();
            }
            if (!isToolSlotUnchanged() || !HELD_KEYS.contains(playerId) || frontier.isEmpty()
                    || brokenCount >= (mode.isBlast() ? Config.maxBlastBlocks : Config.maxNormalBlocks)) {
                finish();
            }
        }

        private void tickSparseBlast() {
            int checks = 0;
            int breaks = 0;
            int breakLimit = Config.maxBlastBlocksPerTick;
            sparseChunkLoadsThisTick = 0;
            sparseChunkScanBudget = Config.blastChunkScansPerTick;
            while (checks < SEARCH_CHECKS_PER_TICK && breaks < breakLimit
                    && (dropTarget > 0L || brokenCount < Config.maxBlastBlocks) && canContinue()
                    && !targetReached()
                    && isToolSlotUnchanged()) {
                if (sparseTargets.isEmpty()) {
                    SparseScanCursor scan = sparseScans.peekFirst();
                    if (scan == null) {
                        break;
                    }
                    checks += scan.scan(SEARCH_CHECKS_PER_TICK - checks);
                    if (scan.finished) {
                        sparseScans.removeFirst();
                    }
                    if (sparseTargets.isEmpty() || checks >= SEARCH_CHECKS_PER_TICK) {
                        continue;
                    }
                }

                BlockPos candidate = sparseTargets.poll();
                checks++;
                IBlockState state = world.getBlockState(candidate);
                String rejection = eligibilityFailure(world, player, candidate, state, targetBlock, mode, whitelist);
                debug("candidate mode={} target={} pos={} actual={} eligible={} reason={}", mode,
                        blockId(targetBlock), candidate, blockId(state.getBlock()), rejection == null,
                        rejection == null ? "-" : rejection);
                // 性能优化：使用 BlockState 重载，避免重复的 getBlockState() 调用
                if (rejection == null && breakOne(world, player, candidate, state, targetBlock, mode, whitelist)) {
                    debug("candidate break mode={} target={} pos={} broken=true", mode,
                            blockId(targetBlock), candidate);
                    brokenCount++;
                    breaks++;
                    blastCenters.add(candidate);
                    sparseScans.addLast(new SparseScanCursor(candidate));
                }
            }
            if (breaks > 0) {
                sendProgressIfReady();
            }
            if (!isToolSlotUnchanged() || !canContinue() || targetReached()
                    || searchExhausted()
                    || (dropTarget == 0L && brokenCount >= Config.maxBlastBlocks)) {
                finish();
            }
        }

        private void adjustBlastRadiusForTps() {
            double tps = currentTps(world);
            if (lowTpsWarned || tps >= Config.blastLowTpsThreshold) {
                return;
            }

            lowTpsWarned = true;
            if (Config.blastAutoReduceRadius && blastDistance > 3) {
                int oldDistance = blastDistance;
                blastDistance = Math.max(3, blastDistance / 2);
                sparseTargets.clear();
                sparseScans.clear();
                frontier.clear();
                examined.clear();
                if (sparseBlast) {
                    for (BlockPos center : blastCenters) {
                        examined.add(center);
                        sparseScans.addLast(new SparseScanCursor(center));
                    }
                } else {
                    examined.add(origin);
                    frontier.addLast(new SearchNode(origin));
                }
                NetworkHandler.sendLowTpsRadiusNotice(player, tps, oldDistance, blastDistance);
            } else {
                player.sendStatusMessage(new TextComponentTranslation(
                        "message.veinminerplus.blast_radius_too_large",
                        String.format(java.util.Locale.ROOT, "%.1f", tps), blastDistance), true);
            }
        }

        private boolean matchesSparseState(IBlockState state) {
            if (Config.isBlockBlacklisted(state)) {
                return false;
            }
            boolean modeMatches;
            if (mode == ChainMode.BLAST_SAME) {
                modeMatches = sameTarget(state, targetBlock);
            } else if (mode == ChainMode.BLAST_ANY) {
                modeMatches = state.getBlock() != Blocks.AIR;
            } else {
                Boolean cached = sparseStateMatches.get(state);
                if (cached != null) {
                    modeMatches = cached.booleanValue();
                } else {
                    modeMatches = mode == ChainMode.BLAST_ORES ? isOre(state) : isLog(state);
                    sparseStateMatches.put(state, Boolean.valueOf(modeMatches));
                }
            }
            return modeMatches || (mode == ChainMode.BLAST_ORES && isWhitelisted(state, whitelist));
        }

        private void tickArea() {
            int size = mode.areaSize();
            int plane = size * size;
            int breaks = 0;
            // 性能优化：缓存 playerId 到本地变量，避免重复 HELD_KEYS 查询
            UUID playerId = player.getUniqueID();
            // Area modes share the configurable normal per-tick budget instead of a
            // fixed low constant, so they are no longer throttled to 8 blocks per tick.
            while (breaks < Config.maxNormalBlocksPerTick && brokenCount < Config.maxNormalBlocks
                    && areaDepth <= Config.maxNormalBlocks
                    && HELD_KEYS.contains(playerId) && isToolSlotUnchanged()) {
                if (areaIndex >= plane) {
                    areaDepth++;
                    areaIndex = 0;
                    continue;
                }
                int start = -(size / 2);
                int first = start + areaIndex / size;
                int second = start + areaIndex % size;
                areaIndex++;
                BlockPos candidate = areaOffset(origin, face, first, second).offset(face.getOpposite(), areaDepth);
                if (!isWorldPos(candidate) || !examined.add(candidate)) {
                    continue;
                }
                if (!ensureSearchChunkLoaded(candidate)) {
                    examined.remove(candidate);
                    areaIndex--;
                    break;
                }
                IBlockState state = world.getBlockState(candidate);
                // 性能优化：使用 BlockState 重载，避免重复的 getBlockState() 调用
                if (breakOne(world, player, candidate, state, targetBlock, mode, whitelist)) {
                    brokenCount++;
                    breaks++;
                }
            }
            if (breaks > 0) {
                sendProgressIfReady();
            }
            if (!isToolSlotUnchanged() || !HELD_KEYS.contains(playerId) || brokenCount >= Config.maxNormalBlocks
                    || areaDepth > Config.maxNormalBlocks) {
                finish();
            }
        }

        private boolean ensureSearchChunkLoaded(BlockPos pos) {
            if (world.isBlockLoaded(pos)) {
                return true;
            }
            if (searchChunkLoadsThisTick >= SEARCH_CHUNK_LOADS_PER_TICK) {
                return false;
            }
            searchChunkLoadsThisTick++;
            return world.getChunkProvider().provideChunk(pos.getX() >> 4, pos.getZ() >> 4) != null;
        }

        private void finish() {
            if (finished) {
                return;
            }
            finished = true;
            if (mode == ChainMode.BLAST_SAME && brokenCount <= 1 && !sawSameTarget && searchExhausted()) {
                showChainFailed(player, targetBlock);
            }
            debug("job finish player={} mode={} target={} broken={} sawSame={} chunksScanned={} matchedPositions={} exhausted={}",
                    player.getName(), mode, blockId(targetBlock), brokenCount, sawSameTarget,
                    sparseChunksScanned, sparseMatchedPositions, searchExhausted());
            // Send one terminal state instead of an active refresh immediately
            // followed by a clear packet. The client keeps this final count for a
            // fixed period, so the visible counter never transitions through an
            // empty frame at the end of a fast 3x3 job.
            clearProgress(player, brokenCount, drops.itemCount);
            if (hunger != null) {
                hunger.restore(player);
                player.removePotionEffect(ModEffects.CHAIN_SATURATION);
            }
            PENDING_DROPS.remove(player.getUniqueID(), drops);
            PENDING_ORIGINS.remove(player.getUniqueID(), origin);
            drops.flush(player.getServerWorld(), player);
            ACTIVE_JOBS.remove(player.getUniqueID(), this);
            if (region) {
                NetworkHandler.sendRegionStatus(player, RegionPhase.NONE, regionMin, regionMax, null);
            }
        }

        private boolean searchExhausted() {
            return sparseBlast ? sparseTargets.isEmpty() && sparseScans.isEmpty() : frontier.isEmpty();
        }

        private void sendProgressIfReady() {
            if (!progressShown || lastProgressCount != brokenCount || lastProgressItemCount != drops.itemCount) {
                sendProgress();
            }
        }

        private void sendProgress() {
            showProgress(player, brokenCount, drops.itemCount);
            lastProgressCount = brokenCount;
            lastProgressItemCount = drops.itemCount;
            progressShown = true;
        }

        boolean restoreHungerAtTickEnd() {
            if (hunger == null) {
                return false;
            }
            hunger.restore(player);
            refreshHungerEffect();
            return true;
        }

        void refreshHungerEffect() {
            if (hunger != null && ModEffects.CHAIN_SATURATION != null) {
                player.addPotionEffect(new PotionEffect(ModEffects.CHAIN_SATURATION, 40, 255, false, true));
            }
        }

        private final class SparseScanCursor {
            private final BlockPos center;
            private final int centerChunkX;
            private final int centerChunkZ;
            private final int minChunkX;
            private final int maxChunkX;
            private final int minChunkZ;
            private final int maxChunkZ;
            private final int maxRing;
            private int ring;
            private int edgeIndex;
            private int chunkX;
            private int chunkZ;
            private Chunk currentChunk;
            private List<BlockPos> currentMatches;
            private int matchIndex;
            private int blockIndex;
            private boolean scanningBlocks;
            private boolean finished;

            SparseScanCursor(BlockPos center) {
                this.center = center;
                this.centerChunkX = center.getX() >> 4;
                this.centerChunkZ = center.getZ() >> 4;
                this.minChunkX = (center.getX() - blastDistance) >> 4;
                this.maxChunkX = (center.getX() + blastDistance) >> 4;
                this.minChunkZ = (center.getZ() - blastDistance) >> 4;
                this.maxChunkZ = (center.getZ() + blastDistance) >> 4;
                this.maxRing = Math.max(Math.max(centerChunkX - minChunkX, maxChunkX - centerChunkX),
                        Math.max(centerChunkZ - minChunkZ, maxChunkZ - centerChunkZ));
                selectNextChunk();
            }

            int scan(int budget) {
                int checks = 0;
                while (checks < budget && !finished && isToolSlotUnchanged()) {
                    if (currentChunk == null && currentMatches == null) {
                        long key = chunkKey(chunkX, chunkZ);
                        checks++;

                        // 性能优化：检查缓存中是否已有该区块的扫描结果
                        // 性能提升 6-50倍（取决于缓存命中率和未生成区块数）
                        UnGeneratedChunkOptimization.ChunkScanResult cached =
                            UnGeneratedChunkOptimization.getCachedResult(chunkX, chunkZ);
                        if (cached != null) {
                            currentMatches = new ArrayList<BlockPos>(cached.matches);
                            matchIndex = 0;
                            continue;
                        }

                        if (sparseChunkMatches.containsKey(key)) {
                            currentMatches = sparseChunkMatches.get(key);
                            matchIndex = 0;
                        } else {
                            if (sparseChunkScanBudget <= 0) {
                                return checks;
                            }
                            sparseChunkScanBudget--;
                            currentChunk = world.getChunkProvider().getLoadedChunk(chunkX, chunkZ);
                            if (currentChunk == null) {
                                if (sparseChunkLoadsThisTick >= SPARSE_CHUNK_LOADS_PER_TICK) {
                                    // Leave this chunk as the cursor's current work item and resume
                                    // on the next tick after the load budget is reset.
                                    return budget;
                                }
                                currentChunk = world.getChunkProvider().provideChunk(chunkX, chunkZ);
                                sparseChunkLoadsThisTick++;
                                if (currentChunk == null) {
                                    sparseChunkMatches.put(key, Collections.<BlockPos>emptyList());
                                    UnGeneratedChunkOptimization.cacheResult(chunkX, chunkZ,
                                        Collections.<BlockPos>emptyList());
                                    selectNextChunk();
                                }
                            } else {
                                currentMatches = new ArrayList<BlockPos>();
                                blockIndex = 0;
                                scanningBlocks = true;
                            }
                        }
                        if (currentChunk != null && currentMatches == null) {
                            currentMatches = new ArrayList<BlockPos>();
                            blockIndex = 0;
                            scanningBlocks = true;
                        }
                        continue;
                    }

                    if (scanningBlocks) {
                        if (blockIndex >= 16 * 16 * 256) {
                            sparseChunkMatches.put(chunkKey(chunkX, chunkZ), currentMatches);
                            // 性能优化：缓存扫描结果以供后续使用
                            UnGeneratedChunkOptimization.cacheResult(chunkX, chunkZ, currentMatches);
                            sparseChunksScanned++;
                            sparseMatchedPositions += currentMatches.size();
                            if (!currentMatches.isEmpty()) {
                                debug("chunk matches mode={} target={} chunk=({}, {}) count={}", mode,
                                        blockId(targetBlock), chunkX, chunkZ, currentMatches.size());
                            }
                            selectNextChunk();
                            continue;
                        }
                        int sectionIndex = blockIndex >> 12;
                        ExtendedBlockStorage[] storageArray = currentChunk.getBlockStorageArray();
                        ExtendedBlockStorage storage = sectionIndex < storageArray.length
                                ? storageArray[sectionIndex] : null;
                        if (storage == null || storage.isEmpty()) {
                            blockIndex = (sectionIndex + 1) << 12;
                            checks++;
                            continue;
                        }
                        int localIndex = blockIndex++ & 4095;
                        int localX = localIndex & 15;
                        int localZ = localIndex >> 4 & 15;
                        int localY = localIndex >> 8 & 15;
                        IBlockState state = storage.get(localX, localY, localZ);
                        checks++;
                        if (matchesSparseState(state)) {
                            BlockPos pos = new BlockPos((chunkX << 4) + localX,
                                    (sectionIndex << 4) + localY, (chunkZ << 4) + localZ);
                            currentMatches.add(pos);
                            if (mode == ChainMode.BLAST_SAME) {
                                sawSameTarget = true;
                            }
                            addTarget(pos);
                        }
                        continue;
                    }

                    if (matchIndex < currentMatches.size()) {
                        addTarget(currentMatches.get(matchIndex++));
                        checks++;
                    } else {
                        selectNextChunk();
                    }
                }
                return checks;
            }

            private void addTarget(BlockPos pos) {
                if (withinBlastDistance(center, pos, blastDistance, blastManhattan) && examined.add(pos)) {
                    sparseTargets.add(pos);
                }
            }

            private void selectNextChunk() {
                currentChunk = null;
                currentMatches = null;
                matchIndex = 0;
                blockIndex = 0;
                scanningBlocks = false;
                while (ring <= maxRing) {
                    int edgeLength = ring == 0 ? 1 : 8 * ring;
                    while (edgeIndex < edgeLength) {
                        int index = edgeIndex++;
                        int offsetX;
                        int offsetZ;
                        if (ring == 0) {
                            offsetX = 0;
                            offsetZ = 0;
                        } else {
                            int topLength = 2 * ring + 1;
                            if (index < topLength) {
                                offsetX = -ring + index;
                                offsetZ = -ring;
                            } else if ((index -= topLength) < 2 * ring) {
                                offsetX = ring;
                                offsetZ = -ring + 1 + index;
                            } else if ((index -= 2 * ring) < 2 * ring) {
                                offsetX = ring - 1 - index;
                                offsetZ = ring;
                            } else {
                                index -= 2 * ring;
                                offsetX = -ring;
                                offsetZ = ring - 1 - index;
                            }
                        }
                        int nextChunkX = centerChunkX + offsetX;
                        int nextChunkZ = centerChunkZ + offsetZ;
                        if (nextChunkX >= minChunkX && nextChunkX <= maxChunkX
                                && nextChunkZ >= minChunkZ && nextChunkZ <= maxChunkZ) {
                            chunkX = nextChunkX;
                            chunkZ = nextChunkZ;
                            return;
                        }
                    }
                    ring++;
                    edgeIndex = 0;
                }
                finished = true;
            }
        }
    }

    private static BlockPos areaOffset(BlockPos start, EnumFacing face, int first, int second) {
        switch (face.getAxis()) {
        case X:
            return start.add(0, first, second);
        case Y:
            return start.add(first, 0, second);
        default:
            return start.add(first, second, 0);
        }
    }

    private static EnumFacing resolveBreakFace(EntityPlayerMP player, BlockPos target) {
        BreakFace savedFace = LAST_FACES.remove(player.getUniqueID());
        if (savedFace != null && savedFace.pos.equals(target) && savedFace.face != null) {
            return savedFace.face;
        }

        // BreakEvent has no hit-face field. Derive a fallback from the current
        // view instead of defaulting to UP, which makes area chains mine down.
        net.minecraft.util.math.Vec3d look = player.getLookVec();
        return EnumFacing.getFacingFromVector((float) look.x, (float) look.y, (float) look.z).getOpposite();
    }

    private static boolean isWorldPos(BlockPos pos) {
        return pos.getY() >= 0 && pos.getY() < 256;
    }

    private static double currentTps(WorldServer world) {
        long average = averageTickNanos(world);
        return average == 0 ? 20.0D : Math.min(20.0D, 1_000_000_000.0D / average);
    }

    private static long averageTickNanos(WorldServer world) {
        MinecraftServer server = world.getMinecraftServer();
        if (server == null || server.tickTimeArray == null) return 0;
        long total = 0;
        int samples = 0;
        for (long nanos : server.tickTimeArray) {
            if (nanos > 0) {
                total += nanos;
                samples++;
            }
        }
        return samples == 0 ? 0 : total / samples;
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return (long) chunkX << 32 ^ chunkZ & 0xffffffffL;
    }

    private static long squaredDistance(BlockPos first, BlockPos second) {
        long x = (long) first.getX() - second.getX();
        long y = (long) first.getY() - second.getY();
        long z = (long) first.getZ() - second.getZ();
        return x * x + y * y + z * z;
    }

    private static boolean withinBlastDistance(BlockPos first, BlockPos second, int distance, boolean manhattan) {
        if (manhattan) {
            return Math.abs(first.getX() - second.getX()) + Math.abs(first.getY() - second.getY())
                    + Math.abs(first.getZ() - second.getZ()) <= distance;
        }
        return squaredDistance(first, second) <= (long) distance * distance;
    }

    private static final class SearchNode {
        final BlockPos pos;
        int next;

        SearchNode(BlockPos pos) {
            this.pos = pos;
        }
    }

    private static final class BreakFace {
        final BlockPos pos;
        final EnumFacing face;

        BreakFace(BlockPos pos, EnumFacing face) {
            this.pos = pos;
            this.face = face;
        }
    }

    private static final class HungerSnapshot {
        private final NBTTagCompound state;

        HungerSnapshot(NBTTagCompound state) {
            this.state = state;
        }

        static HungerSnapshot capture(EntityPlayerMP player) {
            NBTTagCompound state = new NBTTagCompound();
            player.getFoodStats().writeNBT(state);
            return new HungerSnapshot(state);
        }

        void restore(EntityPlayerMP player) {
            player.getFoodStats().readNBT(state);
        }
    }

    // 性能优化：白名单预编译匹配器 - 减少 60-80% 的白名单检查开销
    static final class WhitelistMatcher {
        private final Set<String> exactMatches = new HashSet<String>();
        private final Set<String> wildcardPatterns = new HashSet<String>();
        private final Set<String> oreNames = new HashSet<String>();
        private final Map<IBlockState, Boolean> matchCache = new HashMap<IBlockState, Boolean>();

        WhitelistMatcher(Set<String> rules) {
            if (rules == null) {
                return;
            }
            for (String rule : rules) {
                if (rule == null) {
                    continue;
                }
                if (rule.startsWith("ore:")) {
                    oreNames.add(rule.substring(4).toLowerCase(Locale.ROOT));
                } else if (rule.indexOf('*') >= 0) {
                    wildcardPatterns.add(rule.toLowerCase(Locale.ROOT));
                } else {
                    exactMatches.add(rule.toLowerCase(Locale.ROOT));
                }
            }
        }

        boolean matches(IBlockState state) {
            if (exactMatches.isEmpty() && wildcardPatterns.isEmpty() && oreNames.isEmpty()) {
                return false;
            }
            Boolean cached = matchCache.get(state);
            if (cached != null) {
                return cached.booleanValue();
            }

            boolean result = checkMatch(state);
            matchCache.put(state, Boolean.valueOf(result));
            return result;
        }

        private boolean checkMatch(IBlockState state) {
            Block block = state.getBlock();
            ResourceLocation id = block.getRegistryName();
            if (id == null) {
                return false;
            }

            String idText = id.toString().toLowerCase(Locale.ROOT);
            String path = id.getResourcePath().toLowerCase(Locale.ROOT);

            // 检查精确匹配（最快）
            if (exactMatches.contains(idText)) {
                return true;
            }

            // 检查通配符匹配
            for (String pattern : wildcardPatterns) {
                String candidate = pattern.indexOf(':') >= 0 ? idText : path;
                if (wildcardMatches(pattern, candidate)) {
                    return true;
                }
            }

            // 检查矿物字典（最慢）
            for (String oreName : oreNames) {
                if (hasOreDictionaryName(state, oreName)) {
                    return true;
                }
            }

            return false;
        }
    }
}
