package com.extrarawstyle.veinminerplus;

import java.io.IOException;
import java.util.List;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import org.lwjgl.input.Keyboard;

public final class BlastDropTargetScreen extends GuiScreen {
    private final ChainMode mode;
    private String draft;
    private GuiTextField targetField;
    private GuiButton doneButton;
    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private List<String> titleLines;
    private List<String> hintLines;

    public BlastDropTargetScreen(ChainMode mode, long target) {
        this.mode = mode;
        draft = Long.toString(target);
    }

    @Override
    public void initGui() {
        if (targetField != null) {
            draft = targetField.getText();
        }
        Keyboard.enableRepeatEvents(true);
        panelWidth = Math.min(300, width - 20);
        titleLines = fontRenderer.listFormattedStringToWidth(I18n.format(
                "screen.veinminerplus.blast_target.title", I18n.format(mode.translationKey())), panelWidth - 24);
        hintLines = fontRenderer.listFormattedStringToWidth(
                I18n.format("screen.veinminerplus.blast_target.disabled"), panelWidth - 24);
        panelHeight = 110 + (titleLines.size() + hintLines.size()) * (fontRenderer.FONT_HEIGHT + 2);
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        int fieldY = top + 30 + titleLines.size() * (fontRenderer.FONT_HEIGHT + 2);
        targetField = new GuiTextField(0, fontRenderer, left + 13, fieldY, panelWidth - 26, 20);
        targetField.setMaxStringLength(19);
        targetField.setValidator(text -> text.matches("[0-9]*[kKmM]?"));
        targetField.setText(draft);
        targetField.setFocused(true);
        buttonList.clear();
        int buttonWidth = (panelWidth - 32) / 2;
        doneButton = new GuiButton(0, left + 12, top + panelHeight - 32, buttonWidth, 20,
                I18n.format("gui.done"));
        buttonList.add(doneButton);
        buttonList.add(new GuiButton(1, left + panelWidth - 12 - buttonWidth, top + panelHeight - 32,
                buttonWidth, 20, I18n.format("gui.cancel")));
        doneButton.enabled = parsedTarget() >= 0L;
    }

    private long parsedTarget() {
        return BlastDropSettings.parseTarget(targetField.getText());
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id == 0) {
            long target = parsedTarget();
            if (target < 0L) {
                return;
            }
            NetworkHandler.sendBlastTarget(mode, target);
        }
        mc.displayGuiScreen(null);
    }

    @Override
    protected void keyTyped(char character, int keyCode) throws IOException {
        if (keyCode == Keyboard.KEY_ESCAPE) {
            mc.displayGuiScreen(null);
        } else if (keyCode == Keyboard.KEY_RETURN || keyCode == Keyboard.KEY_NUMPADENTER) {
            actionPerformed(doneButton);
        } else {
            targetField.textboxKeyTyped(character, keyCode);
            doneButton.enabled = parsedTarget() >= 0L;
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int button) throws IOException {
        targetField.mouseClicked(mouseX, mouseY, button);
        super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public void updateScreen() {
        targetField.updateCursorCounter();
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawDefaultBackground();
        int y = top + 12;
        for (String line : titleLines) {
            drawCenteredString(fontRenderer, line, width / 2, y, 0xFFFFFF);
            y += fontRenderer.FONT_HEIGHT + 2;
        }
        fontRenderer.drawString(I18n.format("screen.veinminerplus.blast_target.count"),
                left + 13, targetField.y - 13, 0xFFFFFF);
        targetField.drawTextBox();
        y = targetField.y + 27;
        for (String line : hintLines) {
            fontRenderer.drawString(line, left + 13, y, 0xA0A0A0);
            y += fontRenderer.FONT_HEIGHT + 2;
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
    }
}
