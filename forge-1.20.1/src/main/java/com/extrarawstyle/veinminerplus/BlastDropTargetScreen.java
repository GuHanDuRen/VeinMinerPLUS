package com.extrarawstyle.veinminerplus;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineLabel;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

final class BlastDropTargetScreen extends Screen {
    private final ChainMode mode;
    private String draft;
    private EditBox count;
    private Button done;
    private MultiLineLabel titleLabel = MultiLineLabel.EMPTY;
    private int panelX;
    private int panelY;
    private int panelWidth;

    BlastDropTargetScreen(ChainMode mode, long target) {
        super(Component.translatable("screen.veinminerplus.blast_target.title",
                Component.translatable(mode.translationKey())));
        this.mode = mode;
        this.draft = Long.toString(target);
    }

    @Override
    protected void init() {
        if (count != null) {
            draft = count.getValue();
        }
        panelWidth = Math.min(320, width - 24);
        panelX = (width - panelWidth) / 2;
        panelY = (height - 136) / 2;
        titleLabel = MultiLineLabel.create(font, title, panelWidth - 24);
        count = new EditBox(font, panelX + 12, panelY + 54, panelWidth - 24, 20,
                Component.translatable("screen.veinminerplus.blast_target.count"));
        count.setMaxLength(19);
        count.setFilter(value -> value.matches("[0-9]*[kKmM]?"));
        count.setValue(draft);
        count.setResponder(value -> done.active = parsedTarget() >= 0);
        addRenderableWidget(count);
        int buttonWidth = (panelWidth - 28) / 2;
        done = addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> save())
                .bounds(panelX + 12, panelY + 104, buttonWidth, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> onClose())
                .bounds(panelX + 16 + buttonWidth, panelY + 104, buttonWidth, 20).build());
        done.active = parsedTarget() >= 0;
        setInitialFocus(count);
    }

    private long parsedTarget() {
        return BlastDropSettings.parseTarget(count.getValue());
    }

    private void save() {
        long target = parsedTarget();
        if (target >= 0) {
            NetworkHandler.sendBlastDropTargetUpdate(mode, target);
            onClose();
        }
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            save();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics);
        super.render(graphics, mouseX, mouseY, partialTick);
        titleLabel.renderCentered(graphics, width / 2, panelY + 11, font.lineHeight, 0xFFFFFF);
        graphics.drawString(font, Component.translatable("screen.veinminerplus.blast_target.count"),
                panelX + 12, panelY + 40, 0xA0A0A0, false);
        graphics.drawString(font, Component.translatable("screen.veinminerplus.blast_target.disabled"),
                panelX + 12, panelY + 82, 0xA0A0A0, false);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
