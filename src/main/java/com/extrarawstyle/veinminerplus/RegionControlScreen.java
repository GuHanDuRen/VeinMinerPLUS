package com.extrarawstyle.veinminerplus;

import java.util.Locale;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

/**
 * Region control panel, split into two columns.
 *
 * <p>Left: the six corner coordinates (A then B, X/Y/Z each) with an apply
 * button that submits the box again. Right: the actions (start with pause on
 * obstruction, start with auto skip, pause, clear). Corners are still normally
 * picked in the world with the chain key; the fields exist so a box can be
 * adjusted without walking back to it.</p>
 */
final class RegionControlScreen extends Screen {
    /** Same bound the server enforces for world coordinates. */
    private static final int COORD_LIMIT = 30_000_000;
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

    private EditBox[] coordFields = new EditBox[0];
    private Button startPauseButton;
    private Button startSkipButton;
    private Button pauseButton;
    private Button clearButton;
    private Button applyButton;
    private Button targetButton;
    private ItemStack target = ItemStack.EMPTY;
    private boolean hasBackpack;

    private int left;
    private int top;
    private int panelWidth;
    private int panelHeight;
    private int columnWidth;
    private int fieldWidth;
    private int leftColumnX;
    private int rightColumnX;
    private int columnTop;
    private int contentTop;

    RegionControlScreen() {
        super(Component.translatable(VeinMinerPlusClient.clientMode == ChainMode.REPLACE
                ? "screen.veinminerplus.replace.title" : "screen.veinminerplus.region.title"));
    }

    @Override
    protected void init() {
        captureCoordinateText();
        if (!coordinatesSeeded) {
            seedCoordinates();
            coordinatesSeeded = true;
        }

        RegionPhase phase = RegionClientState.phase();
        panelWidth = Math.min(440, width - 16);
        columnWidth = (panelWidth - PANEL_MARGIN * 2 - COLUMN_GAP) / 2;
        fieldWidth = (columnWidth - FIELD_GAP * 2) / 3;

        // The header wraps with the language and window width, so the columns
        // start below however many lines the status line actually needs.
        int statusLines = Math.max(1, font.split(statusComponent(phase), panelWidth - PANEL_MARGIN * 2).size());
        int columnOffset = 24 + (statusLines + 1) * font.lineHeight + 8;
        int contentOffset = columnOffset + 13;

        panelHeight = contentOffset + 148;
        left = (width - panelWidth) / 2;
        top = (height - panelHeight) / 2;
        columnTop = top + columnOffset;
        contentTop = top + contentOffset;
        leftColumnX = left + PANEL_MARGIN;
        rightColumnX = leftColumnX + columnWidth + COLUMN_GAP;

        buildCoordinateFields();
        buildButtons(phase);
    }

    private void buildCoordinateFields() {
        coordFields = new EditBox[6];
        for (int i = 0; i < 6; i++) {
            int axis = i % 3;
            int corner = i / 3;
            EditBox field = new EditBox(font,
                    leftColumnX + axis * (fieldWidth + FIELD_GAP),
                    contentTop + 11 + corner * CORNER_ROW_HEIGHT,
                    fieldWidth, FIELD_HEIGHT, Component.empty());
            field.setMaxLength(9);
            field.setFilter(text -> text.isEmpty() || "-".equals(text) || text.matches("-?\\d{1,8}"));
            field.setValue(coordText[i]);
            coordFields[i] = field;
            addRenderableWidget(field);
        }
    }

