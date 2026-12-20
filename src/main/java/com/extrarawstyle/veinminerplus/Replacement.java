package com.extrarawstyle.veinminerplus;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BedItem;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

final class Replacement {
    static final int BACKPACK = -2;

    // A job remembers slot numbers only. Never keep a detached backpack or an old stack alive.
    private int inventorySlot = -1;
    private int backpackSlot = -1;

    // One region position must not place a second block outside the selection.
    static boolean selectable(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof BlockItem
                && !(stack.getItem() instanceof DoubleHighBlockItem) && !(stack.getItem() instanceof BedItem);
    }

    static ItemStack target(Player player, int slot) {
        var items = player.getInventory().items;
        if (slot < 0 || slot >= items.size() || !selectable(items.get(slot))) {
            return ItemStack.EMPTY;
        }
        return items.get(slot).copyWithCount(1);
    }

    static int findSlot(Player player, ItemStack target) {
        if (target.isEmpty()) {
            return -1;
        }
        for (int slot = 0; slot < player.getInventory().items.size(); slot++) {
            if (usableSlot(player, target, slot)) return slot;
        }
        return -1;
    }

    private static boolean usableSlot(Player player, ItemStack target, int slot) {
        ItemStack stack = player.getInventory().items.get(slot);
        return ItemStack.isSameItemSameComponents(stack, target)
                && (slot != player.getInventory().selected || player.isCreative());
    }

    private int resolveSlot(Player player, ItemStack target) {
        if (inventorySlot < 0 || inventorySlot >= player.getInventory().items.size()
                || !usableSlot(player, target, inventorySlot)) {
            inventorySlot = findSlot(player, target);
        }
        return inventorySlot;
    }

    private BackpackMaterial resolveBackpack(Player player, ItemStack target) {
        BackpackMaterial material = BackpackMaterial.find(player, target, backpackSlot);
        backpackSlot = material == null ? -1 : material.slot();
        return material;
    }

    ItemStack find(Player player, ItemStack target) {
        int slot = resolveSlot(player, target);
        if (slot >= 0) return player.getInventory().items.get(slot);
        if (!selectable(target)) return ItemStack.EMPTY;
        BackpackMaterial material = resolveBackpack(player, target);
        return material == null ? ItemStack.EMPTY : material.inventory().getStackInSlot(material.slot());
    }

    static boolean matches(BlockState state, ItemStack target) {
        return state.is(((BlockItem) target.getItem()).getBlock());
    }

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
    }

    static boolean canPlace(ServerLevel level, ServerPlayer player, BlockPos pos, ItemStack stack) {
        BlockItem item = (BlockItem) stack.getItem();
        // The old block still occupies this cell. Do not let the context move up one block.
        BlockPlaceContext context = new BlockPlaceContext(level, player, InteractionHand.MAIN_HAND, stack, hit(pos)) {
            @Override public BlockPos getClickedPos() { return pos; }
        };
        BlockState state = item.getBlock().getStateForPlacement(context);
        return player.getAbilities().mayBuild && item.getBlock().isEnabled(level.enabledFeatures())
                && state != null && state.canSurvive(level, pos)
                && level.isUnobstructed(state, pos, CollisionContext.of(player));
    }

    boolean place(ServerLevel level, ServerPlayer player, BlockPos pos, ItemStack target) {
        if (!selectable(target) || !level.mayInteract(player, pos) || !level.getBlockState(pos).canBeReplaced()) {
            return false;
        }
        if (player.isCreative()) return placeBlock(level, player, pos, target);
        int slot = resolveSlot(player, target);
        if (slot < 0) {
            BackpackMaterial material = resolveBackpack(player, target);
            return material != null && material.use(player, target, () -> placeBlock(level, player, pos, target));
        }
        ItemStack stack = player.getInventory().items.get(slot);
        if (!placeBlock(level, player, pos, target)) return false;
        stack.shrink(1);
        player.getInventory().setChanged();
        return true;
    }

    private static boolean placeBlock(ServerLevel level, ServerPlayer player, BlockPos pos, ItemStack target) {
        // Keep one item in the placement copy so NeoForge never reports a destroyed main-hand item.
        ItemStack placement = target.copyWithCount(2);
        UseOnContext context = new UseOnContext(level, player, InteractionHand.MAIN_HAND, placement, hit(pos));
        return placement.useOn(context).consumesAction() && matches(level.getBlockState(pos), target);
    }
}
