package com.extrarawstyle.veinminerplus;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;

final class Replacement {
    static final int BACKPACK = -2;

    // A job remembers slot numbers only. Never keep a detached backpack or an old stack alive.
    private int inventorySlot = -1;
    private int backpackSlot = -1;

    static boolean selectable(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof ItemBlock;
    }

    static ItemStack target(EntityPlayer player, int slot) {
        if (slot < 0 || slot >= player.inventory.mainInventory.size()) {
            return ItemStack.EMPTY;
        }
        ItemStack stack = player.inventory.mainInventory.get(slot);
        if (!selectable(stack)) {
            return ItemStack.EMPTY;
        }
        ItemStack target = stack.copy();
        target.setCount(1);
        return target;
    }

    static int findSlot(EntityPlayer player, ItemStack target) {
        if (target.isEmpty()) {
            return -1;
        }
        for (int slot = 0; slot < player.inventory.mainInventory.size(); slot++) {
            if (usableSlot(player, target, slot)) return slot;
        }
        return -1;
    }

    private static boolean usableSlot(EntityPlayer player, ItemStack target, int slot) {
        ItemStack stack = player.inventory.mainInventory.get(slot);
        return ItemStack.areItemsEqual(stack, target) && ItemStack.areItemStackTagsEqual(stack, target)
                && (slot != player.inventory.currentItem || player.isCreative());
    }

    private int resolveSlot(EntityPlayer player, ItemStack target) {
        if (inventorySlot < 0 || inventorySlot >= player.inventory.mainInventory.size()
                || !usableSlot(player, target, inventorySlot)) {
            inventorySlot = findSlot(player, target);
        }
        return inventorySlot;
    }

    private BackpackMaterial resolveBackpack(EntityPlayer player, ItemStack target) {
        BackpackMaterial material = BackpackMaterial.find(player, target, backpackSlot);
        backpackSlot = material == null ? -1 : material.slot;
        return material;
    }

    ItemStack find(EntityPlayer player, ItemStack target) {
        int slot = resolveSlot(player, target);
        if (slot >= 0) return player.inventory.mainInventory.get(slot);
        if (!selectable(target)) return ItemStack.EMPTY;
        BackpackMaterial material = resolveBackpack(player, target);
        return material == null ? ItemStack.EMPTY : material.inventory.getStackInSlot(material.slot);
    }

    static boolean matches(IBlockState state, ItemStack target) {
        return state.getBlock() == ((ItemBlock) target.getItem()).getBlock()
                && (!target.getHasSubtypes() || state.getBlock().damageDropped(state) == target.getMetadata());
    }

    static boolean canPlace(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack stack) {
        Block block = ((ItemBlock) stack.getItem()).getBlock();
        AxisAlignedBB box = block.getDefaultState().getCollisionBoundingBox(world, pos);
        return player.canPlayerEdit(pos, EnumFacing.UP, stack)
                && (box == Block.NULL_AABB || world.checkNoEntityCollision(box.offset(pos)));
    }

    boolean place(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack target) {
        if (!selectable(target) || !world.isBlockModifiable(player, pos)
                || !world.getBlockState(pos).getBlock().isReplaceable(world, pos)
                || !player.canPlayerEdit(pos, EnumFacing.UP, target)) {
            return false;
        }
        if (player.isCreative()) return placeBlock(world, player, pos, target);
        int slot = resolveSlot(player, target);
        if (slot < 0) {
            BackpackMaterial material = resolveBackpack(player, target);
            return material != null && material.use(player, target, () -> placeBlock(world, player, pos, target));
        }
        ItemStack stack = player.inventory.mainInventory.get(slot);
        if (!placeBlock(world, player, pos, target)) return false;
        stack.shrink(1);
        player.inventory.markDirty();
        return true;
    }

    private static boolean placeBlock(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack target) {
        ItemBlock item = (ItemBlock) target.getItem();
        Block block = item.getBlock();
        if (!world.mayPlace(block, pos, false, EnumFacing.UP, player)) {
            return false;
        }
        IBlockState state = block.getStateForPlacement(world, pos, EnumFacing.UP, 0.5F, 0.5F, 0.5F,
                item.getMetadata(target.getMetadata()), player, EnumHand.MAIN_HAND);

        // ItemBlock.onItemUse reads the hand. Use its stack-aware placement hook and keep Forge's rollback.
        ArrayList<BlockSnapshot> snapshots = new ArrayList<>();
        ArrayList<BlockSnapshot> previous = world.capturedBlockSnapshots;
        boolean capturing = world.captureBlockSnapshots;
        world.capturedBlockSnapshots = snapshots;
        world.captureBlockSnapshots = true;
        boolean placed;
        try {
            placed = item.placeBlockAt(target.copy(), player, world, pos, EnumFacing.UP, 0.5F, 0.5F, 0.5F, state);
        } finally {
            world.captureBlockSnapshots = capturing;
            world.capturedBlockSnapshots = previous;
        }
        if (!placed || !matches(world.getBlockState(pos), target) || placementCanceled(player, snapshots)) {
            boolean restoring = world.restoringBlockSnapshots;
            world.restoringBlockSnapshots = true;
            try {
                for (int i = snapshots.size() - 1; i >= 0; i--) {
                    snapshots.get(i).restore(true, false);
                }
            } finally {
                world.restoringBlockSnapshots = restoring;
            }
            return false;
        }
        for (BlockSnapshot snapshot : snapshots) {
            BlockPos changed = snapshot.getPos();
            IBlockState current = world.getBlockState(changed);
            if (!current.getBlock().hasTileEntity(current)) {
                current.getBlock().onBlockAdded(world, changed, current);
            }
            world.markAndNotifyBlock(changed, null, snapshot.getReplacedBlock(), current, snapshot.getFlag());
        }
        SoundType sound = block.getSoundType(state, world, pos, player);
        world.playSound(player, pos, sound.getPlaceSound(), SoundCategory.BLOCKS,
                (sound.getVolume() + 1.0F) / 2.0F, sound.getPitch() * 0.8F);
        player.addStat(StatList.getObjectUseStats(item));
        return true;
    }

    private static boolean placementCanceled(EntityPlayerMP player, List<BlockSnapshot> snapshots) {
        if (snapshots.isEmpty()) return false;
        if (snapshots.size() == 1) {
            return ForgeEventFactory.onPlayerBlockPlace(player, snapshots.get(0), EnumFacing.UP, EnumHand.MAIN_HAND)
                    .isCanceled();
        }
        return ForgeEventFactory.onPlayerMultiBlockPlace(player, snapshots, EnumFacing.UP, EnumHand.MAIN_HAND)
                .isCanceled();
    }
}
