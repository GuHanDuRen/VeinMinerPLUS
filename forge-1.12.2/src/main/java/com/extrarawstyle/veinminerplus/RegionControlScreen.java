package com.extrarawstyle.veinminerplus;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * Region control panel, split into two columns.
 *
 * <p>Left: the six corner coordinates (A then B, X/Y/Z each) with an apply
 * button that submits the box again. Right: the actions (start with pause on
 * obstruction, start with auto skip, pause, clear). Corners are still normally
 * picked in the world with the chain key; the fields exist so a box can be
 * adjusted without walking back to it.</p>
 */
@SideOnly(Side.CLIENT)
public final class RegionControlScreen extends GuiScreen {
    /** Same bound the server enforces for world coordinates. */
    private static final int COORD_LIMIT = 30000000;
    private static final int PANEL_MARGIN = 16;
    private static final int COLUMN_GAP = 16;
    private static final int FIELD_GAP = 4;
    private static final int FIELD_HEIGHT = 18;
    private static final int BUTTON_HEIGHT = 20;
    private static final int CORNER_ROW_HEIGHT = 36;
    private static final int PANEL_COLOR = 0xC0101010;
    private static final int BORDER_COLOR = 0xFF3A3A3A;
    private static final int MUTED_TEXT_COLOR = 0xFFA0A0A0;
    private static final int PLACEHOLDER_COLOR = 0xFF606060;
    private static final int WARNING_COLOR = 0xFFFF8080;
    private static final String[] AXIS_LABELS = { "X", "Y", "Z" };

    private final String[] coordText = new String[6];
    private boolean coordinatesSeeded;

    private final List<GuiTextField> coordFields = new ArrayList<>();
    private GuiButton startPauseButton;
    private GuiButton startSkipButton;
    private GuiButton pauseButton;
    private GuiButton clearButton;
    private GuiButton applyButton;
    private GuiButton targetButton;
    private ItemStack target = ItemStack.EMPTY;
    private boolean hasBackpack;

    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int columnWidth;
    private int leftColumnX;
    private int rightColumnX;
    private int columnTop;
    private int contentTop;

