package com.extrarawstyle.veinminerplus;

import java.io.File;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.block.Block;
import net.minecraft.block.BlockContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.client.settings.KeyConflictContext;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.oredict.OreDictionary;

@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(modid = VeinMinerPlus.MODID, value = Side.CLIENT)
public final class VeinMinerPlusClient {
    static final KeyBinding CHAIN_KEY = new KeyBinding("key.veinminerplus.chain", Keyboard.KEY_GRAVE,
            "key.categories.veinminerplus");
    static final KeyBinding AE_STORAGE_BYPASS_KEY = new KeyBinding("key.veinminerplus.bypass_ae_storage",
            Keyboard.KEY_LSHIFT, "key.categories.veinminerplus");
    static final KeyBinding COPY_BLOCK_ID_KEY = new KeyBinding("key.veinminerplus.copy_block_id",
            Keyboard.KEY_NONE, "key.categories.veinminerplus");
    static final KeyBinding COPY_ORE_TAGS_KEY = new KeyBinding("key.veinminerplus.copy_ore_tags",
            Keyboard.KEY_NONE, "key.categories.veinminerplus");
    private static final KeyBinding GAMMA_OVERRIDE_KEY = new KeyBinding("key.veinminerplus.gamma_override",
            KeyConflictContext.IN_GAME, Keyboard.KEY_NONE, "key.categories.veinminerplus");
    static final KeyBinding WHITELIST_SELECT_KEY = new KeyBinding("key.veinminerplus.whitelist_select",
            Keyboard.KEY_RETURN, "key.categories.veinminerplus");
    static final KeyBinding XRAY_KEY = new KeyBinding("key.veinminerplus.xray", Keyboard.KEY_APOSTROPHE,
            "key.categories.veinminerplus");
    static final KeyBinding REGION_MENU_KEY = new KeyBinding("key.veinminerplus.region_menu", Keyboard.KEY_R,
            "key.categories.veinminerplus");
    static ChainMode clientMode = ChainMode.NORMAL;
    private static int clientNormalLimit = Config.DEFAULT_MAX_NORMAL_BLOCKS;
    private static World regionWorld;
    private static World estimatedWorld;
    private static BlockPos estimatedOrigin;
    private static Block estimatedBlock;
    private static int estimatedCount;
    private static int estimatedInteractionCount;
    private static boolean estimatedContainer;
    private static EnumFacing.Axis estimatedFaceAxis;
    private static final int FINAL_PROGRESS_DISPLAY_TICKS = 20;
    private static final int LOW_TPS_NOTICE_DISPLAY_TICKS = 200;
    private static boolean keyStateSent;
    private static boolean bypassAeStorageSent;
    private static boolean blastTargetChordHeld;
    private static boolean regionPickChordHeld;
    private static boolean blastTargetKeySuppressed;
    private static ChainMode pendingBlastTargetMode;
    private static boolean registered;
    static ClientConfig clientConfig;
    private static DynamicTexture fullBrightLightmap;
    private static ResourceLocation lightmapLocation;
    private static ITextureObject normalLightmap;
    private static VeinMinerConfigScreen whitelistSelectionScreen;
    private static VeinMinerConfigScreen pendingWhitelistSelectionReturn;
    private static boolean whitelistSelectionActive;
    private static boolean blacklistSelection;
    private static long chainProgressCount;
    private static long chainProgressItemCount;
    private static boolean chainProgressVisible;
    private static int chainProgressHideTicks;
    private static long lastProgressSequence = -1L;
    private static NetworkHandler.LowTpsRadiusMessage lowTpsRadiusNotice;
    private static int lowTpsRadiusNoticeTicks;

