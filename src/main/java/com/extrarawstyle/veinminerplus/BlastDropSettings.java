package com.extrarawstyle.veinminerplus;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;

final class BlastDropSettings {
    private static final String TARGETS_TAG = "veinminerplusBlastDropTargets";

    private BlastDropSettings() {
    }

    static long parseTarget(String text) {
        if (!text.matches("[0-9]+[kKmM]?")) {
            return -1L;
        }
        long multiplier = switch (text.charAt(text.length() - 1)) {
            case 'k', 'K' -> 1000L;
            case 'm', 'M' -> 1_000_000L;
            default -> 1L;
        };
        String digits = multiplier == 1L ? text : text.substring(0, text.length() - 1);
        try {
            return Math.multiplyExact(Long.parseLong(digits), multiplier);
        } catch (NumberFormatException | ArithmeticException exception) {
            return -1L;
        }
    }

    static long getTarget(Player player, ChainMode mode) {
        return getTarget(player.getPersistentData(), mode);
    }

    static long getTarget(CompoundTag data, ChainMode mode) {
        return mode.isBlast() ? Math.max(0L, data.getCompound(TARGETS_TAG).getLong(mode.name())) : 0L;
    }

    static void setTarget(Player player, ChainMode mode, long target) {
        setTarget(player.getPersistentData(), mode, target);
    }

    static void setTarget(CompoundTag data, ChainMode mode, long target) {
        if (!mode.isBlast() || target < 0L) {
            return;
        }
        CompoundTag targets = data.getCompound(TARGETS_TAG);
        targets.putLong(mode.name(), target);
        data.put(TARGETS_TAG, targets);
    }

    static void copy(Player original, Player replacement) {
        CompoundTag data = original.getPersistentData();
        if (data.contains(TARGETS_TAG)) {
            replacement.getPersistentData().put(TARGETS_TAG, data.getCompound(TARGETS_TAG).copy());
        }
    }
}
