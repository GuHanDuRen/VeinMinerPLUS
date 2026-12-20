package com.extrarawstyle.veinminerplus;

import java.util.function.IntConsumer;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;

final class ReplacementPicker extends GuiScreen {
    private final GuiScreen parent;
    private final IntConsumer select;
    private final GuiButton[] slots = new GuiButton[36];

    ReplacementPicker(GuiScreen parent, IntConsumer select) {
        this.parent = parent;
        this.select = select;
    }

    @Override
    public void initGui() {
        for (int i = 0; i < slots.length; i++) {
            int slot = (i + 9) % 36;
            int x = width / 2 - 90 + i % 9 * 20;
            int y = height / 2 - 46 + i / 9 * 20 + (slot < 9 ? 5 : 0);
            slots[slot] = new GuiButton(slot, x, y, 20, 20, "");
            buttonList.add(slots[slot]);
        }
        buttonList.add(new GuiButton(36, width / 2 - 90, height / 2 + 46, 180, 20, I18n.format("gui.cancel")));
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id < slots.length) select.accept(button.id);
        mc.displayGuiScreen(parent);
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == 1) mc.displayGuiScreen(parent);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        for (int i = 0; i < slots.length; i++) {
            slots[i].enabled = Replacement.selectable(mc.player.inventory.getStackInSlot(i));
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
        drawCenteredString(fontRenderer, I18n.format("screen.veinminerplus.replace.choose"),
                width / 2, height / 2 - 63, 0xFFFFFFFF);
        ItemStack hovered = ItemStack.EMPTY;
        for (int i = 0; i < slots.length; i++) {
            GuiButton button = slots[i];
            ItemStack stack = mc.player.inventory.getStackInSlot(i);
            if (button.enabled) {
                itemRender.renderItemAndEffectIntoGUI(stack, button.x + 2, button.y + 2);
                itemRender.renderItemOverlays(fontRenderer, stack, button.x + 2, button.y + 2);
                if (button.isMouseOver()) hovered = stack;
            }
        }
        if (!hovered.isEmpty()) renderToolTip(hovered, mouseX, mouseY);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
