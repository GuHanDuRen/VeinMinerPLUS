package com.extrarawstyle.veinminerplus;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Renderable;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

public final class VeinMinerConfigScreen extends Screen {
    private static final int WHITELIST_ROW_HEIGHT = 22;
    private static final int CONTROL_HEIGHT = 20;
    private static final int SECTION_HEADER_HEIGHT = 20;
    private static final int WHITELIST_VISIBLE_ROWS = 3;
    private static final int WHITELIST_MAX_ROWS = Config.MAX_WHITELIST_ENTRIES;
    private static final int WHITELIST_CONTROL_GAP = 4;
    private static final int WHITELIST_CONTROL_WIDTH = 20;
    private static final int BACKGROUND_COLOR = 0x99000000;
    private static final int TEXT_COLOR = 0xFFFFFFFF;
    private static final int MUTED_TEXT_COLOR = 0xFFA0A0A0;
    private static final int SCROLL_TRACK_COLOR = 0xFF3A3A3A;
    private static final int SCROLL_THUMB_COLOR = 0xFFB0B0B0;

    private final NetworkHandler.ConfigSnapshotPayload initial;
    private final List<LabeledField> fields = new ArrayList<>();
    private final List<HelpArea> helpAreas = new ArrayList<>();
    private final List<SectionArea> sections = new ArrayList<>();
    private final List<PositionedWidget> contentWidgets = new ArrayList<>();
    private final List<Renderable> contentRenderables = new ArrayList<>();
    private final List<Renderable> footerRenderables = new ArrayList<>();
    private final List<String> draftValues = new ArrayList<>();
    private final RuleListEditor whitelist = new RuleListEditor("screen.veinminerplus.config.whitelist", true);
    private final RuleListEditor blacklist = new RuleListEditor("screen.veinminerplus.config.blacklist", false);
    private RuleListEditor selectionEditor = whitelist;
    private boolean manhattan;
    private boolean autoReduceRadius;
    private boolean consumeHunger;
    private boolean clearFluids;
    private ChainMode mode;
    private Button manhattanButton;
    private Button autoReduceRadiusButton;
    private Button consumeHungerButton;
    private Button clearFluidsButton;
    private Button modeButton;
    private Button doneButton;
    private double scrollOffset;
    private int maxScroll;
    private boolean draggingScrollbar;
    private int scrollbarGrabOffset;
    private int viewportLeft;
    private int viewportTop;
    private int viewportRight;
    private int viewportBottom;
    private int panelX;
    private int panelWidth;
    private int footerLeft;
    private int footerRight;
    private int footerTop;

    VeinMinerConfigScreen(NetworkHandler.ConfigSnapshotPayload initial) {
        super(Component.translatable("screen.veinminerplus.config.title"));
        this.initial = initial;
        this.manhattan = initial.blastManhattan();
        this.autoReduceRadius = initial.blastAutoReduceRadius();
        this.consumeHunger = initial.consumeHunger();
        this.clearFluids = initial.clearFluids();
        this.mode = ChainMode.fromOrdinal(initial.mode());
    }

