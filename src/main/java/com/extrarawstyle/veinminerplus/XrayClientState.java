package com.extrarawstyle.veinminerplus;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.fml.loading.FMLPaths;

final class XrayClientState {
    static final int SLOT_COUNT = 9;
    static final int DEFAULT_COLOR = 0xFF5555;
    private static final int[] DEFAULT_COLORS = {
            0xFFAA00, 0xFF5555, 0xFFFF55, 0x55FF55, 0x55FFFF, 0x5599FF, 0xAA55FF, 0xFF55AA, 0xFFFFFF
    };
    static final int MIN_SEARCH_RADIUS = 1;
    static final int MAX_SEARCH_RADIUS = 128;
    static final int DEFAULT_SEARCH_RADIUS = 48;
    private static final int CHUNKS_PER_TICK = 2;
    private static final int MAX_RENDERED_BLOCKS = 2048;

    private static final RenderType XRAY_RENDER_TYPE = RenderType.create("veinminerplus_xray_outline",
            DefaultVertexFormat.POSITION_COLOR_NORMAL, VertexFormat.Mode.LINES, RenderType.SMALL_BUFFER_SIZE,
            RenderType.CompositeState.builder()
                    .setShaderState(RenderStateShard.RENDERTYPE_LINES_SHADER)
                    .setLineState(new RenderStateShard.LineStateShard(OptionalDouble.of(2.0)))
                    .setCullState(RenderStateShard.NO_CULL)
                    // Apply this at draw time so terrain cannot hide the outline.
                    .setDepthTestState(new RenderStateShard.DepthTestStateShard("always", org.lwjgl.opengl.GL11.GL_ALWAYS) {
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

    private static int searchRadius = DEFAULT_SEARCH_RADIUS;
    private static List<BlockPos> chunkOffsets = createChunkOffsets(searchRadius);
    private static final List<Selection> SELECTION = new ArrayList<>();
    private static final Map<Block, Integer> SELECTED_BLOCK_COLORS = new HashMap<>();
    private static final Map<Long, List<BlockPos>> MATCHES_BY_CHUNK = new HashMap<>();
    private static boolean selectionLoaded;

    private static ClientLevel scanLevel;
    private static int nextChunkOffset;
    private static int centerChunkX;
    private static int centerChunkZ;
    private static int lastPlayerChunkX = Integer.MIN_VALUE;
    private static int lastPlayerChunkZ = Integer.MIN_VALUE;

    private XrayClientState() {
    }

    record Selection(ItemStack stack, int color) {
    }

    static int defaultColor(int index) {
        return DEFAULT_COLORS[index];
    }

    static int searchRadius() {
        return searchRadius;
    }

    private static void setSearchRadius(int radius) {
        int bounded = Math.clamp(radius, MIN_SEARCH_RADIUS, MAX_SEARCH_RADIUS);
        if (bounded != searchRadius) {
            searchRadius = bounded;
            chunkOffsets = createChunkOffsets(searchRadius);
            invalidateScan();
        }
    }

    static List<Selection> selection() {
        loadSelection();
        List<Selection> copy = new ArrayList<>(SLOT_COUNT);
        for (Selection entry : SELECTION) {
            copy.add(new Selection(entry.stack().copy(), entry.color()));
        }
        return copy;
    }

    static void setSelection(List<Selection> entries, int radius) {
        selectionLoaded = true;
        setSearchRadius(radius);
        applySelection(entries);
        saveSelection();
    }

    private static void applySelection(List<Selection> entries) {
        SELECTION.clear();
        SELECTED_BLOCK_COLORS.clear();
        for (int index = 0; index < SLOT_COUNT; index++) {
            Selection entry = index < entries.size() ? entries.get(index) : new Selection(ItemStack.EMPTY, defaultColor(index));
            Block block = blockForStack(entry.stack());
            boolean valid = block != null;
            int color = entry.color() & 0xFFFFFF;
            SELECTION.add(new Selection(valid ? entry.stack().copyWithCount(1) : ItemStack.EMPTY, color));
            if (valid) {
                SELECTED_BLOCK_COLORS.putIfAbsent(block, color);
            }
        }
        invalidateScan();
    }

    private static Path selectionFile() {
        return FMLPaths.CONFIGDIR.get().resolve("veinminerplus-xray.json");
    }

    private static void loadSelection() {
        if (selectionLoaded) {
            return;
        }
        selectionLoaded = true;
        List<Selection> entries = new ArrayList<>();
        Path file = selectionFile();
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file)) {
                JsonElement saved = JsonParser.parseReader(reader);
                JsonArray values;
                if (saved.isJsonObject()) {
                    JsonObject settings = saved.getAsJsonObject();
                    setSearchRadius(readSearchRadius(settings.get("searchRadius")));
                    values = settings.getAsJsonArray("selection");
                } else {
                    values = saved.getAsJsonArray();
                }
                for (JsonElement element : values) {
                    if (entries.size() >= SLOT_COUNT) {
                        break;
                    }
                    JsonObject value = element.getAsJsonObject();
                    ResourceLocation id = value.has("item") ? ResourceLocation.tryParse(value.get("item").getAsString()) : null;
                    ItemStack stack = id == null ? ItemStack.EMPTY : BuiltInRegistries.ITEM.get(id).getDefaultInstance();
                    int color = value.has("color") ? value.get("color").getAsInt() : defaultColor(entries.size());
                    // Old versions saved every untouched slot as red. Mark new saves so a custom red stays red.
                    if (!value.has("colorDefaultsVersion") && color == DEFAULT_COLOR) {
                        color = defaultColor(entries.size());
                    }
                    entries.add(new Selection(stack, color));
                }
            } catch (IOException | RuntimeException exception) {
                VeinMinerPlus.LOGGER.warn("Could not load x-ray selections from {}", file, exception);
            }
        }
        applySelection(entries);
    }

