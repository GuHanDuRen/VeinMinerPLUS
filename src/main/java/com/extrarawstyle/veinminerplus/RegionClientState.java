package com.extrarawstyle.veinminerplus;

import java.util.OptionalDouble;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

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
    private static final float LINEWIDTH = 3.0F;

    private static final RenderType REGION_RENDER_TYPE = RenderType.create("veinminerplus_region_outline",
            DefaultVertexFormat.POSITION_COLOR_NORMAL, VertexFormat.Mode.LINES, RenderType.SMALL_BUFFER_SIZE,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                    .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.of(LINEWIDTH)))
                    .setCullState(RenderStateShard.NO_CULL)
                    // Draw through terrain so the selection is always visible.
                    .setDepthTestState(new RenderStateShard.DepthTestStateShard("always",
                            org.lwjgl.opengl.GL11.GL_ALWAYS) {
                        @Override
                        public void setupRenderState() {
                            RenderSystem.disableDepthTest();
                        }

                        @Override
                        public void clearRenderState() {
                            RenderSystem.enableDepthTest();
                        }
                    })
                    .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                    .createCompositeState(false));

    private static BlockPos firstCorner;
    private static BlockPos activeMin;
    private static BlockPos activeMax;
    private static BlockPos pausedPos;
    private static RegionPhase phase = RegionPhase.NONE;

    private RegionClientState() {
    }

    /** Stores the first corner and reports the dimension of the pending box. */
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
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL
                || minecraft.level == null || minecraft.player == null
                || VeinMinerPlusClient.clientMode != ChainMode.REGION) {
            return;
        }
        if (firstCorner == null && activeMin == null) {
            return;
        }

        Vec3 cameraPosition = event.getCamera().getPosition();
        PoseStack pose = new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        try {
            if (activeMin != null && activeMax != null) {
                drawBox(pose, buffers, activeMin, activeMax, cameraPosition);
            }
            if (firstCorner != null) {
                // Live preview from the first corner to the aimed block.
                BlockPos preview = aimedPos(minecraft);
                if (preview != null) {
                    drawBox(pose, buffers, firstCorner, preview, cameraPosition);
                } else {
                    drawBox(pose, buffers, firstCorner, firstCorner, cameraPosition);
                }
            }
        } finally {
            buffers.endBatch(REGION_RENDER_TYPE);
        }
    }

    private static BlockPos aimedPos(Minecraft minecraft) {
        if (!(minecraft.hitResult instanceof BlockHitResult hit)) {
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
