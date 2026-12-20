package com.extrarawstyle.veinminerplus;

import org.lwjgl.glfw.GLFW;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid = VeinMinerPlus.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class VeinMinerPlusClientEvents {
    private VeinMinerPlusClientEvents() {
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        Config.resetClientBlacklist();
        VeinMinerPlusClient.resetBlastDropTargetRequest();
        RegionClientState.clear();
    }

    @SubscribeEvent
    public static void onPlayerClone(ClientPlayerNetworkEvent.Clone event) {
        RegionClientState.clear();
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (VeinMinerPlusClient.handleWhitelistSelectionKey(event.getKey(), event.getScanCode(), event.getAction())) {
            return;
        }

        if (event.getAction() == GLFW.GLFW_PRESS && VeinMinerPlusClient.GAMMA_OVERRIDE_KEY
                .isActiveAndMatches(InputConstants.getKey(event.getKey(), event.getScanCode()))) {
            VeinMinerPlusClient.toggleGammaOverride();
        }

        if (VeinMinerPlusClient.isAeStorageBypassKey(event.getKey(), event.getScanCode())) {
            VeinMinerPlusClient.syncKeyState();
        }

        if (VeinMinerPlusClient.COPY_BLOCK_ID_KEY.matches(event.getKey(), event.getScanCode())) {
            if (event.getAction() == GLFW.GLFW_PRESS) {
                VeinMinerPlusClient.copyBlockId();
            }
            return;
        }

        if (VeinMinerPlusClient.COPY_ORE_TAGS_KEY.matches(event.getKey(), event.getScanCode())) {
            if (event.getAction() == GLFW.GLFW_PRESS) {
                VeinMinerPlusClient.copyOreTags();
            }
            return;
        }

        if (VeinMinerPlusClient.XRAY_KEY.matches(event.getKey(), event.getScanCode())) {
            Minecraft minecraft = Minecraft.getInstance();
            if (event.getAction() == GLFW.GLFW_PRESS && minecraft.player != null
                    && minecraft.level != null && minecraft.screen == null) {
                if (VeinMinerPlusClient.isXrayMode()) {
                    minecraft.setScreen(new XraySelectionScreen());
                } else {
                    VeinMinerPlusClient.setClientMode(ChainMode.XRAY);
                    NetworkHandler.sendModeChange(VeinMinerPlusClient.clientMode);
                    minecraft.player.displayClientMessage(Component.translatable("message.veinminerplus.xray_switched"), true);
                }
            }
            return;
        }

        if (VeinMinerPlusClient.REGION_MENU_KEY.matches(event.getKey(), event.getScanCode())) {
            if (event.getAction() == GLFW.GLFW_PRESS) {
                VeinMinerPlusClient.openRegionControlScreen();
            }
            return;
        }

        if (!VeinMinerPlusClient.CHAIN_KEY.matches(event.getKey(), event.getScanCode())) {
            return;
        }

        if (event.getAction() == GLFW.GLFW_RELEASE) {
            VeinMinerPlusClient.releaseKeyState();
            return;
        }
        if (event.getAction() == GLFW.GLFW_PRESS) {
            VeinMinerPlusClient.syncKeyState();
        }
    }

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (event.getAction() == GLFW.GLFW_PRESS && VeinMinerPlusClient.GAMMA_OVERRIDE_KEY
                .isActiveAndMatches(InputConstants.Type.MOUSE.getOrCreate(event.getButton()))) {
            VeinMinerPlusClient.toggleGammaOverride();
        }
    }

    @SubscribeEvent(receiveCanceled = true)
    public static void onMouseScroll(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (event.getScrollDelta() == 0.0D || minecraft.player == null
                || minecraft.level == null || minecraft.screen != null) {
            return;
        }

        NetworkHandler.sendBlastStop();
        if (event.isCanceled() || !VeinMinerPlusClient.isModeSelectorOpen()) {
            return;
        }

        int direction = event.getScrollDelta() > 0.0D ? -1 : 1;
        VeinMinerPlusClient.setClientMode(ChainMode.cycle(VeinMinerPlusClient.clientMode, direction));
        NetworkHandler.sendModeChange(VeinMinerPlusClient.clientMode);
        event.setCanceled(true);
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        VeinMinerPlusClient.renderBlastRadiusReductionNotice(event.getGuiGraphics());
        VeinMinerPlusClient.renderModeMenu(event.getGuiGraphics());
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            VeinMinerPlusClient.tickBlastRadiusReductionNotice();
            VeinMinerPlusClient.restorePendingWhitelistSelection();
            XrayClientState.tick(Minecraft.getInstance());
            VeinMinerPlusClient.syncKeyState();
        }
    }

    @SubscribeEvent
    public static void onRenderLevel(RenderLevelStageEvent event) {
        XrayClientState.render(event);
        RegionClientState.render(event);
    }
}