    @Override
    public void initGui() {
        captureCoordinateText();
        if (!coordinatesSeeded) {
            seedCoordinates();
            coordinatesSeeded = true;
        }

        RegionPhase phase = RegionClientState.phase();
        panelWidth = Math.min(440, width - 16);
        columnWidth = (panelWidth - PANEL_MARGIN * 2 - COLUMN_GAP) / 2;
        int fieldWidth = (columnWidth - FIELD_GAP * 2) / 3;

        // The header wraps with the language and window width, so the columns
        // start below however many lines the status line actually needs.
        int statusLines = Math.max(1,
                fontRenderer.listFormattedStringToWidth(statusText(phase), panelWidth - PANEL_MARGIN * 2).size());
        int columnOffset = 24 + (statusLines + 1) * fontRenderer.FONT_HEIGHT + 8;
        int contentOffset = columnOffset + 13;

        panelHeight = contentOffset + 148;
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        columnTop = top + columnOffset;
        contentTop = top + contentOffset;
        leftColumnX = left + PANEL_MARGIN;
        rightColumnX = leftColumnX + columnWidth + COLUMN_GAP;

        coordFields.clear();
        for (int i = 0; i < 6; i++) {
            int axis = i % 3;
            int corner = i / 3;
            // Ids 5-10: the button list below uses 0-4.
            GuiTextField field = new GuiTextField(5 + i, fontRenderer,
                    leftColumnX + axis * (fieldWidth + FIELD_GAP),
                    contentTop + 11 + corner * CORNER_ROW_HEIGHT,
                    fieldWidth, FIELD_HEIGHT);
            field.setMaxStringLength(9);
            field.setValidator(text -> text.isEmpty() || "-".equals(text) || text.matches("-?\\d{1,8}"));
            field.setText(coordText[i]);
            coordFields.add(field);
        }

        buttonList.clear();
        boolean replace = VeinMinerPlusClient.clientMode == ChainMode.REPLACE;
        int actionY = contentTop + 11;
        int step = BUTTON_HEIGHT + (replace ? 2 : 4);
        startPauseButton = new GuiButton(0, rightColumnX, actionY, columnWidth, BUTTON_HEIGHT,
                startLabel(phase, "pause"));
        buttonList.add(startPauseButton);

        startSkipButton = new GuiButton(1, rightColumnX, actionY + step, columnWidth, BUTTON_HEIGHT,
                startLabel(phase, "skip"));
        buttonList.add(startSkipButton);

        pauseButton = new GuiButton(2, rightColumnX, actionY + 2 * step, columnWidth, BUTTON_HEIGHT,
                I18n.format("screen.veinminerplus.region.pause"));
        buttonList.add(pauseButton);

        clearButton = new GuiButton(3, rightColumnX, actionY + 3 * step, columnWidth, BUTTON_HEIGHT,
                I18n.format("screen.veinminerplus.region.clear"));
        buttonList.add(clearButton);

        applyButton = new GuiButton(4, leftColumnX, contentTop + 74, columnWidth, BUTTON_HEIGHT,
                I18n.format("screen.veinminerplus.region.apply"));
        buttonList.add(applyButton);

        if (replace) {
            hasBackpack = BackpackMaterial.hasBackpack(mc.player);
            target = VeinMinerPlusClient.clientConfig.lastReplacement();
            targetButton = new GuiButton(5, rightColumnX, actionY + 4 * step, columnWidth, BUTTON_HEIGHT, "");
            buttonList.add(targetButton);
        }
        buttonList.add(new GuiButton(11, leftColumnX, contentTop + 122,
                panelWidth - PANEL_MARGIN * 2, BUTTON_HEIGHT, I18n.format("gui.done")));

        refreshButtons(phase, parsedCoordinates());
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        switch (button.id) {
        case 0:
            sendControl(RegionAction.START, false);
            break;
        case 1:
            sendControl(RegionAction.START, true);
            break;
        case 2:
            sendControl(RegionAction.PAUSE, false);
            break;
        case 3:
            sendControl(RegionAction.CLEAR, false);
            break;
        case 4:
            applyCoordinates();
            break;
        case 5:
            mc.displayGuiScreen(new ReplacementPicker(this, this::selectTarget));
            break;
        default:
            mc.displayGuiScreen(null);
            break;
        }
    }

    private void selectTarget(int slot) {
        VeinMinerPlusClient.clientConfig.rememberReplacement(Replacement.target(mc.player, slot));
    }

    private void sendControl(int action, boolean autoSkip) {
        int targetSlot = -1;
        if (targetButton != null && action == RegionAction.START && RegionClientState.phase() != RegionPhase.PAUSED) {
            targetSlot = Replacement.findSlot(mc.player, target);
            if (targetSlot < 0) {
                if (!hasBackpack || target.isEmpty()) return;
                targetSlot = Replacement.BACKPACK;
            }
        }
        NetworkHandler.sendRegionControl(action, autoSkip, targetSlot,
                targetSlot == Replacement.BACKPACK ? target : ItemStack.EMPTY);
        if (action == RegionAction.CLEAR) {
            RegionClientState.clear();
        }
        mc.displayGuiScreen(null);
    }

    private void applyCoordinates() {
        int[] corners = parsedCoordinates();
        if (corners == null) {
            return;
        }
        NetworkHandler.sendRegionSelect(
                new BlockPos(corners[0], corners[1], corners[2]),
                new BlockPos(corners[3], corners[4], corners[5]));
        // Stay open: the server replies with CONFIRMED and the header updates,
        // which tells the player the box was accepted.
    }

