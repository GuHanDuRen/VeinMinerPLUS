package com.extrarawstyle.veinminerplus;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.Container;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

@Mod(value = VeinMinerPlus.MODID, dist = Dist.CLIENT)
@EventBusSubscriber(modid = VeinMinerPlus.MODID, value = Dist.CLIENT)
public final class VeinMinerPlusClient {
    private static final KeyMapping CHAIN_KEY = new KeyMapping(
            "key.veinminerplus.chain",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_GRAVE_ACCENT,
            "key.categories.veinminerplus");
    private static final KeyMapping AE_STORAGE_BYPASS_KEY = new KeyMapping(
            "key.veinminerplus.bypass_ae_storage",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_LEFT_SHIFT,
            "key.categories.veinminerplus");
    private static final KeyMapping COPY_BLOCK_ID_KEY = new KeyMapping(
            "key.veinminerplus.copy_block_id",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            "key.categories.veinminerplus");
    private static final KeyMapping COPY_ORE_TAGS_KEY = new KeyMapping(
            "key.veinminerplus.copy_ore_tags",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            "key.categories.veinminerplus");
    private static final KeyMapping WHITELIST_SELECT_KEY = new KeyMapping(
            "key.veinminerplus.whitelist_select",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_ENTER,
            "key.categories.veinminerplus");
    private static final KeyMapping REGION_MENU_KEY = new KeyMapping(
            "key.veinminerplus.region_menu",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_R,
            "key.categories.veinminerplus");
    private static final KeyMapping XRAY_KEY = new KeyMapping(
            "key.veinminerplus.xray",
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_APOSTROPHE,
            "key.categories.veinminerplus");
    private static final KeyMapping GAMMA_OVERRIDE_KEY = new KeyMapping(
            "key.veinminerplus.gamma_override",
            InputConstants.Type.KEYSYM,
            InputConstants.UNKNOWN.getValue(),
            "key.categories.veinminerplus");
    static ChainMode clientMode = ChainMode.NORMAL;
    private static int clientNormalLimit = Config.DEFAULT_MAX_NORMAL_BLOCKS;
    private static Level estimatedLevel;
    private static BlockPos estimatedOrigin;
    private static Block estimatedBlock;
    private static int estimatedCount;
    private static int estimatedInteractionCount;
    private static boolean estimatedContainer;
    private static Direction.Axis estimatedFaceAxis;
    private static boolean keyStateSent;
    private static boolean bypassAeStorageSent;
    private static boolean blastTargetChordDown;
    private static boolean regionPickChordDown;
    private static boolean blastTargetKeySuppressed;
    private static ChainMode pendingBlastTargetMode;
    private static VeinMinerConfigScreen whitelistSelectionScreen;
    private static VeinMinerConfigScreen pendingWhitelistSelectionReturn;
    private static Component blastRadiusReductionNotice;
    private static int blastRadiusReductionNoticeTicks;

    public VeinMinerPlusClient(IEventBus modEventBus, ModContainer container) {
        modEventBus.addListener(VeinMinerPlusClient::registerKeyMappings);
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }

    private static void registerKeyMappings(RegisterKeyMappingsEvent event) {
        event.register(CHAIN_KEY);
        event.register(AE_STORAGE_BYPASS_KEY);
        event.register(COPY_BLOCK_ID_KEY);
        event.register(COPY_ORE_TAGS_KEY);
        event.register(WHITELIST_SELECT_KEY);
        event.register(XRAY_KEY);
        event.register(REGION_MENU_KEY);
        event.register(GAMMA_OVERRIDE_KEY);
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (handleWhitelistSelectionKey(event.getKey(), event.getScanCode(), event.getAction())) {
            return;
        }

        if (event.getAction() == GLFW.GLFW_PRESS) {
            handleGammaOverridePress(InputConstants.getKey(event.getKey(), event.getScanCode()));
        }

        if (REGION_MENU_KEY.matches(event.getKey(), event.getScanCode())) {
            if (event.getAction() == GLFW.GLFW_PRESS && isInGame(Minecraft.getInstance())) {
                openRegionControlScreen();
            }
            return;
        }

        if (COPY_BLOCK_ID_KEY.matches(event.getKey(), event.getScanCode())) {
            if (event.getAction() == GLFW.GLFW_PRESS) {
                copyBlockId();
            }
            return;
        }

        if (COPY_ORE_TAGS_KEY.matches(event.getKey(), event.getScanCode())) {
            if (event.getAction() == GLFW.GLFW_PRESS) {
                copyOreTags();
            }
            return;
        }

        if (XRAY_KEY.matches(event.getKey(), event.getScanCode())) {
            Minecraft minecraft = Minecraft.getInstance();
            if (event.getAction() == GLFW.GLFW_PRESS && isInGame(minecraft)) {
                if (isXrayMode()) {
                    minecraft.setScreen(new XraySelectionScreen());
                } else {
                    setClientMode(ChainMode.XRAY);
                    NetworkHandler.sendModeChange(clientMode);
                    minecraft.player.displayClientMessage(Component.translatable("message.veinminerplus.xray_switched"), true);
                }
            }
            return;
        }

        if (AE_STORAGE_BYPASS_KEY.matches(event.getKey(), event.getScanCode())
                || (AE_STORAGE_BYPASS_KEY.getKey().getValue() == GLFW.GLFW_KEY_LEFT_SHIFT
                        && event.getKey() == GLFW.GLFW_KEY_RIGHT_SHIFT)) {
            syncKeyState();
        }

        if (!CHAIN_KEY.matches(event.getKey(), event.getScanCode())) {
            return;
        }

        if (event.getAction() == GLFW.GLFW_RELEASE) {
            releaseKeyState();
            return;
        }
        if (event.getAction() == GLFW.GLFW_PRESS) {
            syncKeyState();
        }
    }

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Post event) {
        if (event.getAction() == GLFW.GLFW_PRESS) {
            handleGammaOverridePress(InputConstants.Type.MOUSE.getOrCreate(event.getButton()));
        }
    }

    private static void handleGammaOverridePress(InputConstants.Key key) {
        Minecraft minecraft = Minecraft.getInstance();
        if (GAMMA_OVERRIDE_KEY.isActiveAndMatches(key) && isInGame(minecraft)) {
            boolean gammaOverride = ClientConfig.toggleGammaOverride();
            minecraft.player.displayClientMessage(Component.translatable(gammaOverride
                    ? "message.veinminerplus.gamma_override.on" : "message.veinminerplus.gamma_override.off"), true);
        }
    }

    public static boolean isGammaOverrideEnabled() {
        return ClientConfig.SPEC.isLoaded() && ClientConfig.GAMMA_OVERRIDE.getAsBoolean();
    }

    private static void copyBlockId() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!isInGame(minecraft)) {
            return;
        }
        BlockState state = getAimedBlockState(minecraft);
        if (state == null) {
            showClipboardMessage(minecraft, "message.veinminerplus.copy_no_block");
            return;
        }

        ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        if (id == null) {
            showClipboardMessage(minecraft, "message.veinminerplus.copy_no_block");
            return;
        }

        String value = id.toString();
        minecraft.keyboardHandler.setClipboard(value);
        showClipboardMessage(minecraft, "message.veinminerplus.block_id_copied", value);
    }

    private static void copyOreTags() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!isInGame(minecraft)) {
            return;
        }
        BlockState state = getAimedBlockState(minecraft);
        if (state == null) {
            showClipboardMessage(minecraft, "message.veinminerplus.copy_no_block");
            return;
        }

        String value = state.getTags()
                .filter(tag -> tag.location().getPath().contains("ore"))
                .map(tag -> "#" + tag.location())
                .distinct()
                .sorted()
                .collect(java.util.stream.Collectors.joining("\n"));
        if (value.isEmpty()) {
            showClipboardMessage(minecraft, "message.veinminerplus.no_ore_tags");
            return;
        }

        minecraft.keyboardHandler.setClipboard(value);
        int count = value.split("\\n").length;
        showClipboardMessage(minecraft, "message.veinminerplus.ore_tags_copied", count);
    }

    private static boolean isInGame(Minecraft minecraft) {
        return minecraft.player != null && minecraft.level != null && minecraft.screen == null;
    }

    private static BlockState getAimedBlockState(Minecraft minecraft) {
        if (!isInGame(minecraft) || !(minecraft.hitResult instanceof BlockHitResult hit)) {
            return null;
        }
        return minecraft.level.getBlockState(hit.getBlockPos());
    }

    private static void showClipboardMessage(Minecraft minecraft, String key, Object... args) {
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.translatable(key, args), true);
        }
    }

    static void openConfigScreen(NetworkHandler.ConfigSnapshotPayload config) {
        whitelistSelectionScreen = null;
        pendingWhitelistSelectionReturn = null;
        setClientMode(ChainMode.fromOrdinal(config.mode()));
        clientNormalLimit = config.maxNormalBlocks();
        syncBlacklist(config.blockBlacklist());
        Minecraft.getInstance().setScreen(new VeinMinerConfigScreen(config));
    }

    static void syncBlacklist(String text) {
        Config.setClientBlacklist(text);
        estimatedLevel = null;
        estimatedCount = 0;
        estimatedInteractionCount = 0;
        XrayClientState.invalidateScan();
    }

    static void openBlastTargetScreen(int modeId, long target) {
        ChainMode mode = ChainMode.fromOrdinal(modeId);
        if (mode != pendingBlastTargetMode) {
            return;
        }
        pendingBlastTargetMode = null;
        Minecraft minecraft = Minecraft.getInstance();
        if (isInGame(minecraft) && mode == clientMode && mode.isBlast() && target >= 0L) {
            minecraft.setScreen(new BlastDropTargetScreen(mode, target));
        }
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        Config.resetClientBlacklist();
        estimatedLevel = null;
        whitelistSelectionScreen = null;
        pendingWhitelistSelectionReturn = null;
        pendingBlastTargetMode = null;
        blastTargetChordDown = false;
        regionPickChordDown = false;
        blastTargetKeySuppressed = false;
        keyStateSent = false;
        bypassAeStorageSent = false;
        RegionClientState.clear();
        XrayClientState.invalidateScan();
    }

    @SubscribeEvent
    public static void onPlayerClone(ClientPlayerNetworkEvent.Clone event) {
        RegionClientState.clear();
    }

    static void showBlastRadiusReduced(double tps, int oldDistance, int newDistance) {
        blastRadiusReductionNotice = Component.translatable("message.veinminerplus.blast_radius_reduced_notice",
                String.format(Locale.ROOT, "%.1f", tps), oldDistance, newDistance);
        blastRadiusReductionNoticeTicks = 200;
    }

    static void renderBlastRadiusReductionNotice(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (blastRadiusReductionNotice == null || minecraft.options.hideGui
                || minecraft.player == null || minecraft.level == null || minecraft.screen != null) {
            return;
        }

        int width = minecraft.getWindow().getGuiScaledWidth();
        int bottomY = minecraft.getWindow().getGuiScaledHeight() - 82;
        var lines = minecraft.font.split(blastRadiusReductionNotice, Math.max(1, Math.min(520, width - 24)));
        int y = bottomY - (lines.size() - 1) * minecraft.font.lineHeight;
        int textWidth = 0;
        for (var line : lines) {
            textWidth = Math.max(textWidth, minecraft.font.width(line));
        }
        int left = (width - textWidth) / 2;
        graphics.fill(left - 4, y - 2, left + textWidth + 4, bottomY + minecraft.font.lineHeight, 0xC0101820);
        for (var line : lines) {
            int lineWidth = minecraft.font.width(line);
            int x = (width - lineWidth) / 2;
            graphics.drawString(minecraft.font, line, x, y, 0xFFFFC66D, false);
            y += minecraft.font.lineHeight;
        }
    }

    private static void tickBlastRadiusReductionNotice() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || blastRadiusReductionNoticeTicks <= 1) {
            blastRadiusReductionNotice = null;
            blastRadiusReductionNoticeTicks = 0;
        } else {
            blastRadiusReductionNoticeTicks--;
        }
    }

    static void beginWhitelistSelection(VeinMinerConfigScreen screen) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null || minecraft.screen != screen) {
            return;
        }

        screen.captureDraftValues();
        whitelistSelectionScreen = screen;
        minecraft.setScreen(null);
        showClipboardMessage(minecraft, screen.isBlacklistSelection()
                ? "message.veinminerplus.blacklist_select_prompt"
                : "message.veinminerplus.whitelist_select_prompt");
    }

    static boolean handleWhitelistSelectionKey(int key, int scanCode, int action) {
        if (whitelistSelectionScreen == null) {
            return false;
        }
        if (action != GLFW.GLFW_PRESS) {
            return true;
        }

        if (key == GLFW.GLFW_KEY_ESCAPE) {
            queueWhitelistSelectionReturn(whitelistSelectionScreen.isBlacklistSelection()
                    ? "message.veinminerplus.blacklist_select_cancelled"
                    : "message.veinminerplus.whitelist_select_cancelled");
        } else if (WHITELIST_SELECT_KEY.matches(key, scanCode)
                || (WHITELIST_SELECT_KEY.getKey().getValue() == GLFW.GLFW_KEY_ENTER
                        && key == GLFW.GLFW_KEY_KP_ENTER)) {
            confirmWhitelistSelection();
        }
        return true;
    }

    /**
     * One chord press does exactly one stage transition: pick the first corner,
     * submit both corners, or start/resume the registered region. While the run
     * is active the chord does nothing, so pressing it again cannot restart it.
     */
    private static void openRegionControlScreen() {
        Minecraft minecraft = Minecraft.getInstance();
        if (!isInGame(minecraft) || !clientMode.isRegion()) {
            return;
        }
        releaseKeyState();
        minecraft.setScreen(new RegionControlScreen());
    }

    private static void selectRegionCorner(Minecraft minecraft) {
        BlockPos first = RegionClientState.firstCorner();
        if (first != null) {
            BlockPos aimed = aimedBlockPos(minecraft);
            if (aimed == null) {
                showClipboardMessage(minecraft, "message.veinminerplus.region_no_block");
                return;
            }
            RegionClientState.clearFirstCorner();
            NetworkHandler.sendRegionSelect(first, aimed);
            showClipboardMessage(minecraft, "message.veinminerplus.region_confirmed",
                    Math.abs(aimed.getX() - first.getX()) + 1,
                    Math.abs(aimed.getY() - first.getY()) + 1,
                    Math.abs(aimed.getZ() - first.getZ()) + 1);
            return;
        }

        RegionPhase phase = RegionClientState.phase();
        if (phase != RegionPhase.NONE) {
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
                aimed.getX(), aimed.getY(), aimed.getZ());
    }

    private static BlockPos aimedBlockPos(Minecraft minecraft) {
        if (!isInGame(minecraft) || !(minecraft.hitResult instanceof BlockHitResult hit)) {
            return null;
        }
        return hit.getBlockPos().immutable();
    }

    private static void confirmWhitelistSelection() {
        Minecraft minecraft = Minecraft.getInstance();
        VeinMinerConfigScreen screen = whitelistSelectionScreen;
        if (screen == null) {
            return;
        }

        BlockState state = getAimedBlockState(minecraft);
        if (state == null || state.isAir()) {
            showClipboardMessage(minecraft, "message.veinminerplus.whitelist_select_no_block");
            return;
        }

        screen.addAimedWhitelistEntry(state);
        queueWhitelistSelectionReturn(screen.isBlacklistSelection()
                ? "message.veinminerplus.blacklist_entry_added"
                : "message.veinminerplus.whitelist_entry_added");
    }

    private static void queueWhitelistSelectionReturn(String messageKey) {
        Minecraft minecraft = Minecraft.getInstance();
        VeinMinerConfigScreen screen = whitelistSelectionScreen;
        if (screen == null) {
            return;
        }

        whitelistSelectionScreen = null;
        pendingWhitelistSelectionReturn = screen;
        showClipboardMessage(minecraft, messageKey);
    }

    private static void restorePendingWhitelistSelection() {
        if (pendingWhitelistSelectionReturn == null) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            pendingWhitelistSelectionReturn = null;
            return;
        }

        VeinMinerConfigScreen screen = pendingWhitelistSelectionReturn;
        pendingWhitelistSelectionReturn = null;
        minecraft.setScreen(screen);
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

    @SubscribeEvent(receiveCanceled = true)
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        if (event.getScrollDeltaY() == 0.0D || !isInGame(Minecraft.getInstance())) {
            return;
        }
        NetworkHandler.sendBlastStop();
        if (event.isCanceled() || !isModeSelectorOpen()) {
            return;
        }

        int direction = event.getScrollDeltaY() > 0.0D ? -1 : 1;
        setClientMode(ChainMode.cycle(clientMode, direction));
        NetworkHandler.sendModeChange(clientMode);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        renderBlastRadiusReductionNotice(event.getGuiGraphics());
        Minecraft minecraft = Minecraft.getInstance();
        if (!isChainKeyActive(minecraft)) {
            return;
        }

        GuiGraphics graphics = event.getGuiGraphics();
        if (isModeSelectorOpen()) {
            renderAllModes(graphics, minecraft);
        } else {
            renderCurrentMode(graphics, minecraft);
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        tickBlastRadiusReductionNotice();
        restorePendingWhitelistSelection();
        updateEstimatedChainCount(Minecraft.getInstance());
        XrayClientState.tick(Minecraft.getInstance());
        syncKeyState();
    }

    @SubscribeEvent
    public static void onRenderLevel(net.neoforged.neoforge.client.event.RenderLevelStageEvent event) {
        XrayClientState.render(event);
        RegionClientState.render(event);
    }

    private static void syncKeyState() {
        Minecraft minecraft = Minecraft.getInstance();
        boolean chainDown = isChainKeyPhysicallyDown(minecraft);
        boolean chordDown = chainDown && Screen.hasControlDown() && Screen.hasShiftDown();
        if (!chainDown) {
            blastTargetKeySuppressed = false;
        }
        if (isInGame(minecraft) && clientMode.isBlast() && chordDown
                && !blastTargetChordDown && !blastTargetKeySuppressed && pendingBlastTargetMode == null
                && whitelistSelectionScreen == null && pendingWhitelistSelectionReturn == null) {
            blastTargetKeySuppressed = true;
            releaseKeyState();
            pendingBlastTargetMode = clientMode;
            NetworkHandler.sendBlastTargetRequest(clientMode);
        }
        // In region mode the chain key is a plain picker: one press per stage
        // (first corner, second corner, open the control panel). It never
        // mines there, so no chord is needed.
        boolean pickChordDown = chainDown && !Screen.hasControlDown() && !Screen.hasShiftDown();
        if (isInGame(minecraft) && clientMode.isRegion() && pickChordDown
                && !regionPickChordDown
                && whitelistSelectionScreen == null && pendingWhitelistSelectionReturn == null) {
            releaseKeyState();
            selectRegionCorner(minecraft);
        }
        regionPickChordDown = pickChordDown;
        blastTargetChordDown = chordDown;
        boolean held = isChainKeyActive(minecraft)
                && !(clientMode.isBlast() && chordDown)
                && !clientMode.isRegion();
        boolean bypassAeStorage = held && (AE_STORAGE_BYPASS_KEY.isDown()
                || (AE_STORAGE_BYPASS_KEY.getKey().getValue() == GLFW.GLFW_KEY_LEFT_SHIFT
                        && InputConstants.isKeyDown(minecraft.getWindow().getWindow(), GLFW.GLFW_KEY_RIGHT_SHIFT)));
        if (held == keyStateSent && bypassAeStorage == bypassAeStorageSent) {
            return;
        }

        NetworkHandler.sendKeyState(held, bypassAeStorage);
        keyStateSent = held;
        bypassAeStorageSent = bypassAeStorage;
    }

    private static void releaseKeyState() {
        if (!keyStateSent) {
            return;
        }

        NetworkHandler.sendKeyState(false, false);
        keyStateSent = false;
        bypassAeStorageSent = false;
    }

    private static boolean isModeSelectorOpen() {
        return isChainKeyActive(Minecraft.getInstance()) && Screen.hasShiftDown()
                && !Screen.hasControlDown() && pendingBlastTargetMode == null;
    }

    private static boolean isChainKeyActive(Minecraft minecraft) {
        return minecraft.player != null && minecraft.level != null && minecraft.screen == null && CHAIN_KEY.isDown()
                && !blastTargetKeySuppressed && pendingBlastTargetMode == null;
    }

    private static boolean isChainKeyPhysicallyDown(Minecraft minecraft) {
        InputConstants.Key key = CHAIN_KEY.getKey();
        long window = minecraft.getWindow().getWindow();
        if (key.getType() == InputConstants.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(window, key.getValue()) == GLFW.GLFW_PRESS;
        }
        if (key.getType() == InputConstants.Type.KEYSYM) {
            return key.getValue() != GLFW.GLFW_KEY_UNKNOWN && InputConstants.isKeyDown(window, key.getValue());
        }
        return CHAIN_KEY.isDown();
    }

    private static void renderCurrentMode(GuiGraphics graphics, Minecraft minecraft) {
        Component text = modeText(clientMode);
        int width = minecraft.font.width(text);
        renderModeFrame(graphics, 12 + width, 18);
        graphics.drawString(minecraft.font, text, 8, 8, 0xFFFFFFFF);
    }

    private static void renderAllModes(GuiGraphics graphics, Minecraft minecraft) {
        ChainMode[] modes = ChainMode.values();
        int width = 0;
        for (ChainMode mode : modes) {
            width = Math.max(width, minecraft.font.width(modeText(mode)));
        }

        int lineHeight = minecraft.font.lineHeight;
        int right = 12 + width;
        renderModeFrame(graphics, right, 12 + modes.length * lineHeight);
        for (int index = 0; index < modes.length; index++) {
            ChainMode mode = modes[index];
            if (mode == clientMode) {
                graphics.fill(7, 7 + index * lineHeight, right - 2,
                        7 + (index + 1) * lineHeight, 0x80536C5E);
            }
            int color = mode == clientMode ? 0xFFFFD475 : 0xFFFFFFFF;
            graphics.drawString(minecraft.font, modeText(mode), 8, 8 + index * lineHeight, color);
        }
    }

    private static void renderModeFrame(GuiGraphics graphics, int right, int bottom) {
        graphics.fill(4, 4, right, bottom, 0xD02D3834);
        graphics.renderOutline(4, 4, right - 4, bottom - 4, 0xFF8FAFA2);
        graphics.fill(5, 5, 7, bottom - 1, 0xFFE1BA6B);
    }

    private static Component modeText(ChainMode mode) {
        Component name = Component.translatable(mode.translationKey());
        return switch (mode) {
            case NORMAL -> Component.translatable("hud.veinminerplus.mode", name, estimatedCount);
            case USE_BLOCK -> Component.translatable("hud.veinminerplus.mode", name, interactionEstimate());
            case XRAY -> XrayClientState.hasSelection() ? name
                    : Component.translatable("hud.veinminerplus.xray_empty", name);
            default -> name;
        };
    }

    private static Object interactionEstimate() {
        if (estimatedBlock != null && Config.isClientBlockBlacklisted(estimatedBlock.defaultBlockState())) {
            return 0;
        }
        if (estimatedContainer || estimatedOrigin == null || estimatedBlock.defaultBlockState().isAir()) {
            return estimatedInteractionCount;
        }
        var player = Minecraft.getInstance().player;
        return player != null && (!player.getMainHandItem().isEmpty() || !player.getOffhandItem().isEmpty())
                ? "?" : 0;
    }

    private static void updateEstimatedChainCount(Minecraft minecraft) {
        if (minecraft.level == null || !(minecraft.hitResult instanceof BlockHitResult hit)) {
            estimatedLevel = null;
            estimatedOrigin = null;
            estimatedBlock = null;
            estimatedCount = 0;
            estimatedInteractionCount = 0;
            estimatedContainer = false;
            estimatedFaceAxis = null;
            return;
        }

        BlockPos origin = hit.getBlockPos();
        Block target = minecraft.level.getBlockState(origin).getBlock();
        Direction.Axis faceAxis = hit.getDirection().getAxis();
        if (minecraft.level == estimatedLevel && origin.equals(estimatedOrigin)
                && target == estimatedBlock && faceAxis == estimatedFaceAxis) {
            return;
        }

        estimatedLevel = minecraft.level;
        estimatedOrigin = origin.immutable();
        estimatedBlock = target;
        estimatedFaceAxis = faceAxis;
        estimatedCount = 0;
        estimatedInteractionCount = 0;
        estimatedContainer = false;
        if (target.defaultBlockState().isAir()
                || Config.isClientBlockBlacklisted(minecraft.level.getBlockState(origin))) {
            return;
        }

        int limit = Math.min(Math.max(1, clientNormalLimit), 4096);
        estimatedCount = countConnected(minecraft.level, estimatedOrigin, target, limit);
        BlockEntity blockEntity = minecraft.level.getBlockEntity(estimatedOrigin);
        estimatedContainer = blockEntity instanceof Container
                || minecraft.level.getBlockState(estimatedOrigin).getMenuProvider(minecraft.level, estimatedOrigin) != null
                || minecraft.level.getCapability(Capabilities.ItemHandler.BLOCK, estimatedOrigin, null) != null;
        if (!estimatedContainer) {
            return;
        }
        estimatedInteractionCount = countConnected(minecraft.level, estimatedOrigin, target, limit);
    }

    private static int countConnected(Level level, BlockPos origin, Block target, int limit) {
        ArrayDeque<BlockPos> frontier = new ArrayDeque<>();
        Set<BlockPos> seen = new HashSet<>();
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
                        BlockPos candidate = center.offset(x, y, z);
                        if (seen.add(candidate) && level.hasChunkAt(candidate)
                                && level.getBlockState(candidate).is(target)
                                && !Config.isClientBlockBlacklisted(level.getBlockState(candidate))) {
                            frontier.addLast(candidate);
                            count++;
                        }
                    }
                }
            }
        }
        return count;
    }
}
