package com.extrarawstyle.veinminerplus;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * Client-side state for the region selection mode.
 *
 * <p>The first confirmed corner is kept locally so the player gets a live
 * preview from it to the block under the crosshair. Once the server accepts a
 * selection the preview is dropped and the authoritative box is drawn until the
 * server reports the job finished.</p>
 */
@SideOnly(Side.CLIENT)
@Mod.EventBusSubscriber(modid = VeinMinerPlus.MODID, value = Side.CLIENT)
public final class RegionClientState {
    // A single vanilla line is one pixel wide, which disappears against terrain.
    // Drawing three nested boxes at slightly different insets reads as a thick
    // outline without depending on driver line-width support.
    private static final double[] OUTLINE_INSETS = { 0.0D, 0.02D, 0.04D };
    private static final int RED = 0xFFFF3030;
    private static final float LINEWIDTH = 3.0F;

    private static BlockPos firstCorner;
    private static BlockPos activeMin;
    private static BlockPos activeMax;
    private static BlockPos pausedPos;
    private static RegionPhase phase = RegionPhase.NONE;

    private RegionClientState() {
    }

    static BlockPos firstCorner() {
        return firstCorner;
    }

    static void begin(BlockPos corner) {
        firstCorner = corner.toImmutable();
    }

    static void clearFirstCorner() {
        firstCorner = null;
    }

    static RegionPhase phase() {
        return phase;
    }

    static void clear() {
        firstCorner = null;
        activeMin = null;
        activeMax = null;
        pausedPos = null;
        phase = RegionPhase.NONE;
    }

    static BlockPos pausedPos() {
        return pausedPos;
    }

    static BlockPos activeMin() {
        return activeMin;
    }

    static BlockPos activeMax() {
        return activeMax;
    }

    static void setActiveRegion(RegionPhase newPhase, BlockPos min, BlockPos max, BlockPos paused) {
        phase = newPhase;
        pausedPos = paused == null ? null : paused.toImmutable();
        if (newPhase.showBox() && min != null && max != null) {
            activeMin = min.toImmutable();
            activeMax = max.toImmutable();
            firstCorner = null;
        } else {
            activeMin = null;
            activeMax = null;
        }
    }

    @SubscribeEvent
    public static void onRenderWorld(RenderWorldLastEvent event) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.world == null || minecraft.player == null
                || VeinMinerPlusClient.clientMode != ChainMode.REGION) {
            return;
        }
        if (firstCorner == null && activeMin == null) {
            return;
        }

        double viewX = minecraft.getRenderManager().viewerPosX;
        double viewY = minecraft.getRenderManager().viewerPosY;
        double viewZ = minecraft.getRenderManager().viewerPosZ;
        GlStateManager.pushMatrix();
        GlStateManager.translate(-viewX, -viewY, -viewZ);
        GlStateManager.disableTexture2D();
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);
        GlStateManager.glLineWidth(LINEWIDTH);
        try {
            if (activeMin != null && activeMax != null) {
                drawBox(activeMin, activeMax);
            }
            if (firstCorner != null) {
                BlockPos preview = aimedPos(minecraft);
                drawBox(firstCorner, preview == null ? firstCorner : preview);
            }
        } finally {
            GlStateManager.glLineWidth(1.0F);
            GlStateManager.disableBlend();
            GlStateManager.enableDepth();
            GlStateManager.enableTexture2D();
            GlStateManager.popMatrix();
        }
    }

    private static BlockPos aimedPos(Minecraft minecraft) {
        RayTraceResult hit = minecraft.objectMouseOver;
        if (hit == null || hit.typeOfHit != RayTraceResult.Type.BLOCK) {
            return null;
        }
        return hit.getBlockPos().toImmutable();
    }

    private static void drawBox(BlockPos first, BlockPos second) {
        int minX = Math.min(first.getX(), second.getX());
        int minY = Math.min(first.getY(), second.getY());
        int minZ = Math.min(first.getZ(), second.getZ());
        int maxX = Math.max(first.getX(), second.getX());
        int maxY = Math.max(first.getY(), second.getY());
        int maxZ = Math.max(first.getZ(), second.getZ());

        float red = ((RED >> 16) & 255) / 255.0F;
        float green = ((RED >> 8) & 255) / 255.0F;
        float blue = (RED & 255) / 255.0F;

        for (double inset : OUTLINE_INSETS) {
            AxisAlignedBB box = new AxisAlignedBB(
                    minX + inset, minY + inset, minZ + inset,
                    maxX + 1 - inset, maxY + 1 - inset, maxZ + 1 - inset);
            RenderGlobal.drawSelectionBoundingBox(box, red, green, blue, 1.0F);
        }
    }
}
