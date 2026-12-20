package com.extrarawstyle.veinminerplus;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.items.CapabilityItemHandler;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

final class BackpackMaterial {
    final IItemHandler inventory;
    final int slot;

    private BackpackMaterial(IItemHandler inventory, int slot) {
        this.inventory = inventory;
        this.slot = slot;
    }

    static boolean hasBackpack(EntityPlayer player) {
        return search(player, bag -> bag) != null;
    }

    static BackpackMaterial find(EntityPlayer player, ItemStack target, int preferredSlot) {
        return search(player, bag -> find(bag.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, null),
                target, preferredSlot));
    }

    private static <T> T search(EntityPlayer player, Function<ItemStack, T> check) {
        for (int i = 0; i < player.inventory.getSizeInventory(); i++) {
            ItemStack bag = player.inventory.getStackInSlot(i);
            if (!isBackpack(bag)) continue;
            T result = check.apply(bag);
            if (result != null) return result;
        }
        IItemHandler equipped = Loader.isModLoaded("baubles") ? AeStorageCompat.getBaubles(player) : null;
        if (equipped != null) {
            for (int i = 0; i < equipped.getSlots(); i++) {
                ItemStack bag = equipped.getStackInSlot(i);
                if (!isBackpack(bag)) continue;
                T result = check.apply(bag);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static boolean isBackpack(ItemStack bag) {
        if (bag.isEmpty()) return false;
        ResourceLocation id = bag.getItem().getRegistryName();
        return id != null && id.getResourceDomain().equals("retro_sophisticated_backpacks")
                && id.getResourcePath().startsWith("backpack_");
    }

    private static boolean matches(ItemStack stack, ItemStack target) {
        return ItemStack.areItemsEqual(stack, target) && ItemStack.areItemStackTagsEqual(stack, target);
    }

    private static BackpackMaterial find(IItemHandler inventory, ItemStack target, int preferredSlot) {
        if (inventory != null && preferredSlot >= 0 && preferredSlot < inventory.getSlots()
                && matches(inventory.getStackInSlot(preferredSlot), target)
                && matches(inventory.extractItem(preferredSlot, 1, true), target)) {
            return new BackpackMaterial(inventory, preferredSlot);
        }
        return find(inventory, target);
    }

    static BackpackMaterial find(IItemHandler inventory, ItemStack target) {
        if (inventory == null) return null;
        for (int i = 0; i < inventory.getSlots(); i++) {
            if (matches(inventory.getStackInSlot(i), target)
                    && matches(inventory.extractItem(i, 1, true), target)) {
                return new BackpackMaterial(inventory, i);
            }
        }
        return null;
    }

    boolean use(EntityPlayer player, ItemStack target, BooleanSupplier place) {
        ItemStack taken = inventory.extractItem(slot, 1, false);
        if (taken.isEmpty()) return false;
        boolean placed = false;
        try {
            placed = matches(taken, target) && place.getAsBoolean();
            return placed;
        } finally {
            if (!placed) {
                ItemStack remainder = inventory.insertItem(slot, taken, false);
                if (!remainder.isEmpty()) ItemHandlerHelper.giveItemToPlayer(player, remainder);
            }
        }
    }
}
