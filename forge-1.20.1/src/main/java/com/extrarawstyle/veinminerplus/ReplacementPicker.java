package com.extrarawstyle.veinminerplus;

import java.util.function.IntConsumer;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

final class ReplacementPicker extends Screen {
    private final Screen parent;
    private final IntConsumer select;
    private final Button[] slots = new Button[36];

    ReplacementPicker(Screen parent, IntConsumer select) {
        super(Component.translatable("screen.veinminerplus.replace.choose"));
        this.parent = parent;
        this.select = select;
    }

    @Override
    protected void init() {
        for (int i = 0; i < slots.length; i++) {
            int slot = (i + 9) % 36;
            int x = width / 2 - 90 + i % 9 * 20;
            int y = height / 2 - 46 + i / 9 * 20 + (slot < 9 ? 5 : 0);
            slots[slot] = addRenderableWidget(Button.builder(Component.empty(), button -> {
                select.accept(slot);
                onClose();
            }).bounds(x, y, 20, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> onClose())
                .bounds(width / 2 - 90, height / 2 + 46, 180, 20).build());
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        for (int i = 0; i < slots.length; i++) {
            slots[i].active = Replacement.selectable(minecraft.player.getInventory().getItem(i));
        }
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 63, 0xFFFFFFFF);
        ItemStack hovered = ItemStack.EMPTY;
        for (int i = 0; i < slots.length; i++) {
            Button button = slots[i];
            ItemStack stack = minecraft.player.getInventory().getItem(i);
            if (button.active) {
                graphics.renderItem(stack, button.getX() + 2, button.getY() + 2);
                graphics.renderItemDecorations(font, stack, button.getX() + 2, button.getY() + 2);
                if (button.isHovered()) hovered = stack;
            }
        }
        if (!hovered.isEmpty()) graphics.renderTooltip(font, hovered, mouseX, mouseY);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
