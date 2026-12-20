package com.extrarawstyle.veinminerplus;

import java.io.File;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.common.config.Property;

final class ClientConfig {
    private final Configuration config;
    private final Property gammaOverride;
    private final Property lastReplacement;

    ClientConfig(File file) {
        config = new Configuration(file);
        gammaOverride = config.get(Configuration.CATEGORY_CLIENT, "gammaOverride", false,
                "Enable gamma override and simulated night vision.");
        lastReplacement = config.get(Configuration.CATEGORY_CLIENT, "lastReplacement", "",
                "Last block selected for region replacement.");
    }

    ItemStack lastReplacement() {
        String saved = lastReplacement.getString();
        if (saved.isEmpty()) return ItemStack.EMPTY;
        try {
            ItemStack target = new ItemStack(JsonToNBT.getTagFromJson(saved));
            return Replacement.selectable(target) ? target : ItemStack.EMPTY;
        } catch (NBTException ignored) {
            return ItemStack.EMPTY;
        }
    }

    void rememberReplacement(ItemStack target) {
        if (!Replacement.selectable(target)) return;
        lastReplacement.set(target.writeToNBT(new NBTTagCompound()).toString());
        config.save();
    }

    boolean isGammaOverrideEnabled() {
        return gammaOverride.getBoolean();
    }

    void setGammaOverride(boolean enabled) {
        gammaOverride.set(enabled);
        config.save();
    }
}
