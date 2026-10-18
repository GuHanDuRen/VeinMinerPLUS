package com.extrarawstyle.veinminerplus;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;

public final class BlastDropSettings {
    private static final String TAG = "veinminerplusBlastDropTargets";

    private BlastDropSettings() {
    }

    static long parseTarget(String text) {
        if (!text.matches("[0-9]+[kKmM]?")) {
            return -1L;
        }
        long multiplier = 1L;
        char suffix = text.charAt(text.length() - 1);
        if (suffix == 'k' || suffix == 'K') {
            multiplier = 1000L;
        } else if (suffix == 'm' || suffix == 'M') {
            multiplier = 1000000L;
        }
        String digits = multiplier == 1L ? text : text.substring(0, text.length() - 1);
        try {
            return Math.multiplyExact(Long.parseLong(digits), multiplier);
        } catch (NumberFormatException | ArithmeticException invalid) {
            return -1L;
        }
    }

    public static long getTarget(EntityPlayer player, ChainMode mode) {
        requireBlast(mode);
        return Math.max(0L, player.getEntityData().getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG)
                .getCompoundTag(TAG).getLong(mode.name()));
    }

    public static void setTarget(EntityPlayer player, ChainMode mode, long target) {
        requireBlast(mode);
        if (target < 0L) {
            throw new IllegalArgumentException("Blast drop target cannot be negative");
        }
        NBTTagCompound data = player.getEntityData();
        NBTTagCompound persisted = data.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        NBTTagCompound targets = persisted.getCompoundTag(TAG);
        targets.setLong(mode.name(), target);
        persisted.setTag(TAG, targets);
        data.setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
    }

    static void copy(EntityPlayer original, EntityPlayer player) {
        NBTTagCompound originalPersisted = original.getEntityData()
                .getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        if (originalPersisted.hasKey(TAG, 10)) {
            NBTTagCompound data = player.getEntityData();
            NBTTagCompound persisted = data.getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
            persisted.setTag(TAG, originalPersisted.getCompoundTag(TAG).copy());
            data.setTag(EntityPlayer.PERSISTED_NBT_TAG, persisted);
        }
    }

    private static void requireBlast(ChainMode mode) {
        if (mode == null || !mode.isBlast()) {
            throw new IllegalArgumentException("Drop targets are only available for blast modes");
        }
    }
}
