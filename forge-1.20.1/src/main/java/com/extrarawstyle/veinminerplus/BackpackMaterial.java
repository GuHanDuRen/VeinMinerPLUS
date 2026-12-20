package com.extrarawstyle.veinminerplus;

import java.util.function.BooleanSupplier;
import java.util.function.Function;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;

record BackpackMaterial(IItemHandler inventory, int slot) {
    static boolean hasBackpack(Player player) {
        return search(player, bag -> bag) != null;
    }

    static BackpackMaterial find(Player player, ItemStack target, int preferredSlot) {
        return search(player, bag -> find(bag.getCapability(ForgeCapabilities.ITEM_HANDLER).resolve().orElse(null),
                target, preferredSlot));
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

    private static IItemHandler equippedCurios(Player player) {
        if (!ModList.get().isLoaded("curios")) return null;
        try {
            var api = Class.forName("top.theillusivec4.curios.api.CuriosApi");
            var curios = (LazyOptional<?>) api.getMethod("getCuriosInventory", LivingEntity.class).invoke(null, player);
            Object handler = curios.resolve().orElse(null);
            return handler == null ? null : (IItemHandler) Class.forName(
                    "top.theillusivec4.curios.api.type.capability.ICuriosItemHandler")
                    .getMethod("getEquippedCurios").invoke(handler);
        } catch (ReflectiveOperationException | LinkageError ignored) {
            return null;
        }
    }

    private static BackpackMaterial find(IItemHandler inventory, ItemStack target, int preferredSlot) {
        if (inventory != null && preferredSlot >= 0 && preferredSlot < inventory.getSlots()
                && ItemStack.isSameItemSameTags(inventory.getStackInSlot(preferredSlot), target)
                && ItemStack.isSameItemSameTags(inventory.extractItem(preferredSlot, 1, true), target)) {
            return new BackpackMaterial(inventory, preferredSlot);
        }
        return find(inventory, target);
    }

    static BackpackMaterial find(IItemHandler inventory, ItemStack target) {
        if (inventory == null) return null;
        for (int i = 0; i < inventory.getSlots(); i++) {
            if (ItemStack.isSameItemSameTags(inventory.getStackInSlot(i), target)
                    && ItemStack.isSameItemSameTags(inventory.extractItem(i, 1, true), target)) {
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
            placed = ItemStack.isSameItemSameTags(taken, target) && place.getAsBoolean();
            return placed;
        } finally {
            if (!placed) {
                ItemStack remainder = inventory.insertItem(slot, taken, false);
                if (!remainder.isEmpty()) ItemHandlerHelper.giveItemToPlayer(player, remainder);
            }
        }
    }
}
