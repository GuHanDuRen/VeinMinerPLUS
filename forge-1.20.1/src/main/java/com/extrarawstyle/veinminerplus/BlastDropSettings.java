package com.extrarawstyle.veinminerplus;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.player.Player;

final class BlastDropSettings {
    private static final String DATA_KEY = "veinminerplusBlastDropTargets";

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
        if (!mode.isBlast()) {
            return 0;
        }
        return Math.max(0, player.getPersistentData().getCompound(DATA_KEY).getLong(mode.name()));
    }

    static void setTarget(Player player, ChainMode mode, long target) {
        if (!mode.isBlast() || target < 0) {
            return;
        }
        CompoundTag targets = player.getPersistentData().getCompound(DATA_KEY);
        targets.putLong(mode.name(), target);
        player.getPersistentData().put(DATA_KEY, targets);
    }

    static void copy(Player original, Player replacement) {
        if (original.getPersistentData().contains(DATA_KEY)) {
            replacement.getPersistentData().put(DATA_KEY, original.getPersistentData().getCompound(DATA_KEY).copy());
        }
    }
}
