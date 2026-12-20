package com.extrarawstyle.veinminerplus;

import com.mojang.brigadier.exceptions.CommandSyntaxException;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.ForgeConfigSpec;

public final class ClientConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    public static final ForgeConfigSpec.BooleanValue CUSTOM_STARTUP_ANIMATION = BUILDER
            .translation("config.veinminerplus.custom_startup_animation")
            .comment("Replace the Forge startup anvil with the bundled animation. Requires a game restart.")
            .define("customStartupAnimation", true);

    static final ForgeConfigSpec.BooleanValue GAMMA_OVERRIDE = BUILDER
            .translation("config.veinminerplus.gamma_override")
            .comment("Enable gamma override and simulated night vision.")
            .define("gammaOverride", false);

    private static final ForgeConfigSpec.ConfigValue<String> LAST_REPLACEMENT = BUILDER
            .translation("config.veinminerplus.last_replacement")
            .comment("Last block selected for region replacement.")
            .define("lastReplacement", "");

    static final ForgeConfigSpec SPEC = BUILDER.build();

    static ItemStack lastReplacement() {
        String saved = LAST_REPLACEMENT.get();
        if (saved.isEmpty()) return ItemStack.EMPTY;
        try {
            ItemStack target = ItemStack.of(TagParser.parseTag(saved));
            return Replacement.selectable(target) ? target : ItemStack.EMPTY;
        } catch (CommandSyntaxException ignored) {
            return ItemStack.EMPTY;
        }
    }

    static void rememberReplacement(ItemStack target) {
        if (!Replacement.selectable(target)) return;
        LAST_REPLACEMENT.set(target.save(new CompoundTag()).toString());
        SPEC.save();
    }

    static boolean toggleGammaOverride() {
        boolean enabled = !GAMMA_OVERRIDE.get();
        GAMMA_OVERRIDE.set(enabled);
        SPEC.save();
        return enabled;
    }

    private ClientConfig() {
    }
}