    @Override
    public void updateScreen() {
        for (GuiTextField field : coordFields) {
            field.updateCursorCounter();
        }
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws java.io.IOException {
        super.mouseClicked(mouseX, mouseY, mouseButton);
        for (GuiTextField field : coordFields) {
            field.mouseClicked(mouseX, mouseY, mouseButton);
        }
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws java.io.IOException {
        // GUI-scale fields swallow their own keys first: a digit must land in
        // the focused box instead of firing a keybind.
        for (GuiTextField field : coordFields) {
            if (field.isFocused() && field.textboxKeyTyped(typedChar, keyCode)) {
                return;
            }
        }
        super.keyTyped(typedChar, keyCode);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        RegionPhase phase = RegionClientState.phase();
        int[] corners = parsedCoordinates();
        refreshButtons(phase, corners);

        drawDefaultBackground();
        drawRect(left, top, left + panelWidth, top + panelHeight, PANEL_COLOR);
        drawRect(left, top, left + panelWidth, top + 1, BORDER_COLOR);
        drawRect(left, top + panelHeight - 1, left + panelWidth, top + panelHeight, BORDER_COLOR);
        drawRect(left, top, left + 1, top + panelHeight, BORDER_COLOR);
        drawRect(left + panelWidth - 1, top, left + panelWidth, top + panelHeight, BORDER_COLOR);
        int dividerX = leftColumnX + columnWidth + COLUMN_GAP / 2;
        drawRect(dividerX, columnTop, dividerX + 1, contentTop + 122, BORDER_COLOR);

        drawStatus(phase);

        fontRenderer.drawString(I18n.format("screen.veinminerplus.region.coords"),
                leftColumnX, columnTop, MUTED_TEXT_COLOR);
        fontRenderer.drawString(I18n.format("screen.veinminerplus.region.menu"),
                rightColumnX, columnTop, MUTED_TEXT_COLOR);

        fontRenderer.drawString(I18n.format("screen.veinminerplus.region.corner_a"),
                leftColumnX, contentTop, MUTED_TEXT_COLOR);
        fontRenderer.drawString(I18n.format("screen.veinminerplus.region.corner_b"),
                leftColumnX, contentTop + CORNER_ROW_HEIGHT, MUTED_TEXT_COLOR);

        for (int i = 0; i < coordFields.size(); i++) {
            GuiTextField field = coordFields.get(i);
            // Axis hints live inside empty boxes so the row still reads as
            // X/Y/Z without spending a line of vertical space on a header.
            if (field.getText().isEmpty()) {
                fontRenderer.drawString(AXIS_LABELS[i % 3], field.x + 4, field.y + 5, PLACEHOLDER_COLOR);
            }
        }

        drawMessage(phase, corners);

        // Fields paint their own bordered box and value, so they come last.
        for (GuiTextField field : coordFields) {
            field.drawTextBox();
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    private void drawStatus(RegionPhase phase) {
        if (targetButton != null) {
            drawCenteredString(fontRenderer, I18n.format("screen.veinminerplus.replace.title"),
                    width / 2, top + 9, 0xFFFFFFFF);
        }
        int y = top + 24;
        for (String line : fontRenderer.listFormattedStringToWidth(statusText(phase),
                panelWidth - PANEL_MARGIN * 2)) {
            drawCenteredString(fontRenderer, line, width / 2, y, MUTED_TEXT_COLOR);
            y += fontRenderer.FONT_HEIGHT;
        }

        BlockPos pausedPos = RegionClientState.pausedPos();
        if (phase == RegionPhase.PAUSED && pausedPos != null) {
            drawCenteredString(fontRenderer, I18n.format("screen.veinminerplus.region.paused_at",
                    pausedPos.getX(), pausedPos.getY(), pausedPos.getZ()), width / 2, y, WARNING_COLOR);
        } else if (phase == RegionPhase.NONE) {
            drawCenteredString(fontRenderer, I18n.format("screen.veinminerplus.region.hint"),
                    width / 2, y, MUTED_TEXT_COLOR);
        }
    }

    private void drawMessage(RegionPhase phase, int[] corners) {
        String message;
        int color = MUTED_TEXT_COLOR;
        if (phase == RegionPhase.RUNNING) {
            message = I18n.format("screen.veinminerplus.region.locked");
        } else if (corners == null) {
            message = I18n.format("screen.veinminerplus.region.invalid");
            color = WARNING_COLOR;
        } else {
            message = I18n.format("screen.veinminerplus.region.volume",
                    String.format(java.util.Locale.ROOT, "%,d", volumeOf(corners)));
        }
        fontRenderer.drawString(fontRenderer.trimStringToWidth(message, columnWidth),
                leftColumnX, contentTop + 100, color);
    }

    private void refreshButtons(RegionPhase phase, int[] corners) {
        boolean hasRegion = phase == RegionPhase.CONFIRMED || phase == RegionPhase.RUNNING
                || phase == RegionPhase.PAUSED;
        boolean canStart = phase == RegionPhase.CONFIRMED || phase == RegionPhase.PAUSED;

        startPauseButton.displayString = startLabel(phase, "pause");
        if (targetButton != null) {
            boolean available = !target.isEmpty() && (hasBackpack || Replacement.findSlot(mc.player, target) >= 0);
            targetButton.enabled = phase == RegionPhase.CONFIRMED || phase == RegionPhase.NONE;
            String label = !targetButton.enabled ? I18n.format("screen.veinminerplus.replace.locked")
                    : target.isEmpty() ? I18n.format("screen.veinminerplus.replace.choose")
                    : available ? target.getDisplayName()
                    : I18n.format("screen.veinminerplus.replace.missing", target.getDisplayName());
            targetButton.displayString = fontRenderer.trimStringToWidth(label, columnWidth - 8);
            canStart &= phase == RegionPhase.PAUSED || available;
        }
        startPauseButton.enabled = canStart;
        startSkipButton.displayString = startLabel(phase, "skip");
        startSkipButton.enabled = canStart;
        pauseButton.enabled = phase == RegionPhase.RUNNING;
        clearButton.enabled = hasRegion;
        applyButton.enabled = phase != RegionPhase.RUNNING && corners != null;
    }

    private String startLabel(RegionPhase phase, String kind) {
        String key = phase == RegionPhase.PAUSED
                ? "screen.veinminerplus.region.resume_" + kind
                : "screen.veinminerplus.region.start_" + kind;
        return I18n.format(key);
    }

    private String statusText(RegionPhase phase) {
        return I18n.format("screen.veinminerplus.region.status", I18n.format(phase.translationKey()), sizeText());
    }

    /** Returns the six typed coordinates, or null when any cell is unusable. */
    private int[] parsedCoordinates() {
        if (coordFields.size() != 6) {
            return null;
        }
        int[] values = new int[6];
        for (int i = 0; i < 6; i++) {
            String raw = coordFields.get(i).getText().trim();
            if (raw.isEmpty()) {
                return null;
            }
            int value;
            try {
                value = Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                return null;
            }
            if (value < -COORD_LIMIT || value > COORD_LIMIT) {
                return null;
            }
            values[i] = value;
        }
        return values;
    }

    private static long volumeOf(int[] corners) {
        long width = Math.abs((long) corners[3] - corners[0]) + 1L;
        long height = Math.abs((long) corners[4] - corners[1]) + 1L;
        long depth = Math.abs((long) corners[5] - corners[2]) + 1L;
        double volume = (double) width * height * depth;
        return volume >= Long.MAX_VALUE ? Long.MAX_VALUE : (long) volume;
    }

    /** Keeps typed values across a window resize, which rebuilds the widgets. */
    private void captureCoordinateText() {
        if (coordFields.size() != 6) {
            return;
        }
        for (int i = 0; i < 6; i++) {
            coordText[i] = coordFields.get(i).getText();
        }
    }

    private void seedCoordinates() {
        BlockPos min = RegionClientState.activeMin();
        BlockPos max = RegionClientState.activeMax();
        if (min == null || max == null) {
            BlockPos corner = RegionClientState.firstCorner();
            if (corner == null && mc.player != null) {
                corner = new BlockPos(mc.player);
            }
            min = corner;
            max = corner;
        }
        coordText[0] = min == null ? "0" : Integer.toString(min.getX());
        coordText[1] = min == null ? "0" : Integer.toString(min.getY());
        coordText[2] = min == null ? "0" : Integer.toString(min.getZ());
        coordText[3] = max == null ? "0" : Integer.toString(max.getX());
        coordText[4] = max == null ? "0" : Integer.toString(max.getY());
        coordText[5] = max == null ? "0" : Integer.toString(max.getZ());
    }

    private String sizeText() {
        BlockPos min = RegionClientState.activeMin();
        BlockPos max = RegionClientState.activeMax();
        if (min == null || max == null) {
            return "-";
        }
        return (max.getX() - min.getX() + 1) + "x" + (max.getY() - min.getY() + 1)
                + "x" + (max.getZ() - min.getZ() + 1);
    }
}