    private void buildButtons(RegionPhase phase) {
        boolean replace = VeinMinerPlusClient.clientMode == ChainMode.REPLACE;
        int actionY = contentTop + 11;
        int step = BUTTON_HEIGHT + (replace ? 2 : 4);
        startPauseButton = addRenderableWidget(Button.builder(startLabel(phase, "pause"),
                button -> sendControl(RegionAction.START, false))
                .bounds(rightColumnX, actionY, columnWidth, BUTTON_HEIGHT).build());

        startSkipButton = addRenderableWidget(Button.builder(startLabel(phase, "skip"),
                button -> sendControl(RegionAction.START, true))
                .bounds(rightColumnX, actionY + step, columnWidth, BUTTON_HEIGHT).build());

        pauseButton = addRenderableWidget(Button.builder(
                Component.translatable("screen.veinminerplus.region.pause"),
                button -> sendControl(RegionAction.PAUSE, false))
                .bounds(rightColumnX, actionY + 2 * step, columnWidth, BUTTON_HEIGHT).build());

        clearButton = addRenderableWidget(Button.builder(
                Component.translatable("screen.veinminerplus.region.clear"),
                button -> sendControl(RegionAction.CLEAR, false))
                .bounds(rightColumnX, actionY + 3 * step, columnWidth, BUTTON_HEIGHT).build());

        if (replace) {
            hasBackpack = BackpackMaterial.hasBackpack(minecraft.player);
            target = ClientConfig.lastReplacement(minecraft.player.registryAccess());
            targetButton = addRenderableWidget(Button.builder(Component.empty(), button ->
                    minecraft.setScreen(new ReplacementPicker(this, this::selectTarget)))
                    .bounds(rightColumnX, actionY + 4 * step, columnWidth, BUTTON_HEIGHT).build());
        }
        applyButton = addRenderableWidget(Button.builder(
                Component.translatable("screen.veinminerplus.region.apply"),
                button -> applyCoordinates())
                .bounds(leftColumnX, contentTop + 74, columnWidth, BUTTON_HEIGHT).build());

        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
                .bounds(leftColumnX, contentTop + 122, panelWidth - PANEL_MARGIN * 2, BUTTON_HEIGHT).build());
    }

    private void selectTarget(int slot) {
        ClientConfig.rememberReplacement(Replacement.target(minecraft.player, slot), minecraft.player.registryAccess());
    }

    private void sendControl(int action, boolean autoSkip) {
        int targetSlot = -1;
        if (targetButton != null && action == RegionAction.START && RegionClientState.phase() != RegionPhase.PAUSED) {
            targetSlot = Replacement.findSlot(minecraft.player, target);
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
        onClose();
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
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderBackground(graphics, mouseX, mouseY, partialTick);
        drawPanel(graphics);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        RegionPhase phase = RegionClientState.phase();
        int[] corners = parsedCoordinates();
        refreshButtons(phase, corners);

        super.render(graphics, mouseX, mouseY, partialTick);

        drawColumnHeaders(graphics);
        drawStatus(graphics, phase);
        drawCoordinateLabels(graphics);
        drawMessage(graphics, phase, corners);
    }

    private void drawPanel(GuiGraphics graphics) {
        graphics.fill(left, top, left + panelWidth, top + panelHeight, PANEL_COLOR);
        graphics.fill(left, top, left + panelWidth, top + 1, BORDER_COLOR);
        graphics.fill(left, top + panelHeight - 1, left + panelWidth, top + panelHeight, BORDER_COLOR);
        graphics.fill(left, top, left + 1, top + panelHeight, BORDER_COLOR);
        graphics.fill(left + panelWidth - 1, top, left + panelWidth, top + panelHeight, BORDER_COLOR);

        int dividerX = leftColumnX + columnWidth + COLUMN_GAP / 2;
        graphics.fill(dividerX, columnTop, dividerX + 1, contentTop + 122, BORDER_COLOR);
    }

    private void drawColumnHeaders(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable("screen.veinminerplus.region.coords"),
                leftColumnX, columnTop, MUTED_TEXT_COLOR, false);
        graphics.drawString(font, Component.translatable("screen.veinminerplus.region.menu"),
                rightColumnX, columnTop, MUTED_TEXT_COLOR, false);
    }

    private void drawStatus(GuiGraphics graphics, RegionPhase phase) {
        if (targetButton != null) {
            graphics.drawCenteredString(font, title, width / 2, top + 9, 0xFFFFFFFF);
        }
        int y = top + 24;
        for (var line : font.split(statusComponent(phase), panelWidth - PANEL_MARGIN * 2)) {
            graphics.drawCenteredString(font, line, width / 2, y, MUTED_TEXT_COLOR);
            y += font.lineHeight;
        }

        var pausedPos = RegionClientState.pausedPos();
        if (phase == RegionPhase.PAUSED && pausedPos != null) {
            graphics.drawCenteredString(font,
                    Component.translatable("screen.veinminerplus.region.paused_at",
                            pausedPos.getX(), pausedPos.getY(), pausedPos.getZ()),
                    width / 2, y, WARNING_COLOR);
        } else if (phase == RegionPhase.NONE) {
            graphics.drawCenteredString(font,
                    Component.translatable("screen.veinminerplus.region.hint"),
                    width / 2, y, MUTED_TEXT_COLOR);
        }
    }

    private void drawCoordinateLabels(GuiGraphics graphics) {
        graphics.drawString(font, Component.translatable("screen.veinminerplus.region.corner_a"),
                leftColumnX, contentTop, MUTED_TEXT_COLOR, false);
        graphics.drawString(font, Component.translatable("screen.veinminerplus.region.corner_b"),
                leftColumnX, contentTop + CORNER_ROW_HEIGHT, MUTED_TEXT_COLOR, false);

        // Axis hints live inside empty boxes so the row still reads as X/Y/Z
        // without spending a line of vertical space on a header.
        for (int i = 0; i < 6; i++) {
            if (coordFields[i].getValue().isEmpty()) {
                graphics.drawString(font, AXIS_LABELS[i % 3],
                        coordFields[i].getX() + 4, coordFields[i].getY() + 5,
                        PLACEHOLDER_COLOR, false);
            }
        }
    }

    private void drawMessage(GuiGraphics graphics, RegionPhase phase, int[] corners) {
        Component message;
        int color = MUTED_TEXT_COLOR;
        if (phase == RegionPhase.RUNNING) {
            message = Component.translatable("screen.veinminerplus.region.locked");
        } else if (corners == null) {
            message = Component.translatable("screen.veinminerplus.region.invalid");
            color = WARNING_COLOR;
        } else {
            message = Component.translatable("screen.veinminerplus.region.volume",
                    Component.literal(String.format(Locale.ROOT, "%,d", volumeOf(corners))));
        }
        graphics.drawString(font, font.plainSubstrByWidth(message.getString(), columnWidth),
                leftColumnX, contentTop + 100, color, false);
    }

    private void refreshButtons(RegionPhase phase, int[] corners) {
        boolean hasRegion = phase == RegionPhase.CONFIRMED || phase == RegionPhase.RUNNING
                || phase == RegionPhase.PAUSED;
        boolean canStart = phase == RegionPhase.CONFIRMED || phase == RegionPhase.PAUSED;

        if (targetButton != null) {
            boolean available = !target.isEmpty() && (hasBackpack || Replacement.findSlot(minecraft.player, target) >= 0);
            targetButton.active = phase == RegionPhase.CONFIRMED || phase == RegionPhase.NONE;
            targetButton.setMessage(!targetButton.active ? Component.translatable("screen.veinminerplus.replace.locked")
                    : target.isEmpty() ? Component.translatable("screen.veinminerplus.replace.choose")
                    : available ? target.getHoverName()
                    : Component.translatable("screen.veinminerplus.replace.missing", target.getHoverName()));
            canStart &= phase == RegionPhase.PAUSED || available;
        }
        startPauseButton.setMessage(startLabel(phase, "pause"));
        startPauseButton.active = canStart;
        startSkipButton.setMessage(startLabel(phase, "skip"));
        startSkipButton.active = canStart;
        pauseButton.active = phase == RegionPhase.RUNNING;
        clearButton.active = hasRegion;
        applyButton.active = phase != RegionPhase.RUNNING && corners != null;
    }

    private Component startLabel(RegionPhase phase, String kind) {
        String key = phase == RegionPhase.PAUSED
                ? "screen.veinminerplus.region.resume_" + kind
                : "screen.veinminerplus.region.start_" + kind;
        return Component.translatable(key);
    }

    private Component statusComponent(RegionPhase phase) {
        return Component.translatable("screen.veinminerplus.region.status",
                Component.translatable(phase.translationKey()), sizeText());
    }

    /** Returns the six typed coordinates, or null when any cell is unusable. */
    private int[] parsedCoordinates() {
        int[] values = new int[6];
        for (int i = 0; i < 6; i++) {
            String raw = coordFields[i].getValue().trim();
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
        if (coordFields.length != 6) {
            return;
        }
        for (int i = 0; i < 6; i++) {
            coordText[i] = coordFields[i].getValue();
        }
    }

    private void seedCoordinates() {
        BlockPos min = RegionClientState.activeMin();
        BlockPos max = RegionClientState.activeMax();
        if (min == null || max == null) {
            BlockPos corner = RegionClientState.firstCorner();
            if (corner == null && minecraft.player != null) {
                corner = minecraft.player.blockPosition();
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
