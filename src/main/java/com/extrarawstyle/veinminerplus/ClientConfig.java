package com.extrarawstyle.veinminerplus;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.common.ModConfigSpec;

public final class ClientConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue CUSTOM_STARTUP_ANIMATION = BUILDER
            .translation("config.veinminerplus.custom_startup_animation")
            .comment("Replace the NeoForge startup fox with the bundled animation. Requires a game restart.")
            .define("customStartupAnimation", true);

    static final ModConfigSpec.BooleanValue GAMMA_OVERRIDE = BUILDER
            .translation("config.veinminerplus.gamma_override")
            .comment("Enable gamma override and simulated night vision.")
            .define("gammaOverride", false);

    private static final ModConfigSpec.ConfigValue<String> LAST_REPLACEMENT = BUILDER
            .translation("config.veinminerplus.last_replacement")
            .comment("Last block selected for region replacement.")
            .define("lastReplacement", "");

    static final ModConfigSpec SPEC = BUILDER.build();

    static ItemStack lastReplacement(HolderLookup.Provider registries) {
        String saved = LAST_REPLACEMENT.get();
        if (saved.isEmpty()) return ItemStack.EMPTY;
        try {
            ItemStack target = ItemStack.parseOptional(registries, TagParser.parseTag(saved));
            return Replacement.selectable(target) ? target : ItemStack.EMPTY;
        } catch (CommandSyntaxException ignored) {
            return ItemStack.EMPTY;
        }
    }

    static void rememberReplacement(ItemStack target, HolderLookup.Provider registries) {
        if (!Replacement.selectable(target)) return;
        LAST_REPLACEMENT.set(target.save(registries).toString());
        SPEC.save();
    }

    static boolean toggleGammaOverride() {
        boolean enabled = !GAMMA_OVERRIDE.getAsBoolean();
        GAMMA_OVERRIDE.set(enabled);
        SPEC.save();
        return enabled;
    }

    private ClientConfig() {
    }
}
