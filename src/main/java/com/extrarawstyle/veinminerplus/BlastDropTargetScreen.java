package com.extrarawstyle.veinminerplus;

import org.lwjgl.glfw.GLFW;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

final class BlastDropTargetScreen extends Screen {
    private final ChainMode mode;
    private String draft;
    private EditBox target;
    private Button done;
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int fieldTop;

    BlastDropTargetScreen(ChainMode mode, long value) {
        super(Component.translatable("screen.veinminerplus.blast_target.title",
                Component.translatable(mode.translationKey())));
        this.mode = mode;
        this.draft = Long.toString(value);
    }

    @Override
    protected void init() {
        panelWidth = Math.min(320, width - 16);
        int titleHeight = font.split(title, panelWidth - 24).size() * font.lineHeight;
        panelHeight = titleHeight + 116;
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        fieldTop = top + titleHeight + 34;
        target = new EditBox(font, left + 12, fieldTop, panelWidth - 24, 20,
                Component.translatable("screen.veinminerplus.blast_target.count"));
        target.setMaxLength(19);
        target.setFilter(value -> value.matches("[0-9]*[kKmM]?"));
        target.setValue(draft);
        target.setResponder(value -> {
            draft = value;
            updateValidity();
        });
        addRenderableWidget(target);
        int buttonWidth = (panelWidth - 30) / 2;
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, button -> onClose())
                .bounds(left + 12, top + panelHeight - 32, buttonWidth, 20).build());
        done = addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> save())
                .bounds(left + 18 + buttonWidth, top + panelHeight - 32, buttonWidth, 20).build());
        updateValidity();
        setInitialFocus(target);
    }

    private void updateValidity() {
        boolean valid = BlastDropSettings.parseTarget(draft) >= 0L;
        done.active = valid;
        target.setTextColor(valid ? 0xE0E0E0 : 0xFF5555);
    }

    private void save() {
        if (done.active) {
            NetworkHandler.sendBlastTargetUpdate(mode, BlastDropSettings.parseTarget(draft));
            onClose();
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if ((keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) && done.active) {
            save();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int titleY = top + 12;
        for (var line : font.split(title, panelWidth - 24)) {
            graphics.drawCenteredString(font, line, width / 2, titleY, 0xFFFFFF);
            titleY += font.lineHeight;
        }
        graphics.drawString(font, Component.translatable("screen.veinminerplus.blast_target.count"),
                left + 12, fieldTop - 14, 0xA0A0A0);
        graphics.drawString(font, Component.translatable("screen.veinminerplus.blast_target.disabled"),
                left + 12, fieldTop + 28, 0xA0A0A0);
    }
}
