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

import org.lwjgl.opengl.GL11;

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
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.fml.loading.FMLPaths;

final class XrayClientState {
    static final int SLOT_COUNT = 9;
    static final int DEFAULT_COLOR = 0xFF5555;
    private static final int[] DEFAULT_COLORS = {
            0xFFAA00, 0xFF5555, 0xFFFF55, 0x55FF55, 0x55FFFF, 0x5599FF, 0xAA55FF, 0xFF55AA, 0xFFFFFF
    };
    static final int DEFAULT_SEARCH_RADIUS = 48;
    static final int MIN_SEARCH_RADIUS = 1;
    static final int MAX_SEARCH_RADIUS = 128;
    private static final int CHUNKS_PER_TICK = 2;
    private static final int MAX_RENDERED_BLOCKS = 2048;

    private static final RenderType XRAY_RENDER_TYPE = XrayDepthTest.createLines();

    // Vanilla lines re-enable depth testing when the batch is drawn, even if it was disabled while queuing vertices.
    private static final class XrayDepthTest extends RenderStateShard.DepthTestStateShard {
        private XrayDepthTest() {
            super("always", GL11.GL_ALWAYS);
        }

        static RenderType createLines() {
            return RenderType.create("veinminerplus_xray_outline", DefaultVertexFormat.POSITION_COLOR_NORMAL,
                    VertexFormat.Mode.LINES, RenderType.SMALL_BUFFER_SIZE, false, false,
                    RenderType.CompositeState.builder()
                            .setShaderState(RENDERTYPE_LINES_SHADER)
                            .setLineState(new LineStateShard(OptionalDouble.empty()))
                            .setCullState(NO_CULL)
                            .setDepthTestState(new XrayDepthTest())
                            .setWriteMaskState(COLOR_WRITE)
                            .createCompositeState(false));
        }

        @Override
        public void setupRenderState() {
            RenderSystem.disableDepthTest();
        }

        @Override
        public void clearRenderState() {
            RenderSystem.enableDepthTest();
        }
    }

    private static int searchRadius = DEFAULT_SEARCH_RADIUS;
    private static int chunkRadius = chunksForRadius(searchRadius);
    private static List<BlockPos> chunkOffsets = createChunkOffsets(chunkRadius);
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
        loadSelection();
        return searchRadius;
    }

    private static void setSearchRadius(int radius) {
        int boundedRadius = Math.max(MIN_SEARCH_RADIUS, Math.min(MAX_SEARCH_RADIUS, radius));
        if (searchRadius == boundedRadius) {
            return;
        }
        searchRadius = boundedRadius;
        chunkRadius = chunksForRadius(searchRadius);
        chunkOffsets = createChunkOffsets(chunkRadius);
        invalidateScan();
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
                JsonArray slots;
                if (saved.isJsonObject()) {
                    JsonObject settings = saved.getAsJsonObject();
                    setSearchRadius(readSearchRadius(settings.get("searchRadius")));
                    slots = settings.getAsJsonArray("selection");
                } else {
                    slots = saved.getAsJsonArray();
                }
                for (JsonElement element : slots) {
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
            } catch (NumberFormatException | ArithmeticException ignored) {
                // Ignore an invalid range without discarding the saved slots.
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

        MATCHES_BY_CHUNK.keySet().removeIf(key -> {
            int x = (int) (key >> 32);
            int z = (int) (key & 0xffffffffL);
            return Math.abs(x - centerChunkX) > chunkRadius || Math.abs(z - centerChunkZ) > chunkRadius;
        });
    }

    private static void scanChunk(Minecraft minecraft, int chunkX, int chunkZ) {
        long key = chunkKey(chunkX, chunkZ);
        LevelChunk chunk = minecraft.level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (chunk == null) {
            MATCHES_BY_CHUNK.remove(key);
            return;
        }

        List<BlockPos> matches = new ArrayList<>();
        chunk.findBlocks(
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
        // AFTER_LEVEL receives a PoseStack that already contains the projection
        // matrix in Forge 1.20.1, so world coordinates would be projected twice
        // and land off-screen. AFTER_PARTICLES hands out the camera-rotated world
        // stack, the same one vanilla uses for block outlines.
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES
                || !VeinMinerPlusClient.isXrayMode() || SELECTED_BLOCK_COLORS.isEmpty()) {
            return;
        }

        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || minecraft.player == null) {
            return;
        }

        Vec3 cameraPosition = event.getCamera().getPosition();
        PoseStack pose = event.getPoseStack();
        MultiBufferSource.BufferSource buffers = minecraft.renderBuffers().bufferSource();
        int rendered = 0;
        try {
            for (List<BlockPos> matches : MATCHES_BY_CHUNK.values()) {
                for (BlockPos pos : matches) {
                    if (rendered >= MAX_RENDERED_BLOCKS) {
                        break;
                    }
                    if (!withinRadius(minecraft, pos)) {
                        continue;
                    }
                    LevelChunk chunk = minecraft.level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
                    if (chunk == null) {
                        continue;
                    }
                    BlockState state = chunk.getBlockState(pos);
                    if (!SELECTED_BLOCK_COLORS.containsKey(state.getBlock()) || Config.isClientBlockBlacklisted(state)) {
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

    private static int chunksForRadius(int radius) {
        return (radius + 15) >> 4;
    }

    private static List<BlockPos> createChunkOffsets(int chunkRadius) {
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