    private VeinMinerPlusClient() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            Minecraft minecraft = Minecraft.getMinecraft();
            if (minecraft.world != regionWorld) {
                RegionClientState.clear();
                regionWorld = minecraft.world;
            }
            if (minecraft.player == null || minecraft.world == null) {
                clearChainProgress();
                lowTpsRadiusNotice = null;
                lowTpsRadiusNoticeTicks = 0;
                lastProgressSequence = -1;
                keyStateSent = false;
                bypassAeStorageSent = false;
                blastTargetChordHeld = false;
                regionPickChordHeld = false;
                blastTargetKeySuppressed = false;
                pendingBlastTargetMode = null;
                whitelistSelectionScreen = null;
                pendingWhitelistSelectionReturn = null;
                whitelistSelectionActive = false;
                blacklistSelection = false;
                Config.resetClientBlacklist();
                RegionClientState.clear();
                estimatedWorld = null;
                estimatedOrigin = null;
                estimatedBlock = null;
                estimatedCount = 0;
                estimatedInteractionCount = 0;
                estimatedContainer = false;
                estimatedFaceAxis = null;
                return;
            }
            if (clientConfig == null) {
                clientConfig = new ClientConfig(new File(minecraft.mcDataDir, "config/veinminerplus-client.cfg"));
                if (clientConfig.isGammaOverrideEnabled()) {
                    setGammaOverride(minecraft, true);
                }
            }
            if (chainProgressVisible && chainProgressHideTicks > 0) {
                chainProgressHideTicks--;
                if (chainProgressHideTicks == 0) {
                    clearChainProgress();
                }
            }
            if (lowTpsRadiusNoticeTicks > 0 && --lowTpsRadiusNoticeTicks == 0) {
                lowTpsRadiusNotice = null;
            }
            restorePendingWhitelistSelection(minecraft);
            while (GAMMA_OVERRIDE_KEY.isPressed()) {
                if (minecraft.currentScreen == null) {
                    boolean enabled = normalLightmap == null;
                    setGammaOverride(minecraft, enabled);
                    clientConfig.setGammaOverride(enabled);
                    minecraft.player.sendStatusMessage(new TextComponentTranslation(enabled
                            ? "message.veinminerplus.gamma_override.on" : "message.veinminerplus.gamma_override.off"), true);
                }
            }
            syncKeyState();
            XrayClientState.tick(minecraft);
        }
    }

    static void registerKeyBinding() {
        if (!registered) {
            ClientRegistry.registerKeyBinding(CHAIN_KEY);
            ClientRegistry.registerKeyBinding(AE_STORAGE_BYPASS_KEY);
            ClientRegistry.registerKeyBinding(COPY_BLOCK_ID_KEY);
            ClientRegistry.registerKeyBinding(COPY_ORE_TAGS_KEY);
            ClientRegistry.registerKeyBinding(GAMMA_OVERRIDE_KEY);
            ClientRegistry.registerKeyBinding(WHITELIST_SELECT_KEY);
            ClientRegistry.registerKeyBinding(XRAY_KEY);
            ClientRegistry.registerKeyBinding(REGION_MENU_KEY);
            registered = true;
        }
    }

    public static float shaderNightVision(float original) {
        return normalLightmap != null ? 1.0F : original;
    }

    private static void setGammaOverride(Minecraft minecraft, boolean enabled) {
        TextureManager textures = minecraft.getTextureManager();
        if (enabled) {
            if (fullBrightLightmap == null) {
                fullBrightLightmap = new DynamicTexture(1, 1);
                fullBrightLightmap.getTextureData()[0] = 0xFFFFFFFF;
                fullBrightLightmap.updateDynamicTexture();
            }
            // Vanilla keeps updating its own lightmap while the renderer samples the white texture.
            lightmapLocation = ReflectionHelper.getPrivateValue(EntityRenderer.class, minecraft.entityRenderer,
                    "locationLightMap", "field_110922_T");
            normalLightmap = textures.getTexture(lightmapLocation);
            textures.loadTexture(lightmapLocation, fullBrightLightmap);
        } else {
            textures.loadTexture(lightmapLocation, normalLightmap);
            normalLightmap = null;
        }
    }

    @SubscribeEvent
    public static void onKeyInput(InputEvent.KeyInputEvent event) {
        if (whitelistSelectionActive) {
            handleWhitelistSelectionInput();
            syncKeyState();
            return;
        }
        while (WHITELIST_SELECT_KEY.isPressed()) {
            // Drain presses made outside selection mode so they cannot confirm
            // a later selection unexpectedly.
        }
        Minecraft minecraft = Minecraft.getMinecraft();
        if (REGION_MENU_KEY.isPressed()) {
            openRegionControlScreen();
            return;
        }
        if (XRAY_KEY.isPressed() && !Keyboard.isRepeatEvent() && minecraft.player != null && minecraft.world != null
                && minecraft.currentScreen == null) {
            if (isXrayMode()) {
                minecraft.displayGuiScreen(new XraySelectionScreen());
            } else {
                setClientMode(ChainMode.XRAY);
                NetworkHandler.sendModeChange(clientMode);
                minecraft.player.sendStatusMessage(new TextComponentTranslation("message.veinminerplus.xray_switched"), true);
            }
            return;
        }
        if (minecraft.player != null && minecraft.world != null && minecraft.currentScreen == null) {
            if (COPY_BLOCK_ID_KEY.isPressed()) {
                copyBlockId();
            }
            if (COPY_ORE_TAGS_KEY.isPressed()) {
                copyOreTags();
            }
        }
        syncKeyState();
    }

    static void beginWhitelistSelection(VeinMinerConfigScreen screen) {
        beginWhitelistSelection(screen, false);
    }

    static void beginWhitelistSelection(VeinMinerConfigScreen screen, boolean blacklist) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (screen == null || minecraft.player == null || minecraft.world == null
                || minecraft.currentScreen != screen) {
            return;
        }
        screen.captureDraftValues();
        while (WHITELIST_SELECT_KEY.isPressed()) {
            // Clear any press queued before entering selection mode.
        }
        whitelistSelectionScreen = screen;
        whitelistSelectionActive = true;
        blacklistSelection = blacklist;
        minecraft.displayGuiScreen(null);
        showClipboardMessage(minecraft, blacklist
                ? "message.veinminerplus.blacklist_select_prompt"
                : "message.veinminerplus.whitelist_select_prompt");
    }

    private static void handleWhitelistSelectionInput() {
        int keyCode = Keyboard.getEventKey();
        if (Keyboard.getEventKeyState() && keyCode == Keyboard.KEY_ESCAPE) {
            finishWhitelistSelection(false);
            return;
        }
        if (WHITELIST_SELECT_KEY.isPressed()
                || (Keyboard.getEventKeyState() && keyCode == Keyboard.KEY_NUMPADENTER)) {
            confirmWhitelistSelection();
        }
    }

    private static void confirmWhitelistSelection() {
        Minecraft minecraft = Minecraft.getMinecraft();
        VeinMinerConfigScreen screen = whitelistSelectionScreen;
        if (screen == null) {
            whitelistSelectionActive = false;
            return;
        }

        IBlockState state = getAimedBlockState(minecraft);
        if (state == null) {
            showClipboardMessage(minecraft, blacklistSelection
                    ? "message.veinminerplus.blacklist_select_no_block"
                    : "message.veinminerplus.whitelist_select_no_block");
            return;
        }
        if (blacklistSelection) {
            screen.addAimedBlacklistEntry(state);
        } else {
            screen.addAimedWhitelistEntry(state);
        }
        finishWhitelistSelection(true);
    }

    private static void finishWhitelistSelection(boolean confirmed) {
        VeinMinerConfigScreen screen = whitelistSelectionScreen;
        boolean blacklist = blacklistSelection;
        whitelistSelectionScreen = null;
        whitelistSelectionActive = false;
        blacklistSelection = false;
        Minecraft minecraft = Minecraft.getMinecraft();
        if (confirmed) {
            showClipboardMessage(minecraft, blacklist
                    ? "message.veinminerplus.blacklist_entry_added"
                    : "message.veinminerplus.whitelist_entry_added");
        }
        if (minecraft != null && screen != null) {
            pendingWhitelistSelectionReturn = screen;
        }
    }

    private static void restorePendingWhitelistSelection(Minecraft minecraft) {
        if (pendingWhitelistSelectionReturn == null || minecraft == null
                || minecraft.player == null || minecraft.world == null) {
            return;
        }

        VeinMinerConfigScreen screen = pendingWhitelistSelectionReturn;
        pendingWhitelistSelectionReturn = null;
        minecraft.displayGuiScreen(screen);
    }

    private static void copyBlockId() {
        Minecraft minecraft = Minecraft.getMinecraft();
        IBlockState state = getAimedBlockState(minecraft);
        if (state == null) {
            showClipboardMessage(minecraft, "message.veinminerplus.copy_no_block");
            return;
        }

        ResourceLocation id = state.getBlock().getRegistryName();
        if (id == null) {
            showClipboardMessage(minecraft, "message.veinminerplus.copy_no_block");
            return;
        }

        String value = id.toString();
        GuiScreen.setClipboardString(value);
        showClipboardMessage(minecraft, "message.veinminerplus.block_id_copied", value);
    }

    private static void copyOreTags() {
        Minecraft minecraft = Minecraft.getMinecraft();
        IBlockState state = getAimedBlockState(minecraft);
        if (state == null) {
            showClipboardMessage(minecraft, "message.veinminerplus.copy_no_block");
            return;
        }

        ItemStack stack = new ItemStack(state.getBlock(), 1, state.getBlock().getMetaFromState(state));
        LinkedHashSet<String> entries = new LinkedHashSet<String>();
        for (int oreId : OreDictionary.getOreIDs(stack)) {
            String oreName = OreDictionary.getOreName(oreId);
            if (oreName != null && !oreName.isEmpty()) {
                entries.add("ore:" + oreName);
            }
        }
        if (entries.isEmpty()) {
            showClipboardMessage(minecraft, "message.veinminerplus.no_ore_tags");
            return;
        }

        List<String> sorted = new ArrayList<String>(entries);
        Collections.sort(sorted);
        String value = String.join("\n", sorted);
        GuiScreen.setClipboardString(value);
        showClipboardMessage(minecraft, "message.veinminerplus.ore_tags_copied", sorted.size());
    }

    private static IBlockState getAimedBlockState(Minecraft minecraft) {
        if (minecraft == null || minecraft.player == null || minecraft.world == null
                || minecraft.currentScreen != null || minecraft.objectMouseOver == null
                || minecraft.objectMouseOver.typeOfHit != RayTraceResult.Type.BLOCK) {
            return null;
        }
        return minecraft.world.getBlockState(minecraft.objectMouseOver.getBlockPos());
    }

    private static void showClipboardMessage(Minecraft minecraft, String key, Object... args) {
        if (minecraft.player != null) {
            minecraft.player.sendStatusMessage(new TextComponentTranslation(key, args), true);
        }
    }

    static void openConfigScreen(NetworkHandler.ConfigSnapshotMessage config) {
        whitelistSelectionScreen = null;
        pendingWhitelistSelectionReturn = null;
        whitelistSelectionActive = false;
        blacklistSelection = false;
        setClientMode(ChainMode.fromOrdinal(config.mode));
        clientNormalLimit = config.maxNormalBlocks;
        updateBlacklist(config.blockBlacklist);
        Minecraft.getMinecraft().displayGuiScreen(new VeinMinerConfigScreen(config));
    }

    static void updateBlacklist(String text) {
        Config.setClientBlacklist(text);
        estimatedWorld = null;
        estimatedOrigin = null;
        estimatedBlock = null;
        estimatedCount = 0;
        estimatedInteractionCount = 0;
        estimatedContainer = false;
        estimatedFaceAxis = null;
    }

    static void openBlastTargetScreen(int modeId, long target) {
        if (pendingBlastTargetMode == null || pendingBlastTargetMode.id() != modeId) {
            return;
        }
        ChainMode mode = pendingBlastTargetMode;
        pendingBlastTargetMode = null;
        Minecraft minecraft = Minecraft.getMinecraft();
        if (mode.isBlast() && target >= 0L && minecraft.player != null && minecraft.world != null
                && minecraft.currentScreen == null) {
            minecraft.displayGuiScreen(new BlastDropTargetScreen(mode, target));
        }
    }

    /**
     * One chord press does exactly one stage transition: pick the first corner,
     * submit both corners, or start/resume the registered region. While the run
     * is active the chord does nothing, so pressing it again cannot restart it.
     */
    static void openRegionControlScreen() {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.player == null || minecraft.world == null || minecraft.currentScreen != null
                || !clientMode.isRegion()) {
            return;
        }
        releaseKeyState();
        minecraft.displayGuiScreen(new RegionControlScreen());
    }

    private static void selectRegionCorner(Minecraft minecraft) {
        BlockPos first = RegionClientState.firstCorner();
        if (first == null) {
            if (RegionClientState.phase() != RegionPhase.NONE) {
                // The region is already on screen; the chord opens the control
                // panel instead of starting it blindly.
                openRegionControlScreen();
                return;
            }
            BlockPos aimed = aimedBlockPos(minecraft);
            if (aimed == null) {
                showClipboardMessage(minecraft, "message.veinminerplus.region_no_block");
                return;
            }
            RegionClientState.begin(aimed);
            showClipboardMessage(minecraft, "message.veinminerplus.region_first_point",
                    String.valueOf(aimed.getX()), String.valueOf(aimed.getY()), String.valueOf(aimed.getZ()));
            return;
        }

        BlockPos aimed = aimedBlockPos(minecraft);
        if (aimed == null) {
            showClipboardMessage(minecraft, "message.veinminerplus.region_no_block");
            return;
        }
        RegionClientState.clearFirstCorner();
        NetworkHandler.sendRegionSelect(first, aimed);
        showClipboardMessage(minecraft, "message.veinminerplus.region_confirmed",
                String.valueOf(Math.abs(aimed.getX() - first.getX()) + 1),
                String.valueOf(Math.abs(aimed.getY() - first.getY()) + 1),
                String.valueOf(Math.abs(aimed.getZ() - first.getZ()) + 1));
    }

    private static BlockPos aimedBlockPos(Minecraft minecraft) {
        RayTraceResult hit = minecraft.objectMouseOver;
        if (hit == null || hit.typeOfHit != RayTraceResult.Type.BLOCK) {
            return null;
        }
        return hit.getBlockPos().toImmutable();
    }

    static void setClientMode(ChainMode mode) {
        if (mode != clientMode) {
            RegionClientState.clear();
        }
        clientMode = mode;
    }

    static boolean isXrayMode() {
        return clientMode == ChainMode.XRAY;
    }

    static void updateLowTpsRadiusNotice(double tps, int oldDistance, int reducedDistance) {
        lowTpsRadiusNotice = new NetworkHandler.LowTpsRadiusMessage(tps, oldDistance, reducedDistance);
        lowTpsRadiusNoticeTicks = LOW_TPS_NOTICE_DISPLAY_TICKS;
    }

    static void updateChainProgress(long sequence, boolean active, long count, long itemCount) {
        // Netty preserves channel order, but scheduled client tasks can still
        // be interleaved with other work. Never let an older packet overwrite
        // the newest visible total.
        if (sequence <= lastProgressSequence) {
            return;
        }
        lastProgressSequence = sequence;
        chainProgressCount = Math.max(0L, count);
        chainProgressItemCount = Math.max(0L, itemCount);
        if (active) {
            chainProgressVisible = chainProgressCount > 0;
            chainProgressHideTicks = 0;
        } else if (chainProgressCount > 0) {
            // Keep the final total readable for a short, fixed period. There is
            // no alpha fade or refresh race as with the vanilla action bar.
            chainProgressVisible = true;
            chainProgressHideTicks = FINAL_PROGRESS_DISPLAY_TICKS;
        } else {
            clearChainProgress();
        }
    }

    static void clearChainProgress() {
        chainProgressCount = 0;
        chainProgressItemCount = 0L;
        chainProgressVisible = false;
        chainProgressHideTicks = 0;
    }

    static void renderChainProgress(ScaledResolution resolution) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.player == null || minecraft.world == null || minecraft.gameSettings.hideGUI
                || !chainProgressVisible) {
            return;
        }
        String text = net.minecraft.client.resources.I18n.format("message.veinminerplus.progress",
                Long.valueOf(chainProgressCount), Long.valueOf(chainProgressItemCount));
        int width = minecraft.fontRenderer.getStringWidth(text);
        // Reserve room for both counters so the box and text do not jump
        // horizontally when a counter grows from one to two digits.
        String maxText = net.minecraft.client.resources.I18n.format("message.veinminerplus.progress",
                Integer.valueOf(99999), Long.valueOf(99999L));
        int boxWidth = Math.max(width, minecraft.fontRenderer.getStringWidth(maxText));
        int x = (resolution.getScaledWidth() - boxWidth) / 2;
        int textX = x + (boxWidth - width) / 2;
        int y = Math.max(2, resolution.getScaledHeight() - 59);

        // Render after the complete vanilla HUD. Do not use pushAttrib/popAttrib
        // here: those raw OpenGL calls do not update GlStateManager's cached
        // state, so the next overlay can be rendered with stale blend/color
        // state. Keep the state changes on GlStateManager and restore the HUD's
        // normal 2D state explicitly in a finally block.
        beginOverlayRender();
        try {
            Gui.drawRect(x - 4, y - 2, x + boxWidth + 4, y + 9, 0x90000000);
            restoreOverlayBlend();
            minecraft.fontRenderer.drawStringWithShadow(text, textX, y, 0xFFFFFF);
        } finally {
            endOverlayRender();
        }
    }

    static void renderLowTpsRadiusNotice(ScaledResolution resolution) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.player == null || minecraft.world == null || minecraft.gameSettings.hideGUI
                || minecraft.currentScreen != null || lowTpsRadiusNotice == null) {
            return;
        }
        String text = net.minecraft.client.resources.I18n.format("message.veinminerplus.blast_radius_reduced_notice",
                String.format(java.util.Locale.ROOT, "%.1f", lowTpsRadiusNotice.getTps()),
                lowTpsRadiusNotice.getOldDistance(), lowTpsRadiusNotice.getReducedDistance());
        int maxWidth = Math.min(520, resolution.getScaledWidth() - 24);
        List<String> lines = minecraft.fontRenderer.listFormattedStringToWidth(text, maxWidth);
        int boxWidth = 0;
        for (String line : lines) {
            boxWidth = Math.max(boxWidth, minecraft.fontRenderer.getStringWidth(line));
        }
        int lineHeight = minecraft.fontRenderer.FONT_HEIGHT + 2;
        int lastLineY = resolution.getScaledHeight() - 82;
        int top = lastLineY - (lines.size() - 1) * lineHeight;
        int left = (resolution.getScaledWidth() - boxWidth) / 2;
        beginOverlayRender();
        try {
            Gui.drawRect(left - 6, top - 3, left + boxWidth + 6,
                    lastLineY + minecraft.fontRenderer.FONT_HEIGHT + 1, 0xC0101820);
            restoreOverlayBlend();
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i);
                int x = (resolution.getScaledWidth() - minecraft.fontRenderer.getStringWidth(line)) / 2;
                minecraft.fontRenderer.drawStringWithShadow(line, x, top + i * lineHeight, 0xFFFFC66D);
            }
        } finally {
            endOverlayRender();
        }
    }

    static void syncKeyState() {
        Minecraft minecraft = Minecraft.getMinecraft();
        boolean chainDown = isChainKeyPhysicallyDown();
        boolean chord = chainDown && GuiScreen.isCtrlKeyDown() && GuiScreen.isShiftKeyDown();
        if (!chainDown) {
            blastTargetKeySuppressed = false;
        }
        if (!chord) {
            blastTargetChordHeld = false;
        } else if (!blastTargetChordHeld) {
            blastTargetChordHeld = true;
            if (minecraft.player != null && minecraft.world != null && minecraft.currentScreen == null
                    && !whitelistSelectionActive && pendingBlastTargetMode == null) {
                if (clientMode.isBlast()) {
                    blastTargetKeySuppressed = true;
                    releaseKeyState();
                    pendingBlastTargetMode = clientMode;
                    NetworkHandler.requestBlastTarget(clientMode);
                } else if (clientMode.isRegion()) {
                    // Same chord stages the region picker: pick, submit, start,
                    // or resume, one step per press.
                    releaseKeyState();
                    selectRegionCorner(minecraft);
                }
            }
        }
        // In region mode the chain key is a plain picker: one press per stage
        // (first corner, second corner, open the control panel). It never
        // mines there, so no chord is needed.
        boolean pickChord = chainDown && !GuiScreen.isCtrlKeyDown() && !GuiScreen.isShiftKeyDown();
        if (minecraft.player != null && minecraft.world != null && minecraft.currentScreen == null
                && !whitelistSelectionActive && clientMode.isRegion()
                && pickChord && !regionPickChordHeld) {
            releaseKeyState();
            selectRegionCorner(minecraft);
        }
        regionPickChordHeld = pickChord;
        boolean held = minecraft.player != null && minecraft.world != null && minecraft.currentScreen == null
                && CHAIN_KEY.isKeyDown() && !(clientMode.isBlast() && chord)
                && !clientMode.isRegion()
                && !blastTargetKeySuppressed && pendingBlastTargetMode == null;
        boolean bypassAeStorage = held && (AE_STORAGE_BYPASS_KEY.isKeyDown()
                || (AE_STORAGE_BYPASS_KEY.getKeyCode() == Keyboard.KEY_LSHIFT
                        && Keyboard.isKeyDown(Keyboard.KEY_RSHIFT)));
        if (held != keyStateSent || bypassAeStorage != bypassAeStorageSent) {
            NetworkHandler.sendKeyState(held, bypassAeStorage);
            keyStateSent = held;
            bypassAeStorageSent = bypassAeStorage;
        }
    }

    private static boolean isChainKeyPhysicallyDown() {
        int key = CHAIN_KEY.getKeyCode();
        return key > 0 ? Keyboard.isKeyDown(key) : key < 0 && Mouse.isButtonDown(key + 100);
    }

    static void releaseKeyState() {
        if (keyStateSent || bypassAeStorageSent) {
            NetworkHandler.sendKeyState(false, false);
            keyStateSent = false;
            bypassAeStorageSent = false;
        }
    }

    static boolean isModeSelectorOpen() {
        Minecraft minecraft = Minecraft.getMinecraft();
        return minecraft.player != null && minecraft.world != null && minecraft.currentScreen == null
                && CHAIN_KEY.isKeyDown() && GuiScreen.isShiftKeyDown() && !GuiScreen.isCtrlKeyDown()
                && !blastTargetKeySuppressed && pendingBlastTargetMode == null;
    }

    static void renderModeMenu() {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.player == null || minecraft.world == null || minecraft.currentScreen != null
                || !CHAIN_KEY.isKeyDown() || blastTargetKeySuppressed || pendingBlastTargetMode != null) {
            return;
        }
        updateEstimatedChainCount(minecraft);
        String text;
        if (GuiScreen.isShiftKeyDown() && !GuiScreen.isCtrlKeyDown()) {
            text = "";
            for (ChainMode mode : ChainMode.values()) {
                String line = (mode == clientMode ? TextFormatting.YELLOW : TextFormatting.WHITE)
                        + modeText(mode);
                text += line + "\n";
            }
        } else {
            text = modeText(clientMode);
        }
        String[] lines = text.split("\\n");
        int width = 0;
        for (String line : lines) {
            width = Math.max(width, minecraft.fontRenderer.getStringWidth(line));
        }
        beginOverlayRender();
        try {
            int right = width + 10;
            int bottom = 8 + lines.length * 10;
            Gui.drawRect(3, 3, right, bottom, 0xD02D3834);
            Gui.drawRect(3, 3, right, 4, 0xFF8FAFA2);
            Gui.drawRect(3, bottom - 1, right, bottom, 0xFF8FAFA2);
            Gui.drawRect(3, 3, 4, bottom, 0xFF8FAFA2);
            Gui.drawRect(right - 1, 3, right, bottom, 0xFF8FAFA2);
            Gui.drawRect(4, 4, 6, bottom - 1, 0xFFE1BA6B);
            if (GuiScreen.isShiftKeyDown() && !GuiScreen.isCtrlKeyDown()) {
                int selected = clientMode.ordinal();
                Gui.drawRect(6, 5 + selected * 10, right - 2, 15 + selected * 10, 0x80536C5E);
            }
            restoreOverlayBlend();
            for (int i = 0; i < lines.length; i++) {
                minecraft.fontRenderer.drawStringWithShadow(lines[i], 6, 5 + i * 10, 0xFFFFFFFF);
            }
        } finally {
            endOverlayRender();
        }
    }

    private static String modeText(ChainMode mode) {
        String name = net.minecraft.client.resources.I18n.format(mode.translationKey());
        if (mode == ChainMode.NORMAL || mode == ChainMode.USE_BLOCK) {
            Object estimate = mode == ChainMode.NORMAL ? Integer.valueOf(estimatedCount) : interactionEstimate();
            return net.minecraft.client.resources.I18n.format("hud.veinminerplus.mode", name, estimate);
        }
        return name;
    }

    private static Object interactionEstimate() {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (estimatedContainer || estimatedOrigin == null || estimatedBlock == Blocks.AIR
                || minecraft.world == null
                || Config.isClientBlockBlacklisted(minecraft.world.getBlockState(estimatedOrigin))) {
            return Integer.valueOf(estimatedInteractionCount);
        }
        return minecraft.player != null
                && (!minecraft.player.getHeldItemMainhand().isEmpty()
                        || !minecraft.player.getHeldItemOffhand().isEmpty()) ? "?" : Integer.valueOf(0);
    }

    private static void updateEstimatedChainCount(Minecraft minecraft) {
        if (minecraft.world == null || minecraft.objectMouseOver == null
                || minecraft.objectMouseOver.typeOfHit != RayTraceResult.Type.BLOCK) {
            estimatedWorld = null;
            estimatedOrigin = null;
            estimatedBlock = null;
            estimatedCount = 0;
            estimatedInteractionCount = 0;
            estimatedContainer = false;
            estimatedFaceAxis = null;
            return;
        }

        BlockPos origin = minecraft.objectMouseOver.getBlockPos();
        Block target = minecraft.world.getBlockState(origin).getBlock();
        EnumFacing face = minecraft.objectMouseOver.sideHit == null
                ? EnumFacing.UP : minecraft.objectMouseOver.sideHit;
        EnumFacing.Axis faceAxis = face.getAxis();
        if (minecraft.world == estimatedWorld && origin.equals(estimatedOrigin)
                && target == estimatedBlock && faceAxis == estimatedFaceAxis) {
            return;
        }

        estimatedWorld = minecraft.world;
        estimatedOrigin = origin;
        estimatedBlock = target;
        estimatedFaceAxis = faceAxis;
        estimatedCount = 0;
        estimatedInteractionCount = 0;
        estimatedContainer = false;
        if (target == Blocks.AIR || Config.isClientBlockBlacklisted(minecraft.world.getBlockState(origin))) {
            return;
        }

        int limit = Math.min(Math.max(1, clientNormalLimit), 4096);
        estimatedCount = countConnected(minecraft.world, estimatedOrigin, target, limit);
        TileEntity tile = minecraft.world.getTileEntity(estimatedOrigin);
        estimatedContainer = tile instanceof IInventory || target instanceof BlockContainer
                || tile != null && tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null);
        if (!estimatedContainer) {
            return;
        }
        estimatedInteractionCount = countConnected(minecraft.world, estimatedOrigin, target, limit);
    }

    private static int countConnected(World world, BlockPos origin, Block target, int limit) {
        ArrayDeque<BlockPos> frontier = new ArrayDeque<BlockPos>();
        Set<BlockPos> seen = new HashSet<BlockPos>();
        frontier.add(origin);
        seen.add(origin);
        int count = 1;
        while (!frontier.isEmpty() && count < limit) {
            BlockPos center = frontier.removeFirst();
            for (int x = -1; x <= 1 && count < limit; x++) {
                for (int y = -1; y <= 1 && count < limit; y++) {
                    for (int z = -1; z <= 1 && count < limit; z++) {
                        if (x == 0 && y == 0 && z == 0) {
                            continue;
                        }
                        BlockPos candidate = center.add(x, y, z);
                        if (seen.add(candidate) && world.isBlockLoaded(candidate)
                                && world.getBlockState(candidate).getBlock() == target
                                && !Config.isClientBlockBlacklisted(world.getBlockState(candidate))) {
                            frontier.addLast(candidate);
                            count++;
                        }
                    }
                }
            }
        }
        return count;
    }

    private static void beginOverlayRender() {
        GlStateManager.pushMatrix();
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.disableDepth();
        GlStateManager.depthMask(false);
        GlStateManager.disableLighting();
        GlStateManager.enableAlpha();
        GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
        resetOverlayColor();
    }

    private static void endOverlayRender() {
        // These are the states Forge's HUD leaves for the next overlay pass.
        // Calling them through GlStateManager keeps its cache synchronized with
        // the actual OpenGL state after Gui.drawRect/font rendering.
        resetOverlayColor();
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.disableLighting();
        GlStateManager.enableAlpha();
        GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
        GlStateManager.popMatrix();
    }

    private static void resetOverlayColor() {
        // Other HUD mods may set the color through raw OpenGL, bypassing
        // GlStateManager's cache. Invalidate the cached value before forcing
        // white so the reset reaches the driver as well.
        GlStateManager.resetColor();
        GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
    }

    private static void restoreOverlayBlend() {
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
    }
}
