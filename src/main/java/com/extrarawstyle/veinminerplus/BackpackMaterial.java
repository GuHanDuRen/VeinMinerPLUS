package com.extrarawstyle.veinminerplus;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.EntityCapability;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.ItemHandlerHelper;

record BackpackMaterial(IItemHandler inventory, int slot) {
    static boolean hasBackpack(Player player) {
        return search(player, bag -> bag) != null;
    }

    static BackpackMaterial find(Player player, ItemStack target, int preferredSlot) {
        return search(player, bag -> find(bag.getCapability(Capabilities.ItemHandler.ITEM), target, preferredSlot));
    }

    private static <T> T search(Player player, Function<ItemStack, T> check) {
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack bag = player.getInventory().getItem(i);
            if (!isBackpack(bag)) continue;
            T result = check.apply(bag);
            if (result != null) return result;
        }
        IItemHandler equipped = equippedCurios(player);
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
        var id = BuiltInRegistries.ITEM.getKey(bag.getItem());
        return id.getNamespace().equals("sophisticatedbackpacks") && id.getPath().endsWith("backpack");
    }

    private static final EntityCapability<IItemHandler, Void> CURIOS = EntityCapability.createVoid(
            ResourceLocation.fromNamespaceAndPath("curios", "item_handler"), IItemHandler.class);

    private static IItemHandler equippedCurios(Player player) {
        return ModList.get().isLoaded("curios") ? player.getCapability(CURIOS) : null;
    }

    private static BackpackMaterial find(IItemHandler inventory, ItemStack target, int preferredSlot) {
        if (inventory != null && preferredSlot >= 0 && preferredSlot < inventory.getSlots()
                && ItemStack.isSameItemSameComponents(inventory.getStackInSlot(preferredSlot), target)
                && ItemStack.isSameItemSameComponents(inventory.extractItem(preferredSlot, 1, true), target)) {
            return new BackpackMaterial(inventory, preferredSlot);
        }
        return find(inventory, target);
    }

    static BackpackMaterial find(IItemHandler inventory, ItemStack target) {
        if (inventory == null) return null;
        for (int i = 0; i < inventory.getSlots(); i++) {
            if (ItemStack.isSameItemSameComponents(inventory.getStackInSlot(i), target)
                    && ItemStack.isSameItemSameComponents(inventory.extractItem(i, 1, true), target)) {
                return new BackpackMaterial(inventory, i);
            }
        }
        return null;
    }

    boolean use(Player player, ItemStack target, BooleanSupplier place) {
        ItemStack taken = inventory.extractItem(slot, 1, false);
        if (taken.isEmpty()) return false;
        boolean placed = false;
        try {
            placed = ItemStack.isSameItemSameComponents(taken, target) && place.getAsBoolean();
            return placed;
        } finally {
            if (!placed) {
                ItemStack remainder = inventory.insertItem(slot, taken, false);
                if (!remainder.isEmpty()) ItemHandlerHelper.giveItemToPlayer(player, remainder);
            }
        }
    }
}