    private static int readSearchRadius(JsonElement value) {
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                return value.getAsBigDecimal().intValueExact();
            } catch (ArithmeticException | NumberFormatException ignored) {
                // Keep the block selection if the stored radius is invalid.
            }
        }
        return DEFAULT_SEARCH_RADIUS;
    }

    private static void saveSelection() {
        JsonArray values = new JsonArray();
        for (Selection entry : SELECTION) {
            JsonObject value = new JsonObject();
            if (!entry.stack().isEmpty()) {
                value.addProperty("item", BuiltInRegistries.ITEM.getKey(entry.stack().getItem()).toString());
            }
            value.addProperty("color", entry.color());
            value.addProperty("colorDefaultsVersion", 1);
            values.add(value);
        }
        JsonObject settings = new JsonObject();
        settings.addProperty("searchRadius", searchRadius);
        settings.add("selection", values);
        Path file = selectionFile();
        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file)) {
                new GsonBuilder().setPrettyPrinting().create().toJson(settings, writer);
            }
        } catch (IOException exception) {
            VeinMinerPlus.LOGGER.warn("Could not save x-ray selections to {}", file, exception);
        }
    }

    private static Block blockForStack(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        Block block = Block.byItem(stack.getItem());
        return block == Blocks.AIR ? null : block;
    }

    static boolean canAccept(ItemStack stack) {
        return blockForStack(stack) != null;
    }

    static boolean hasSelection() {
        loadSelection();
        return !SELECTED_BLOCK_COLORS.isEmpty();
    }

    static void tick(Minecraft minecraft) {
        if (!VeinMinerPlusClient.isXrayMode() || minecraft.level == null || minecraft.player == null
                || !hasSelection()) {
            invalidateScan();
            return;
        }

        int chunkX = minecraft.player.blockPosition().getX() >> 4;
        int chunkZ = minecraft.player.blockPosition().getZ() >> 4;
        if (minecraft.level != scanLevel || chunkX != lastPlayerChunkX || chunkZ != lastPlayerChunkZ) {
            scanLevel = minecraft.level;
            centerChunkX = chunkX;
            centerChunkZ = chunkZ;
            lastPlayerChunkX = chunkX;
            lastPlayerChunkZ = chunkZ;
            nextChunkOffset = 0;
            MATCHES_BY_CHUNK.clear();
        }

        // Keep revisiting chunks so descending, late chunk loads and new blocks refresh the results.
        for (int i = 0; i < CHUNKS_PER_TICK; i++) {
            BlockPos offset = chunkOffsets.get(nextChunkOffset);
            nextChunkOffset = (nextChunkOffset + 1) % chunkOffsets.size();
            scanChunk(minecraft, centerChunkX + offset.getX(), centerChunkZ + offset.getZ());
        }

        int chunkRadius = (searchRadius + 15) >> 4;
        MATCHES_BY_CHUNK.keySet().removeIf(key -> {
            int x = (int) (key >> 32);
            int z = (int) (key & 0xffffffffL);
            return Math.abs(x - centerChunkX) > chunkRadius || Math.abs(z - centerChunkZ) > chunkRadius;
        });
    }

    private static void scanChunk(Minecraft minecraft, int chunkX, int chunkZ) {
        long key = chunkKey(chunkX, chunkZ);
        if (!minecraft.level.hasChunkAt(new BlockPos(chunkX << 4, 0, chunkZ << 4))) {
            MATCHES_BY_CHUNK.remove(key);
            return;
        }

        List<BlockPos> matches = new ArrayList<>();
        minecraft.level.getChunk(chunkX, chunkZ).findBlocks(
                state -> SELECTED_BLOCK_COLORS.containsKey(state.getBlock())
                        && !Config.isClientBlockBlacklisted(state), (pos, state) -> {
                    if (matches.size() < MAX_RENDERED_BLOCKS && withinRadius(minecraft, pos)) {
                        matches.add(pos.immutable());
                    }
                });
        MATCHES_BY_CHUNK.put(key, matches);
    }

    private static boolean withinRadius(Minecraft minecraft, BlockPos pos) {
        return minecraft.player.blockPosition().distSqr(pos) <= (long) searchRadius * searchRadius;
    }

    static void render(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL
                || !VeinMinerPlusClient.isXrayMode() || SELECTED_BLOCK_COLORS.isEmpty()) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }

        Vec3 cameraPosition = event.getCamera().getPosition();
        // AFTER_LEVEL runs after vanilla has popped the world model-view matrix.
        PoseStack pose = new PoseStack();
        pose.mulPose(event.getModelViewMatrix());
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        int rendered = 0;
        try {
            for (List<BlockPos> matches : MATCHES_BY_CHUNK.values()) {
                for (BlockPos pos : matches) {
                    if (rendered >= MAX_RENDERED_BLOCKS) {
                        break;
                    }
                    if (!withinRadius(minecraft, pos) || !minecraft.level.hasChunkAt(pos)) {
                        continue;
                    }
                    BlockState state = minecraft.level.getBlockState(pos);
                    if (!SELECTED_BLOCK_COLORS.containsKey(state.getBlock())
                            || Config.isClientBlockBlacklisted(state)) {
                        continue;
                    }
                    rendered++;
                    pose.pushPose();
                    try {
                        pose.translate(pos.getX() - cameraPosition.x, pos.getY() - cameraPosition.y,
                                pos.getZ() - cameraPosition.z);
                        int color = colorForBlock(state.getBlock());
                        LevelRenderer.renderLineBox(pose, buffers.getBuffer(XRAY_RENDER_TYPE), 0, 0, 0, 1, 1, 1,
                                ((color >> 16) & 255) / 255.0F, ((color >> 8) & 255) / 255.0F,
                                (color & 255) / 255.0F, 1.0F);
                    } finally {
                        pose.popPose();
                    }
                }
                if (rendered >= MAX_RENDERED_BLOCKS) {
                    break;
                }
            }
        } finally {
            buffers.endBatch(XRAY_RENDER_TYPE);
        }
    }

    private static int colorForBlock(Block block) {
        return SELECTED_BLOCK_COLORS.getOrDefault(block, DEFAULT_COLOR);
    }

    static void invalidateScan() {
        scanLevel = null;
        MATCHES_BY_CHUNK.clear();
        nextChunkOffset = 0;
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xffffffffL);
    }

    private static List<BlockPos> createChunkOffsets(int radius) {
        int chunkRadius = (radius + 15) >> 4;
        List<BlockPos> offsets = new ArrayList<>();
        for (int x = -chunkRadius; x <= chunkRadius; x++) {
            for (int z = -chunkRadius; z <= chunkRadius; z++) {
                offsets.add(new BlockPos(x, 0, z));
            }
        }
        offsets.sort(Comparator.comparingLong(pos -> (long) pos.getX() * pos.getX() + (long) pos.getZ() * pos.getZ()));
        return List.copyOf(offsets);
    }
}
