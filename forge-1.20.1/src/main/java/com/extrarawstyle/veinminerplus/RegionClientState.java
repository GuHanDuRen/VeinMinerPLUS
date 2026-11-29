package com.extrarawstyle.veinminerplus;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;

/**
 * Client-side state for the region selection mode.
 *
 * <p>The first confirmed corner is kept locally so the player gets a live
 * preview from it to the block under the crosshair. Once the server accepts a
 * selection the preview is dropped and the authoritative box is drawn until the
 * server reports the job finished.</p>
 */
final class RegionClientState {
    // A single vanilla line is one pixel wide, which disappears against terrain.
    // Drawing three nested boxes at slightly different insets reads as a thick
    // outline without depending on glLineWidth, which core-profile drivers may
    // ignore.
    private static final double[] OUTLINE_INSETS = { 0.0D, 0.02D, 0.04D };
    private static final int RED = 0xFFFF3030;
    // The vanilla line type carries the full CompositeState (lines shader, line
    // state, layering, write mask) that a batch flush needs; depth testing is
    // switched off around the batch so the outline shows through terrain.
    private static final RenderType REGION_RENDER_TYPE = RenderType.lines();

    private static BlockPos firstCorner;
    private static BlockPos activeMin;
    private static BlockPos activeMax;
    private static BlockPos pausedPos;
    private static RegionPhase phase = RegionPhase.NONE;

    private RegionClientState() {
    }

    static boolean begin(BlockPos corner) {
        firstCorner = corner.immutable();
        return true;
    }

    static BlockPos firstCorner() {
        return firstCorner;
    }

    static RegionPhase phase() {
        return phase;
    }

    static void clearFirstCorner() {
        firstCorner = null;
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
        pausedPos = paused == null ? null : paused.immutable();
        if (newPhase.showBox() && min != null && max != null) {
            activeMin = min.immutable();
            activeMax = max.immutable();
            firstCorner = null;
        } else {
            activeMin = null;
            activeMax = null;
        }
    }

    static void render(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        // Stage.AFTER_LEVEL does NOT hand out the camera-rotated world stack in
        // Forge 1.20.1: GameRenderer dispatches that stage with a PoseStack that
        // already has the projection matrix baked in, and renderLineBox bakes the
        // pose into the vertices before BufferUploader applies the projection
        // again. The doubled projection is what sent the outline to infinity.
        // AFTER_PARTICLES receives the same world stack vanilla uses for its own
        // block outline, and runs late enough to sit on top of the level.
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES
                || minecraft.level == null || minecraft.player == null
                || VeinMinerPlusClient.clientMode != ChainMode.REGION) {
            return;
        }
        if (firstCorner == null && activeMin == null) {
            return;
        }

        Vec3 cameraPosition = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        RenderSystem.disableDepthTest();
        try {
            if (activeMin != null && activeMax != null) {
                drawBox(pose, buffers, activeMin, activeMax, cameraPosition);
            }
            if (firstCorner != null) {
                BlockPos preview = aimedPos(minecraft);
                // No aimed block means no second corner yet; drawing the box to
                // itself only produced a cube glued to the camera.
                if (preview != null) {
                    drawBox(pose, buffers, firstCorner, preview, cameraPosition);
                }
            }
        } finally {
            buffers.endBatch(REGION_RENDER_TYPE);
            RenderSystem.enableDepthTest();
        }
    }

    private static BlockPos aimedPos(Minecraft minecraft) {
        // A miss is still a BlockHitResult in 1.20.1, carrying a mid-air position
        // along the look ray. Only a real block hit may extend the preview.
        if (!(minecraft.hitResult instanceof BlockHitResult hit)
                || hit.getType() != HitResult.Type.BLOCK) {
            return null;
        }
        return hit.getBlockPos().immutable();
    }

    private static void drawBox(PoseStack pose, MultiBufferSource buffers, BlockPos first, BlockPos second,
            Vec3 cameraPosition) {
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
            pose.pushPose();
            try {
                pose.translate(minX - cameraPosition.x, minY - cameraPosition.y, minZ - cameraPosition.z);
                LevelRenderer.renderLineBox(pose, buffers.getBuffer(REGION_RENDER_TYPE),
                        inset, inset, inset,
                        maxX - minX + 1 - inset, maxY - minY + 1 - inset, maxZ - minZ + 1 - inset,
                        red, green, blue, 1.0F);
            } finally {
                pose.popPose();
            }
        }
    }
}