    @Override
    protected void init() {
        captureDraftValues();
        clearWidgets();
        fields.clear();
        helpAreas.clear();
        sections.clear();
        contentWidgets.clear();
        contentRenderables.clear();
        footerRenderables.clear();

        panelWidth = Math.min(560, Math.max(260, width - 24));
        panelX = (width - panelWidth) / 2;
        viewportLeft = panelX;
        viewportTop = 46;
        viewportRight = panelX + panelWidth;
        viewportBottom = Math.max(viewportTop + 40, height - 36);

        int contentX = panelX + 12;
        int contentWidth = panelWidth - 24;
        boolean compactGrid = width >= 390;
        int cellGap = compactGrid ? 12 : 0;
        int cellWidth = compactGrid ? (contentWidth - cellGap) / 2 : contentWidth;
        int secondX = compactGrid ? contentX + cellWidth + cellGap : contentX;
        int top = 50;
        int headerHeight = SECTION_HEADER_HEIGHT;
        int rowHeight = 24;
        int sectionPadding = 8;
        int sectionGap = 8;

        int normalRows = compactGrid ? 1 : 2;
        int blastRows = compactGrid ? 4 : 8;
        int normalHeight = headerHeight + rowHeight * normalRows + sectionPadding;
        int blastHeight = headerHeight + rowHeight * blastRows + sectionPadding;
        int performanceHeight = headerHeight + rowHeight * (compactGrid ? 1 : 2) + sectionPadding;
        int playerHeight = headerHeight + rowHeight * (compactGrid ? 2 : 3) + sectionPadding
                + (WHITELIST_VISIBLE_ROWS - 1) * WHITELIST_ROW_HEIGHT;
        int blacklistHeight = headerHeight + WHITELIST_VISIBLE_ROWS * WHITELIST_ROW_HEIGHT + sectionPadding;

        int normalY = top;
        int blastY = normalY + normalHeight + sectionGap;
        int performanceY = blastY + blastHeight + sectionGap;
        int playerY = performanceY + performanceHeight + sectionGap;
        int blacklistY = playerY + playerHeight + sectionGap;
        int contentBottom = blacklistY + blacklistHeight;
        maxScroll = Math.max(0, contentBottom - viewportBottom);
        scrollOffset = Mth.clamp(scrollOffset, 0.0D, (double) maxScroll);

        sections.add(new SectionArea(panelX, normalY, panelWidth, normalHeight,
                "screen.veinminerplus.config.section.normal"));
        sections.add(new SectionArea(panelX, blastY, panelWidth, blastHeight,
                "screen.veinminerplus.config.section.blast"));
        sections.add(new SectionArea(panelX, performanceY, panelWidth, performanceHeight,
                "screen.veinminerplus.config.section.performance"));
        sections.add(new SectionArea(panelX, playerY, panelWidth, playerHeight,
                "screen.veinminerplus.config.section.player"));
        sections.add(new SectionArea(panelX, blacklistY, panelWidth, blacklistHeight,
                "screen.veinminerplus.config.section.blacklist"));

        int normalRow = normalY + headerHeight;
        addField("screen.veinminerplus.config.normal_limit", initial.maxNormalBlocks(), 32, Integer.MAX_VALUE,
                contentX, normalRow, cellWidth);
        addField("screen.veinminerplus.config.normal_speed", initial.maxNormalBlocksPerTick(), 1, Integer.MAX_VALUE,
                compactGrid ? secondX : contentX, compactGrid ? normalRow : normalRow + rowHeight, cellWidth);

        int blastRowOne = blastY + headerHeight;
        int blastRowTwo = compactGrid ? blastRowOne + rowHeight : blastRowOne + rowHeight * 2;
        addField("screen.veinminerplus.config.blast_limit", initial.maxBlastBlocks(), 32, Integer.MAX_VALUE,
                contentX, blastRowOne, cellWidth);
        addField("screen.veinminerplus.config.blast_speed", initial.maxBlastBlocksPerTick(), 1, Integer.MAX_VALUE,
                compactGrid ? secondX : contentX, compactGrid ? blastRowOne : blastRowOne + rowHeight, cellWidth);
        addField("screen.veinminerplus.config.blast_distance", initial.blastSearchDistance(), 3, Integer.MAX_VALUE,
                 contentX, blastRowTwo, cellWidth);
        manhattanButton = addContentButton(Button.builder(toggleText("screen.veinminerplus.config.manhattan", manhattan), button -> {
            manhattan = !manhattan;
            button.setMessage(toggleText("screen.veinminerplus.config.manhattan", manhattan));
        }).bounds(compactGrid ? secondX : contentX,
                compactGrid ? blastRowTwo : blastRowOne + rowHeight * 3, cellWidth, 20).build(),
                compactGrid ? blastRowTwo : blastRowOne + rowHeight * 3);
        helpAreas.add(new HelpArea(compactGrid ? secondX : contentX,
                 compactGrid ? blastRowTwo : blastRowOne + rowHeight * 3, cellWidth, 20,
                 "screen.veinminerplus.config.manhattan.description"));
        int blastRowThree = compactGrid ? blastRowTwo + rowHeight : blastRowOne + rowHeight * 4;
        addField("screen.veinminerplus.config.blast_scan_speed", initial.blastChunkScansPerTick(), 1,
                Config.MAX_BLAST_CHUNK_SCANS_PER_TICK, contentX, blastRowThree, cellWidth);
        int blastRowFour = compactGrid ? blastRowThree : blastRowOne + rowHeight * 5;
        clearFluidsButton = addContentButton(Button.builder(
                toggleText("screen.veinminerplus.config.clear_fluids", clearFluids), button -> {
                    clearFluids = !clearFluids;
                    button.setMessage(toggleText("screen.veinminerplus.config.clear_fluids", clearFluids));
                }).bounds(compactGrid ? secondX : contentX, blastRowFour, cellWidth, 20).build(), blastRowFour);
        helpAreas.add(new HelpArea(compactGrid ? secondX : contentX, blastRowFour, cellWidth, 20,
                "screen.veinminerplus.config.clear_fluids.description"));

        int regionRow = blastRowFour + rowHeight;
        addField("screen.veinminerplus.config.region_speed", initial.maxRegionBlocksPerTick(), 1, Integer.MAX_VALUE,
                contentX, regionRow, cellWidth);
        addField("screen.veinminerplus.config.replace_speed", initial.maxReplaceBlocksPerTick(), 1, Integer.MAX_VALUE,
                secondX, compactGrid ? regionRow : regionRow + rowHeight, cellWidth);

        int performanceRow = performanceY + headerHeight;
        addField("screen.veinminerplus.config.low_tps", initial.blastLowTpsThreshold(), 5, 20,
                contentX, performanceRow, cellWidth);
        autoReduceRadiusButton = addContentButton(Button.builder(toggleText("screen.veinminerplus.config.auto_radius", autoReduceRadius), button -> {
            autoReduceRadius = !autoReduceRadius;
            button.setMessage(toggleText("screen.veinminerplus.config.auto_radius", autoReduceRadius));
        }).bounds(compactGrid ? secondX : contentX,
                compactGrid ? performanceRow : performanceRow + rowHeight, cellWidth, 20).build(),
                compactGrid ? performanceRow : performanceRow + rowHeight);
        helpAreas.add(new HelpArea(compactGrid ? secondX : contentX,
                compactGrid ? performanceRow : performanceRow + rowHeight, cellWidth, 20,
                "screen.veinminerplus.config.auto_radius.description"));

        int behaviorRow = playerY + headerHeight;
        consumeHungerButton = addContentButton(Button.builder(toggleText("screen.veinminerplus.config.consume_hunger", consumeHunger), button -> {
            consumeHunger = !consumeHunger;
            button.setMessage(toggleText("screen.veinminerplus.config.consume_hunger", consumeHunger));
        }).bounds(contentX, behaviorRow, cellWidth, 20).build(), behaviorRow);
        helpAreas.add(new HelpArea(contentX, behaviorRow, cellWidth, 20,
                "screen.veinminerplus.config.hunger.description"));
        modeButton = addContentButton(Button.builder(modeText(), button -> {
            mode = ChainMode.cycle(mode, 1);
            button.setMessage(modeText());
        }).bounds(compactGrid ? secondX : contentX,
                compactGrid ? behaviorRow : behaviorRow + rowHeight, cellWidth, 20).build(),
                compactGrid ? behaviorRow : behaviorRow + rowHeight);
        helpAreas.add(new HelpArea(compactGrid ? secondX : contentX,
                compactGrid ? behaviorRow : behaviorRow + rowHeight, cellWidth, 20,
                "screen.veinminerplus.config.mode.description"));

        whitelist.initialize(contentX, behaviorRow + (compactGrid ? rowHeight : rowHeight * 2),
                contentWidth, initial.blockWhitelist());
        blacklist.initialize(contentX, blacklistY + headerHeight, contentWidth, initial.blockBlacklist());

        int footerGap = 6;
        int actionWidth = Math.min(104, Math.max(64, (width - 24 - footerGap * 2) / 3));
        int footerTotalWidth = actionWidth * 3 + footerGap * 2;
        footerLeft = (width - footerTotalWidth) / 2;
        footerRight = footerLeft + footerTotalWidth;
        footerTop = height - 26;
        Button resetButton = addRenderableWidget(
                Button.builder(Component.translatable("screen.veinminerplus.config.reset_defaults"), button -> resetDefaults())
                        .bounds(footerLeft, footerTop, actionWidth, 20).build());
        doneButton = addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> save())
                .bounds(footerLeft + actionWidth + footerGap, footerTop, actionWidth, 20).build());
        Button cancelButton = addRenderableWidget(Button.builder(Component.translatable("gui.cancel"), button -> onClose())
                .bounds(footerLeft + (actionWidth + footerGap) * 2, footerTop, actionWidth, 20).build());
        footerRenderables.add(resetButton);
        footerRenderables.add(doneButton);
        footerRenderables.add(cancelButton);
        draftValues.clear();
        layoutContentWidgets();
        updateSaveButton();
    }

    private static String joinRuleLines(List<String> values) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if (result.length() > 0) {
                result.append('\n');
            }
            result.append(value == null ? "" : value.trim());
        }
        return result.toString();
    }

    void captureDraftValues() {
        if (!fields.isEmpty()) {
            draftValues.clear();
            for (LabeledField field : fields) {
                draftValues.add(field.box().getValue());
            }
        }
        whitelist.captureDraft();
        blacklist.captureDraft();
    }

    private void beginRuleSelection(RuleListEditor editor) {
        selectionEditor = editor;
        VeinMinerPlusClient.beginWhitelistSelection(this);
    }

    boolean isBlacklistSelection() {
        return selectionEditor == blacklist;
    }

    void addAimedWhitelistEntry(BlockState state) {
        String current = selectionEditor.text();
        List<String> entries = new ArrayList<>(Config.parseWhitelistText(current == null ? "" : current));
        if (entries.size() >= Config.MAX_WHITELIST_ENTRIES) {
            return;
        }
        if (selectionEditor == whitelist && entries.isEmpty()) {
            entries.add("*ore");
        }
        int originalSize = entries.size();
        if (selectionEditor == whitelist) {
            state.getTags().filter(tag -> tag.location().getPath().contains("ore"))
                    .forEach(tag -> entries.add("#" + tag.location()));
        }
        if (entries.size() == originalSize) {
            var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            if (id != null) {
                entries.add(id.toString());
            }
        }
        selectionEditor.setLines(Config.normalizeWhitelist(entries));
        selectionEditor.scrollRow = selectionEditor.maxScroll();
        selectionEditor.layoutRows();
    }

    private void resetDefaults() {
        int[] defaults = {
                Config.DEFAULT_MAX_NORMAL_BLOCKS,
                Config.DEFAULT_MAX_NORMAL_BLOCKS_PER_TICK,
                Config.DEFAULT_MAX_BLAST_BLOCKS,
                Config.DEFAULT_MAX_BLAST_BLOCKS_PER_TICK,
                Config.DEFAULT_BLAST_SEARCH_DISTANCE,
                Config.DEFAULT_BLAST_CHUNK_SCANS_PER_TICK,
                Config.DEFAULT_MAX_REGION_BLOCKS_PER_TICK,
                Config.DEFAULT_MAX_REPLACE_BLOCKS_PER_TICK,
                Config.DEFAULT_BLAST_LOW_TPS_THRESHOLD
        };
        for (int index = 0; index < fields.size() && index < defaults.length; index++) {
            fields.get(index).box().setValue(Integer.toString(defaults[index]));
        }
        manhattan = Config.DEFAULT_BLAST_MANHATTAN;
        autoReduceRadius = Config.DEFAULT_BLAST_AUTO_REDUCE_RADIUS;
        consumeHunger = Config.DEFAULT_CONSUME_HUNGER;
        clearFluids = Config.DEFAULT_CLEAR_FLUIDS;
        mode = ChainMode.fromOrdinal(Config.DEFAULT_MODE_ORDINAL);
        whitelist.setLines(Config.DEFAULT_BLOCK_WHITELIST);
        blacklist.setLines(Config.DEFAULT_BLOCK_BLACKLIST);
        manhattanButton.setMessage(toggleText("screen.veinminerplus.config.manhattan", manhattan));
        autoReduceRadiusButton.setMessage(toggleText("screen.veinminerplus.config.auto_radius", autoReduceRadius));
        consumeHungerButton.setMessage(toggleText("screen.veinminerplus.config.consume_hunger", consumeHunger));
        clearFluidsButton.setMessage(toggleText("screen.veinminerplus.config.clear_fluids", clearFluids));
        modeButton.setMessage(modeText());
        updateSaveButton();
    }

    private void addField(String translationKey, int value, int min, int max, int x, int baseY, int cellWidth) {
        int boxWidth = Math.min(84, Math.max(64, cellWidth / 3));
        int boxX = x + cellWidth - boxWidth - 4;
        EditBox box = new EditBox(font, boxX, baseY, boxWidth, CONTROL_HEIGHT, Component.translatable(translationKey));
        box.setTextColor(TEXT_COLOR);
        box.setTextColorUneditable(MUTED_TEXT_COLOR);
        int index = fields.size();
        String draftValue = index < draftValues.size() ? draftValues.get(index) : Integer.toString(value);
        box.setValue(draftValue);
        box.setFilter(text -> text.isEmpty() || text.chars().allMatch(Character::isDigit));
        fields.add(new LabeledField(translationKey, x, baseY, cellWidth, min, max, box));
        helpAreas.add(new HelpArea(x, baseY, cellWidth, 20, translationKey + ".description"));
        addRenderableWidget(box);
        contentWidgets.add(new PositionedWidget(box, baseY));
        contentRenderables.add(box);
    }

    private Button addContentButton(Button button, int baseY) {
        addRenderableWidget(button);
        contentWidgets.add(new PositionedWidget(button, baseY));
        contentRenderables.add(button);
        return button;
    }

    private Component toggleText(String key, boolean value) {
        return Component.translatable("screen.veinminerplus.config.toggle",
                Component.translatable(key), Component.translatable(value ? "options.on" : "options.off"));
    }

    private Component modeText() {
        return Component.translatable("screen.veinminerplus.config.mode",
                Component.translatable(mode.translationKey()));
    }

    private void updateSaveButton() {
        whitelist.updateSelectionButton();
        blacklist.updateSelectionButton();
        if (doneButton == null) {
            return;
        }
        doneButton.active = String.join("\n", Config.parseWhitelistText(whitelist.text())).length()
                <= NetworkHandler.MAX_WHITELIST_TEXT_LENGTH
                && String.join("\n", Config.parseWhitelistText(blacklist.text())).length()
                <= NetworkHandler.MAX_WHITELIST_TEXT_LENGTH;
        doneButton.setTooltip(doneButton.active ? null : Tooltip.create(Component.translatable(
                "screen.veinminerplus.config.rules_too_long", NetworkHandler.MAX_WHITELIST_TEXT_LENGTH)));
    }

    private void save() {
        int normalBlocks = parse(fields.get(0).box(), initial.maxNormalBlocks(), 32, Integer.MAX_VALUE);
        int normalPerTick = parse(fields.get(1).box(), initial.maxNormalBlocksPerTick(), 1, Integer.MAX_VALUE);
        int blastBlocks = parse(fields.get(2).box(), initial.maxBlastBlocks(), 32, Integer.MAX_VALUE);
        int blastPerTick = parse(fields.get(3).box(), initial.maxBlastBlocksPerTick(), 1, Integer.MAX_VALUE);
        int distance = parse(fields.get(4).box(), initial.blastSearchDistance(), 3, Integer.MAX_VALUE);
        int scanPerTick = parse(fields.get(5).box(), initial.blastChunkScansPerTick(), 1,
                Config.MAX_BLAST_CHUNK_SCANS_PER_TICK);
        int regionPerTick = parse(fields.get(6).box(), initial.maxRegionBlocksPerTick(), 1, Integer.MAX_VALUE);
        int replacePerTick = parse(fields.get(7).box(), initial.maxReplaceBlocksPerTick(), 1, Integer.MAX_VALUE);
        int lowTps = parse(fields.get(8).box(), initial.blastLowTpsThreshold(), 5, 20);
        String whitelistText = String.join("\n", Config.parseWhitelistText(whitelist.text()));
        String blacklistText = String.join("\n", Config.parseWhitelistText(blacklist.text()));
        if (whitelistText.length() > NetworkHandler.MAX_WHITELIST_TEXT_LENGTH
                || blacklistText.length() > NetworkHandler.MAX_WHITELIST_TEXT_LENGTH) {
            updateSaveButton();
            return;
        }
        NetworkHandler.sendConfigUpdate(new NetworkHandler.ConfigUpdatePayload(normalBlocks, normalPerTick,
                blastBlocks, blastPerTick, regionPerTick, replacePerTick, distance, scanPerTick, lowTps,
                manhattan, autoReduceRadius,
                consumeHunger, clearFluids, mode.id(), whitelistText, blacklistText));
        VeinMinerPlusClient.setClientMode(mode);
        onClose();
    }

    private static int parse(EditBox box, int fallback, int min, int max) {
        try {
            return Mth.clamp(Integer.parseInt(box.getValue()), min, max);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private void layoutContentWidgets() {
        int offset = (int) Math.round(scrollOffset);
        for (PositionedWidget positioned : contentWidgets) {
            positioned.widget().setY(positioned.baseY() - offset);
        }
        whitelist.layoutRows();
        blacklist.layoutRows();
    }

    private boolean scrollContent(double mouseX, double mouseY, double delta) {
        if ((whitelist.insideViewport(mouseX, mouseY) && whitelist.scroll(delta))
                || (blacklist.insideViewport(mouseX, mouseY) && blacklist.scroll(delta))) {
            return true;
        }
        if (!insideContentViewport(mouseX, mouseY) || maxScroll <= 0 || delta == 0.0D) {
            return false;
        }

        double next = Mth.clamp(scrollOffset - delta * 16.0D, 0.0D, (double) maxScroll);
        if (next == scrollOffset) {
            return false;
        }

        scrollOffset = next;
        layoutContentWidgets();
        return true;
    }

    private boolean insideContentViewport(double mouseX, double mouseY) {
        return mouseX >= viewportLeft && mouseX < viewportRight
                && mouseY >= viewportTop && mouseY < viewportBottom;
    }

    private boolean insideFooter(double mouseX, double mouseY) {
        return mouseY >= footerTop - 2 && mouseY < height
                && mouseX >= footerLeft && mouseX < footerRight;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        double delta = scrollY != 0.0D ? scrollY : scrollX;
        return scrollContent(mouseX, mouseY, delta);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (insideFooter(mouseX, mouseY)) {
            for (Renderable renderable : footerRenderables) {
                if (renderable instanceof AbstractWidget widget && widget.mouseClicked(mouseX, mouseY, button)) {
                    setFocused(widget);
                    if (button == 0) {
                        setDragging(true);
                    }
                    return true;
                }
            }
            return false;
        }
        if (button == 0 && beginScrollbarDrag(mouseX, mouseY)) {
            return true;
        }
        return insideContentViewport(mouseX, mouseY) && super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (draggingScrollbar) {
            applyScrollbarDrag(mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (draggingScrollbar) {
            draggingScrollbar = false;
            return true;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    private ScrollbarGeometry scrollbarGeometry() {
        if (maxScroll <= 0) {
            return null;
        }
        int trackX = viewportRight + 4;
        int trackHeight = viewportBottom - viewportTop;
        int contentHeight = maxScroll + trackHeight;
        int thumbHeight = Math.max(20, trackHeight * trackHeight / contentHeight);
        int travel = trackHeight - thumbHeight;
        int thumbY = viewportTop + (int) Math.round(travel * scrollOffset / maxScroll);
        return new ScrollbarGeometry(trackX, viewportTop, trackHeight, thumbY, thumbHeight, travel);
    }

    private boolean beginScrollbarDrag(double mouseX, double mouseY) {
        ScrollbarGeometry geometry = scrollbarGeometry();
        if (geometry == null) {
            return false;
        }
        int right = geometry.trackX() + 6;
        if (mouseX < geometry.trackX() - 2 || mouseX >= right + 2
                || mouseY < geometry.top() || mouseY >= geometry.top() + geometry.height()) {
            return false;
        }
        int thumbY = geometry.thumbY();
        if (mouseY >= thumbY && mouseY < thumbY + geometry.thumbHeight()) {
            scrollbarGrabOffset = (int) mouseY - thumbY;
        } else {
            // Jump so the thumb centers on the cursor, like a native scrollbar.
            scrollbarGrabOffset = geometry.thumbHeight() / 2;
            applyScrollbarDrag(mouseY);
        }
        draggingScrollbar = true;
        return true;
    }

    private void applyScrollbarDrag(double mouseY) {
        ScrollbarGeometry geometry = scrollbarGeometry();
        if (geometry == null || geometry.travel() <= 0) {
            return;
        }
        double position = Mth.clamp(mouseY - scrollbarGrabOffset - geometry.top(),
                0.0D, (double) geometry.travel());
        double next = Mth.clamp(position / geometry.travel() * maxScroll, 0.0D, (double) maxScroll);
        if (next != scrollOffset) {
            scrollOffset = next;
            layoutContentWidgets();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBlurredBackground(partialTick);
        graphics.fill(0, 0, width, height, BACKGROUND_COLOR);
        graphics.drawCenteredString(font, title, width / 2, 15, TEXT_COLOR);
        graphics.drawCenteredString(font,
                Component.translatable("screen.veinminerplus.config.subtitle"),
                width / 2, 28, MUTED_TEXT_COLOR);

        graphics.enableScissor(viewportLeft, viewportTop, viewportRight, viewportBottom);
        for (Renderable renderable : contentRenderables) {
            renderable.render(graphics, mouseX, mouseY, partialTick);
        }
        drawSectionTitles(graphics);
        for (LabeledField field : fields) {
            drawFieldLabel(graphics, field);
        }
        whitelist.drawLabel(graphics);
        whitelist.drawScrollbar(graphics);
        blacklist.drawLabel(graphics);
        blacklist.drawScrollbar(graphics);
        graphics.disableScissor();

        for (Renderable renderable : footerRenderables) {
            renderable.render(graphics, mouseX, mouseY, partialTick);
        }
        drawScrollbar(graphics);
        for (HelpArea area : helpAreas) {
            if (area.contains(mouseX, mouseY, scrollOffset) && insideContentViewport(mouseX, mouseY)) {
                graphics.renderTooltip(font,
                        font.split(Component.translatable(area.translationKey()), Math.min(280, width - 24)),
                        mouseX, mouseY);
                break;
            }
        }
    }

    private void drawSectionTitles(GuiGraphics graphics) {
        int offset = (int) Math.round(scrollOffset);
        for (SectionArea section : sections) {
            graphics.drawString(font, Component.translatable(section.translationKey()), section.x() + 4,
                    section.baseY() - offset + 5, MUTED_TEXT_COLOR, false);
        }
    }

    private void drawFieldLabel(GuiGraphics graphics, LabeledField field) {
        int offset = (int) Math.round(scrollOffset);
        int y = field.baseY() - offset;
        int labelWidth = Math.max(40, field.cellWidth() - field.box().getWidth() - 12);
        String label = Component.translatable(field.translationKey()).getString();
        graphics.drawString(font, font.plainSubstrByWidth(label, labelWidth), field.x() + 4, y + 6,
                TEXT_COLOR, false);
    }

    private void drawScrollbar(GuiGraphics graphics) {
        ScrollbarGeometry geometry = scrollbarGeometry();
        if (geometry == null) {
            return;
        }
        graphics.fill(geometry.trackX(), geometry.top(), geometry.trackX() + 6,
                geometry.top() + geometry.height(), SCROLL_TRACK_COLOR);
        graphics.fill(geometry.trackX() + 1, geometry.thumbY(), geometry.trackX() + 5,
                geometry.thumbY() + geometry.thumbHeight(), SCROLL_THUMB_COLOR);
    }

    private final class RuleListEditor {
        private final String translationKey;
        private final boolean defaultOre;
        private final List<EditBox> rows = new ArrayList<>();
        private final List<Button> removeButtons = new ArrayList<>();
        private Button selectionButton;
        private int lineCount;
        private int scrollRow;
        private String draft;
        private int baseY;
        private int bottom;
        private int x;
        private int width;
        private int removeX;
        private int labelX;
        private int labelWidth;

        private RuleListEditor(String translationKey, boolean defaultOre) {
            this.translationKey = translationKey;
            this.defaultOre = defaultOre;
        }

        private void initialize(int contentX, int y, int contentWidth, String initialText) {
            baseY = y;
            bottom = baseY + WHITELIST_VISIBLE_ROWS * WHITELIST_ROW_HEIGHT;
            labelX = contentX + 4;
            labelWidth = Math.min(132, Math.max(76, contentWidth / 3));
            x = contentX + labelWidth;
            width = Math.max(40,
                    contentWidth - labelWidth - WHITELIST_CONTROL_WIDTH * 2 - WHITELIST_CONTROL_GAP * 2);
            removeX = x + width + WHITELIST_CONTROL_GAP;
            String source = draft != null ? draft : initialText;
            if (defaultOre && (source == null || source.trim().isEmpty())) {
                source = Config.whitelistText();
            }
            List<String> lines = new ArrayList<>();
            for (String line : (source == null ? "" : source).split("[,;\\r\\n]", -1)) {
                if (!line.trim().isEmpty()) {
                    lines.add(line.trim());
                }
            }

            for (EditBox row : rows) {
                removeWidget(row);
            }
            for (Button button : removeButtons) {
                removeWidget(button);
            }
            rows.clear();
            removeButtons.clear();
            for (int index = 0; index < WHITELIST_MAX_ROWS; index++) {
                EditBox row = new EditBox(font, x, baseY, width, CONTROL_HEIGHT,
                        Component.translatable(translationKey));
                row.setTextColor(TEXT_COLOR);
                row.setTextColorUneditable(MUTED_TEXT_COLOR);
                row.setMaxLength(Config.MAX_WHITELIST_ENTRY_LENGTH);
                addRenderableWidget(row);
                contentRenderables.add(row);
                rows.add(row);

                int rowIndex = index;
                Button removeButton = Button.builder(Component.literal("-"), button -> removeEntry(rowIndex))
                        .bounds(removeX, baseY, WHITELIST_CONTROL_WIDTH, CONTROL_HEIGHT).build();
                addRenderableWidget(removeButton);
                contentRenderables.add(removeButton);
                removeButtons.add(removeButton);
            }
            setLines(lines);
            for (int index = 0; index < rows.size(); index++) {
                int rowIndex = index;
                rows.get(index).setResponder(value -> {
                    if (rowIndex == lineCount - 1 && !value.isBlank() && lineCount < WHITELIST_MAX_ROWS) {
                        lineCount++;
                        layoutRows();
                    }
                    updateSaveButton();
                });
            }
            int addX = removeX + WHITELIST_CONTROL_WIDTH + WHITELIST_CONTROL_GAP;
            selectionButton = addContentButton(Button.builder(Component.literal("+"), button -> beginRuleSelection(this))
                    .bounds(addX, baseY, WHITELIST_CONTROL_WIDTH, CONTROL_HEIGHT).build(), baseY);
            updateSelectionButton();
            helpAreas.add(new HelpArea(contentX, baseY, contentWidth,
                    WHITELIST_VISIBLE_ROWS * WHITELIST_ROW_HEIGHT, translationKey + ".description"));
        }

        private List<String> values() {
            List<String> values = new ArrayList<>();
            for (int index = 0; index < lineCount; index++) {
                values.add(rows.get(index).getValue());
            }
            return values;
        }

        private void captureDraft() {
            if (!rows.isEmpty()) {
                draft = joinRuleLines(values());
            }
        }

        private String text() {
            captureDraft();
            return draft == null ? "" : draft;
        }

        private void setLines(List<String> values) {
            List<String> lines = new ArrayList<>();
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    lines.add(value.trim());
                }
                if (lines.size() >= Config.MAX_WHITELIST_ENTRIES) {
                    break;
                }
            }
            if (defaultOre && lines.isEmpty()) {
                lines.add("*ore");
            }
            if (lines.size() < WHITELIST_MAX_ROWS) {
                lines.add("");
            }
            lineCount = lines.size();
            draft = joinRuleLines(lines);
            for (int index = 0; index < rows.size(); index++) {
                rows.get(index).setValue(index < lineCount ? lines.get(index) : "");
            }
            scrollRow = Math.min(scrollRow, maxScroll());
            layoutRows();
            updateSaveButton();
        }

        private void updateSelectionButton() {
            if (selectionButton != null) {
                selectionButton.active = Config.parseWhitelistText(text()).size() < Config.MAX_WHITELIST_ENTRIES;
            }
        }

        private void removeEntry(int index) {
            if (index >= 0 && index < lineCount) {
                List<String> values = values();
                values.remove(index);
                setLines(values);
            }
        }

        private int maxScroll() {
            return Math.max(0, lineCount - WHITELIST_VISIBLE_ROWS);
        }

        private void layoutRows() {
            int outerOffset = (int) Math.round(scrollOffset);
            int innerOffset = scrollRow * WHITELIST_ROW_HEIGHT;
            for (int index = 0; index < rows.size(); index++) {
                EditBox row = rows.get(index);
                Button removeButton = removeButtons.get(index);
                int y = baseY + index * WHITELIST_ROW_HEIGHT - innerOffset - outerOffset;
                row.setX(x);
                row.setY(y);
                removeButton.setX(removeX);
                removeButton.setY(y);
                boolean visible = index < lineCount
                        && y + WHITELIST_ROW_HEIGHT > viewportTop && y < viewportBottom
                        && y + WHITELIST_ROW_HEIGHT > baseY - outerOffset && y < bottom - outerOffset;
                row.setVisible(visible);
                removeButton.visible = visible;
                removeButton.active = visible;
            }
        }

        private boolean insideViewport(double mouseX, double mouseY) {
            int offset = (int) Math.round(scrollOffset);
            return mouseX >= x && mouseX < removeX + WHITELIST_CONTROL_WIDTH
                    && mouseY >= baseY - offset && mouseY < bottom - offset
                    && mouseY >= viewportTop && mouseY < viewportBottom;
        }

        private boolean scroll(double delta) {
            int next = Mth.clamp(scrollRow + (delta > 0.0D ? -1 : 1), 0, maxScroll());
            if (delta == 0.0D || next == scrollRow) {
                return false;
            }
            captureDraft();
            scrollRow = next;
            layoutRows();
            return true;
        }

        private void drawLabel(GuiGraphics graphics) {
            int y = baseY - (int) Math.round(scrollOffset);
            String label = Component.translatable(translationKey).getString();
            graphics.drawString(font, font.plainSubstrByWidth(label, labelWidth), labelX, y + 6, TEXT_COLOR, false);
        }

        private void drawScrollbar(GuiGraphics graphics) {
            int max = maxScroll();
            if (max <= 0) {
                return;
            }
            int offset = (int) Math.round(scrollOffset);
            int top = Math.max(viewportTop, baseY - offset);
            int visibleBottom = Math.min(viewportBottom, bottom - offset);
            if (visibleBottom <= top) {
                return;
            }
            int trackX = x + width + 2;
            int trackHeight = visibleBottom - top;
            int thumbHeight = Math.max(12, trackHeight * WHITELIST_VISIBLE_ROWS / lineCount);
            int travel = Math.max(0, trackHeight - thumbHeight);
            int thumbY = top + (int) Math.round(travel * (double) scrollRow / max);
            graphics.fill(trackX, top, trackX + 2, visibleBottom, SCROLL_TRACK_COLOR);
            graphics.fill(trackX + 1, thumbY, trackX + 2, thumbY + thumbHeight, SCROLL_THUMB_COLOR);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private record LabeledField(String translationKey, int x, int baseY, int cellWidth, int min, int max,
            EditBox box) {
    }

    private record SectionArea(int x, int baseY, int width, int height, String translationKey) {
    }

    private record PositionedWidget(AbstractWidget widget, int baseY) {
    }

    private record ScrollbarGeometry(int trackX, int top, int height, int thumbY, int thumbHeight, int travel) {
    }

    private record HelpArea(int x, int baseY, int width, int height, String translationKey) {
        private boolean contains(double mouseX, double mouseY, double scrollOffset) {
            int y = baseY - (int) Math.round(scrollOffset);
            return mouseX >= x && x + width > mouseX && mouseY >= y && mouseY < y + height;
        }
    }
}
