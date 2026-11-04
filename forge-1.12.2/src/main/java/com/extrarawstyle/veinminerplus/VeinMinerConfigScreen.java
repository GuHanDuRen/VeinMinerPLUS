package com.extrarawstyle.veinminerplus;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.google.common.base.Predicate;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.client.resources.I18n;
import net.minecraft.block.state.IBlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.MathHelper;
import net.minecraftforge.oredict.OreDictionary;
import org.lwjgl.input.Mouse;

public class VeinMinerConfigScreen extends GuiScreen {
    private static final int WHITELIST_ROW_HEIGHT = 20;
    private static final int WHITELIST_MAX_VISIBLE_ROWS = 5;
    private static final int WHITELIST_MAX_ROWS = Config.MAX_WHITELIST_ENTRIES;
    private static final int WHITELIST_CONTROL_GAP = 4;
    private static final int WHITELIST_CONTROL_WIDTH = 20;
    private static final int WHITELIST_REMOVE_BUTTON_BASE = 1000;
    private static final int CONTENT_TOP = 34;
    private static final int FIELD_ROW_HEIGHT = 30;
    private static final int FIELD_HEIGHT = 18;
    private static final int COLUMN_GAP = 12;
    private static final int WHITELIST_SECTION_GAP = 4;
    private static final int SECTION_SPACING = 14;
    private static final int SECTION_HEADER_HEIGHT = 18;
    private static final int BACKGROUND_COLOR = 0x99000000;
    private static final int TEXT_COLOR = 0xFFFFFF;
    private static final int MUTED_TEXT_COLOR = 0xA0A0A0;
    private static final int SCROLL_TRACK_COLOR = 0xFF3A3A3A;
    private static final int SCROLL_THUMB_COLOR = 0xFFB0B0B0;
    private static final String[] FIELD_LABELS = {
            "screen.veinminerplus.config.normal_limit", "screen.veinminerplus.config.normal_speed",
            "screen.veinminerplus.config.blast_limit", "screen.veinminerplus.config.blast_speed",
            "screen.veinminerplus.config.blast_distance", "screen.veinminerplus.config.blast_scan_speed",
            "screen.veinminerplus.config.low_tps"
    };
    private static final int[] FIELD_MINS = { 32, 1, 32, 1, 3, 1, 5 };
    private static final int[] FIELD_MAXES = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE,
            Integer.MAX_VALUE, Integer.MAX_VALUE, Config.MAX_BLAST_CHUNK_SCANS_PER_TICK, 20 };
    private static final Predicate<String> DIGITS_ONLY = new Predicate<String>() {
        @Override
        public boolean apply(String input) {
            for (int i = 0; i < input.length(); i++) {
                char character = input.charAt(i);
                if (character < '0' || character > '9') {
                    return false;
                }
            }
            return true;
        }
    };
    private final NetworkHandler.ConfigSnapshotMessage initial;
    private final List<GuiTextField> fields = new ArrayList<GuiTextField>();
    private final List<GuiTextField> whitelistRows = new ArrayList<GuiTextField>();
    private final List<GuiButton> whitelistRemoveButtons = new ArrayList<GuiButton>();
    private int whitelistLineCount;
    private int whitelistScrollRow;
    private boolean draggingWhitelistScrollbar;
    private int whitelistScrollbarGrabOffset;
    private String whitelistDraft;
    private String blacklistDraft;
    private boolean editingBlacklist;
    private boolean editingRules;
    private int whitelistBaseY;
    private int whitelistViewportBottom;
    private int whitelistVisibleRows;
    private int whitelistX;
    private int whitelistWidth;
    private int contentTop;
    private int fieldRowHeight;
    private int fieldHeight;
    private int controlsTop;
    private int controlsBottom;
    private boolean manhattan;
    private boolean autoReduce;
    private boolean consumeHunger;
    private boolean clearFluids;
    private ChainMode mode;

    public VeinMinerConfigScreen(NetworkHandler.ConfigSnapshotMessage initial) {
        this.initial = initial;
        manhattan = initial.blastManhattan;
        autoReduce = initial.blastAutoReduceRadius;
        consumeHunger = initial.consumeHunger;
        clearFluids = initial.clearFluids;
        mode = ChainMode.fromOrdinal(initial.mode);
    }

    @Override
    public void initGui() {
        captureDraftValues();
        String[] values = currentFieldValues();
        fields.clear();
        buttonList.clear();
        whitelistRemoveButtons.clear();
        int left = contentLeft();
        int columnWidth = columnWidth();
        boolean compact = height < 350;
        contentTop = compact ? 28 : CONTENT_TOP;
        fieldRowHeight = compact ? 28 : FIELD_ROW_HEIGHT;
        fieldHeight = compact ? 16 : FIELD_HEIGHT;

        // Normal Mining Section (row 0-1)
        int sectionTop = contentTop;
        addSectionLabel(left, sectionTop, "screen.veinminerplus.config.section.normal");
        int normalRowStart = sectionTop + SECTION_HEADER_HEIGHT + 2;
        addField(left, normalRowStart, columnWidth, values[0]);
        addField(left + columnWidth + COLUMN_GAP, normalRowStart, columnWidth, values[1]);

        // Blast Mining Section (row 2-5)
        int blastTop = normalRowStart + fieldRowHeight + SECTION_SPACING;
        addSectionLabel(left, blastTop, "screen.veinminerplus.config.section.blast");
        int blastRowStart = blastTop + SECTION_HEADER_HEIGHT + 2;
        addField(left, blastRowStart, columnWidth, values[2]);
        addField(left + columnWidth + COLUMN_GAP, blastRowStart, columnWidth, values[3]);
        int blastRow2 = blastRowStart + fieldRowHeight;
        addField(left, blastRow2, columnWidth, values[4]);

        int fullWidth = columnWidth * 2 + COLUMN_GAP;
        int buttonHeight = 20;
        int buttonRow1 = blastRow2 + fieldRowHeight;
        buttonList.add(new GuiButton(100, left, buttonRow1, columnWidth, buttonHeight,
                toggle("screen.veinminerplus.config.manhattan", manhattan)));
        buttonList.add(new GuiButton(101, left + columnWidth + COLUMN_GAP, buttonRow1, columnWidth, buttonHeight,
                toggle("screen.veinminerplus.config.auto_radius", autoReduce)));
        buttonList.add(new GuiButton(108, left + columnWidth + COLUMN_GAP, blastRow2, columnWidth, buttonHeight,
                toggle("screen.veinminerplus.config.clear_fluids", clearFluids)));

        // Performance Section
        int perfTop = buttonRow1 + fieldRowHeight + SECTION_SPACING;
        addSectionLabel(left, perfTop, "screen.veinminerplus.config.section.performance");
        int perfRowStart = perfTop + SECTION_HEADER_HEIGHT + 2;
        addField(left, perfRowStart, columnWidth, values[5]);
        addField(left + columnWidth + COLUMN_GAP, perfRowStart, columnWidth, values[6]);

        // Player Behavior Section
        int playerTop = perfRowStart + fieldRowHeight + SECTION_SPACING;
        addSectionLabel(left, playerTop, "screen.veinminerplus.config.section.player");
        int playerRowStart = playerTop + SECTION_HEADER_HEIGHT + 2;
        buttonList.add(new GuiButton(102, left, playerRowStart, columnWidth, buttonHeight,
                toggle("screen.veinminerplus.config.consume_hunger", consumeHunger)));
        buttonList.add(new GuiButton(103, left + columnWidth + COLUMN_GAP, playerRowStart, columnWidth, buttonHeight,
                modeText()));

        controlsTop = playerRowStart + fieldRowHeight + SECTION_SPACING;
        controlsBottom = controlsTop;

        int whitelistY = editingRules ? contentTop + FIELD_HEIGHT + 4
                : playerRowStart + fieldRowHeight + SECTION_SPACING;
        whitelistBaseY = whitelistY;
        whitelistVisibleRows = Math.max(1,
                Math.min(WHITELIST_MAX_VISIBLE_ROWS, (height - whitelistBaseY - 40) / WHITELIST_ROW_HEIGHT));
        whitelistViewportBottom = whitelistBaseY + whitelistVisibleRows * WHITELIST_ROW_HEIGHT;
        whitelistX = left;
        whitelistWidth = Math.max(48,
                fullWidth - WHITELIST_CONTROL_WIDTH * 2 - WHITELIST_CONTROL_GAP * 2);
        initializeWhitelistRows();
        int whitelistRemoveX = whitelistX + whitelistWidth + WHITELIST_CONTROL_GAP;
        for (int slot = 0; slot < whitelistVisibleRows; slot++) {
            GuiButton removeButton = new GuiButton(WHITELIST_REMOVE_BUTTON_BASE + slot,
                    whitelistRemoveX, whitelistBaseY + slot * WHITELIST_ROW_HEIGHT,
                    WHITELIST_CONTROL_WIDTH, FIELD_HEIGHT, "-");
            whitelistRemoveButtons.add(removeButton);
            buttonList.add(removeButton);
        }
        int whitelistAddX = whitelistRemoveX + WHITELIST_CONTROL_WIDTH + WHITELIST_CONTROL_GAP;
        buttonList.add(new GuiButton(104, whitelistAddX, whitelistY,
                WHITELIST_CONTROL_WIDTH, FIELD_HEIGHT, "+"));
        buttonList.add(new GuiButton(105, left, whitelistY - FIELD_HEIGHT - 4,
                columnWidth, FIELD_HEIGHT, I18n.format("screen.veinminerplus.config.whitelist_tab")));
        buttonList.add(new GuiButton(106, left + columnWidth + COLUMN_GAP,
                whitelistY - FIELD_HEIGHT - 4, columnWidth, FIELD_HEIGHT,
                I18n.format("screen.veinminerplus.config.blacklist")));
        layoutWhitelistRows();
        for (GuiTextField field : fields) {
            field.setVisible(!editingRules);
        }
        for (GuiButton button : buttonList) {
            if ((button.id >= 100 && button.id <= 103) || button.id == 108) {
                button.visible = !editingRules;
            } else if (button.id == 104 || button.id == 105 || button.id == 106) {
                button.visible = editingRules;
            }
        }
        buttonList.add(new GuiButton(107, left + fullWidth - 72, 8, 72, 15,
                I18n.format(editingRules ? "screen.veinminerplus.config.general"
                        : "screen.veinminerplus.config.rules")));

        int footerWidth = Math.min(100, Math.max(64, (width - 20 - 10) / 3));
        int footerY = height - 22;
        int footerTotalWidth = footerWidth * 3 + 10;
        int footerLeft = (width - footerTotalWidth) / 2;
        buttonList.add(new GuiButton(202, footerLeft, footerY, footerWidth, 20,
                I18n.format("screen.veinminerplus.config.reset_defaults")));
        buttonList.add(new GuiButton(200, footerLeft + footerWidth + 5, footerY, footerWidth, 20,
                I18n.format("gui.done")));
        buttonList.add(new GuiButton(201, footerLeft + (footerWidth + 5) * 2, footerY, footerWidth, 20,
                I18n.format("gui.cancel")));
        updateSaveButton();
    }

    private void initializeWhitelistRows() {
        String source = editingBlacklist
                ? blacklistDraft != null ? blacklistDraft : initial.blockBlacklist
                : whitelistDraft != null ? whitelistDraft : initial.blockWhitelist;
        if (!editingBlacklist && (source == null || source.trim().isEmpty())) {
            source = Config.whitelistText();
        }

        List<String> lines = new ArrayList<String>();
        for (String line : (source == null ? "" : source).replace("\r\n", "\n")
                .split("[,;\\r\\n]", -1)) {
            if (!line.trim().isEmpty()) {
                lines.add(line.trim());
            }
        }
        if (lines.isEmpty() && !editingBlacklist) {
            lines.add("*ore");
        }
        if (lines.size() < WHITELIST_MAX_ROWS) {
            lines.add("");
        }
        whitelistLineCount = Math.min(WHITELIST_MAX_ROWS, lines.size());
        whitelistRows.clear();
        for (int index = 0; index < WHITELIST_MAX_ROWS; index++) {
            GuiTextField row = new GuiTextField(20 + index, fontRenderer, whitelistX, whitelistBaseY,
                    whitelistWidth, FIELD_HEIGHT);
            row.setMaxStringLength(Config.MAX_WHITELIST_ENTRY_LENGTH);
            row.setText(index < whitelistLineCount ? lines.get(index) : "");
            whitelistRows.add(row);
        }
        whitelistScrollRow = Math.min(whitelistScrollRow, maxWhitelistScroll());
        layoutWhitelistRows();
    }

    private int maxWhitelistScroll() {
        return Math.max(0, whitelistLineCount - whitelistVisibleRows);
    }

    private void captureWhitelistDraft() {
        if (whitelistRows.isEmpty()) {
            return;
        }
        List<String> lines = new ArrayList<String>();
        for (int index = 0; index < whitelistLineCount; index++) {
            lines.add(whitelistRows.get(index).getText());
        }
        if (editingBlacklist) {
            blacklistDraft = joinWhitelistLines(lines);
        } else {
            whitelistDraft = joinWhitelistLines(lines);
        }
    }

    private String whitelistText() {
        captureWhitelistDraft();
        return whitelistDraft == null ? initial.blockWhitelist : whitelistDraft;
    }

    private String blacklistText() {
        captureWhitelistDraft();
        return blacklistDraft == null ? initial.blockBlacklist : blacklistDraft;
    }

    private void selectRuleList(boolean blacklist) {
        if (editingBlacklist == blacklist) {
            return;
        }
        captureWhitelistDraft();
        editingBlacklist = blacklist;
        whitelistScrollRow = 0;
        initializeWhitelistRows();
    }

    private void setWhitelistLines(List<String> values) {
        List<String> lines = new ArrayList<String>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    lines.add(value.trim());
                }
                if (lines.size() >= Config.MAX_WHITELIST_ENTRIES) {
                    break;
                }
            }
        }
        if (lines.isEmpty() && !editingBlacklist) {
            lines.add("*ore");
        }
        if (lines.size() < WHITELIST_MAX_ROWS) {
            lines.add("");
        }
        whitelistLineCount = Math.min(WHITELIST_MAX_ROWS, lines.size());
        if (editingBlacklist) {
            blacklistDraft = joinWhitelistLines(lines);
        } else {
            whitelistDraft = joinWhitelistLines(lines);
        }
        for (int index = 0; index < whitelistRows.size(); index++) {
            whitelistRows.get(index).setText(index < whitelistLineCount ? lines.get(index) : "");
        }
        whitelistScrollRow = Math.min(whitelistScrollRow, maxWhitelistScroll());
        layoutWhitelistRows();
    }

    private static String joinWhitelistLines(List<String> values) {
        StringBuilder result = new StringBuilder();
        for (String value : values) {
            if (result.length() > 0) {
                result.append('\n');
            }
            result.append(value == null ? "" : value.trim());
        }
        return result.toString();
    }

    private void layoutWhitelistRows() {
        for (int index = 0; index < whitelistRows.size(); index++) {
            GuiTextField row = whitelistRows.get(index);
            int y = whitelistBaseY + (index - whitelistScrollRow) * WHITELIST_ROW_HEIGHT;
            row.x = whitelistX;
            row.y = y;
            row.setVisible(editingRules && index < whitelistLineCount
                    && y + FIELD_HEIGHT > whitelistBaseY
                    && y < whitelistViewportBottom);
        }
        for (int slot = 0; slot < whitelistRemoveButtons.size(); slot++) {
            GuiButton button = whitelistRemoveButtons.get(slot);
            int rowIndex = whitelistScrollRow + slot;
            int y = whitelistBaseY + slot * WHITELIST_ROW_HEIGHT;
            boolean visible = editingRules && rowIndex < whitelistLineCount && y < whitelistViewportBottom;
            button.x = whitelistX + whitelistWidth + WHITELIST_CONTROL_GAP;
            button.y = y;
            button.visible = visible;
            button.enabled = visible;
        }
    }

    private boolean insideWhitelistViewport(int mouseX, int mouseY) {
        return mouseX >= whitelistX && mouseX < whitelistX + whitelistWidth
                && mouseY >= whitelistBaseY && mouseY < whitelistViewportBottom;
    }

    private boolean scrollWhitelist(int wheel) {
        if (wheel == 0 || maxWhitelistScroll() <= 0) {
            return false;
        }
        int direction = wheel > 0 ? -1 : 1;
        int next = MathHelper.clamp(whitelistScrollRow + direction, 0, maxWhitelistScroll());
        if (next == whitelistScrollRow) {
            return false;
        }
        captureWhitelistDraft();
        whitelistScrollRow = next;
        layoutWhitelistRows();
        return true;
    }

    private String[] currentFieldValues() {
        String[] values = {
                Integer.toString(initial.maxNormalBlocks), Integer.toString(initial.maxNormalBlocksPerTick),
                Integer.toString(initial.maxBlastBlocks), Integer.toString(initial.maxBlastBlocksPerTick),
                Integer.toString(initial.blastSearchDistance), Integer.toString(initial.blastChunkScansPerTick),
                Integer.toString(initial.blastLowTpsThreshold)
        };
        for (int i = 0; i < Math.min(values.length, fields.size()); i++) {
            values[i] = fields.get(i).getText();
        }
        return values;
    }

    private int columnWidth() {
        return Math.min(150, Math.max(80, (width - 40 - COLUMN_GAP) / 2));
    }

    private int contentLeft() {
        int fullWidth = columnWidth() * 2 + COLUMN_GAP;
        return (width - fullWidth) / 2;
    }

    private void addField(int x, int y, int fieldWidth, String value) {
        GuiTextField field = new GuiTextField(fields.size(), fontRenderer, x, y, fieldWidth, fieldHeight);
        field.setValidator(DIGITS_ONLY);
        field.setText(value);
        field.setMaxStringLength(6);
        fields.add(field);
    }

    private void addSectionLabel(int x, int y, String translationKey) {
        // 用于在drawScreen中绘制section标签
    }

    private String toggle(String key, boolean value) {
        return I18n.format(key) + ": " + I18n.format(value ? "options.on" : "options.off");
    }

    private String modeText() {
        return I18n.format("screen.veinminerplus.config.mode", I18n.format(mode.translationKey()));
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id == 100) {
            manhattan = !manhattan;
            button.displayString = toggle("screen.veinminerplus.config.manhattan", manhattan);
        } else if (button.id == 101) {
            autoReduce = !autoReduce;
            button.displayString = toggle("screen.veinminerplus.config.auto_radius", autoReduce);
        } else if (button.id == 102) {
            consumeHunger = !consumeHunger;
            button.displayString = toggle("screen.veinminerplus.config.consume_hunger", consumeHunger);
        } else if (button.id == 103) {
            mode = ChainMode.cycle(mode, 1);
            button.displayString = modeText();
        } else if (button.id == 108) {
            clearFluids = !clearFluids;
            button.displayString = toggle("screen.veinminerplus.config.clear_fluids", clearFluids);
        } else if (button.id == 104) {
            beginWhitelistSelection();
        } else if (button.id == 105) {
            selectRuleList(false);
        } else if (button.id == 106) {
            selectRuleList(true);
        } else if (button.id == 107) {
            editingRules = !editingRules;
            initGui();
        } else if (button.id >= WHITELIST_REMOVE_BUTTON_BASE
                && button.id < WHITELIST_REMOVE_BUTTON_BASE + whitelistRemoveButtons.size()) {
            int slot = button.id - WHITELIST_REMOVE_BUTTON_BASE;
            removeWhitelistEntry(whitelistScrollRow + slot);
        } else if (button.id == 202) {
            resetDefaults();
        } else if (button.id == 200) {
            save();
        } else if (button.id == 201) {
            mc.displayGuiScreen(null);
        }
    }

    private void beginWhitelistSelection() {
        VeinMinerPlusClient.beginWhitelistSelection(this, editingBlacklist);
    }

    void captureDraftValues() {
        captureWhitelistDraft();
    }

    void addAimedWhitelistEntry(IBlockState state) {
        if (state == null) {
            return;
        }
        selectRuleList(false);
        String current = whitelistText();
        List<String> entries = new ArrayList<String>(Config.parseWhitelistText(current));
        if (entries.isEmpty()) {
            entries.add("*ore");
        }
        ItemStack stack = new ItemStack(state.getBlock(), 1, state.getBlock().getMetaFromState(state));
        int[] oreIds = OreDictionary.getOreIDs(stack);
        for (int oreId : oreIds) {
            String rule = Config.normalizeRule("ore:" + OreDictionary.getOreName(oreId));
            if (rule != null) {
                entries.add(rule);
            }
        }
        ResourceLocation id = state.getBlock().getRegistryName();
        if (id != null) {
            entries.add(id.toString());
        }
        setWhitelistLines(Config.normalizeWhitelist(entries));
        whitelistScrollRow = maxWhitelistScroll();
        layoutWhitelistRows();
    }

    void addAimedBlacklistEntry(IBlockState state) {
        if (state == null) {
            return;
        }
        selectRuleList(true);
        ResourceLocation id = state.getBlock().getRegistryName();
        if (id == null) {
            return;
        }
        List<String> entries = new ArrayList<String>(Config.parseWhitelistText(blacklistText()));
        entries.add(id.toString());
        setWhitelistLines(Config.normalizeWhitelist(entries));
        whitelistScrollRow = maxWhitelistScroll();
        layoutWhitelistRows();
    }

    private void removeWhitelistEntry(int rowIndex) {
        if (rowIndex < 0 || rowIndex >= whitelistLineCount) {
            return;
        }
        List<String> lines = new ArrayList<String>();
        for (int index = 0; index < whitelistLineCount; index++) {
            lines.add(whitelistRows.get(index).getText());
        }
        lines.remove(rowIndex);
        setWhitelistLines(lines);
    }

    private void resetDefaults() {
        int[] defaults = {
                Config.DEFAULT_MAX_NORMAL_BLOCKS,
                Config.DEFAULT_MAX_NORMAL_BLOCKS_PER_TICK,
                Config.DEFAULT_MAX_BLAST_BLOCKS,
                Config.DEFAULT_MAX_BLAST_BLOCKS_PER_TICK,
                Config.DEFAULT_BLAST_SEARCH_DISTANCE,
                Config.DEFAULT_BLAST_CHUNK_SCANS_PER_TICK,
                Config.DEFAULT_BLAST_LOW_TPS_THRESHOLD
        };
        for (int index = 0; index < fields.size() && index < defaults.length; index++) {
            fields.get(index).setText(Integer.toString(defaults[index]));
        }
        manhattan = Config.DEFAULT_BLAST_MANHATTAN;
        autoReduce = Config.DEFAULT_BLAST_AUTO_REDUCE_RADIUS;
        consumeHunger = Config.DEFAULT_CONSUME_HUNGER;
        clearFluids = Config.DEFAULT_CLEAR_FLUIDS;
        mode = ChainMode.fromOrdinal(Config.DEFAULT_MODE_ORDINAL);
        whitelistDraft = joinWhitelistLines(Config.DEFAULT_BLOCK_WHITELIST);
        blacklistDraft = "";
        initializeWhitelistRows();
        for (GuiButton button : buttonList) {
            if (button.id == 100) {
                button.displayString = toggle("screen.veinminerplus.config.manhattan", manhattan);
            } else if (button.id == 101) {
                button.displayString = toggle("screen.veinminerplus.config.auto_radius", autoReduce);
            } else if (button.id == 102) {
                button.displayString = toggle("screen.veinminerplus.config.consume_hunger", consumeHunger);
            } else if (button.id == 103) {
                button.displayString = modeText();
            } else if (button.id == 108) {
                button.displayString = toggle("screen.veinminerplus.config.clear_fluids", clearFluids);
            }
        }
    }

    private void save() {
        if (ruleTextTooLong()) {
            return;
        }
        int normal = parse(0, initial.maxNormalBlocks, FIELD_MINS[0], FIELD_MAXES[0]);
        int normalTick = parse(1, initial.maxNormalBlocksPerTick, FIELD_MINS[1], FIELD_MAXES[1]);
        int blast = parse(2, initial.maxBlastBlocks, FIELD_MINS[2], FIELD_MAXES[2]);
        int blastTick = parse(3, initial.maxBlastBlocksPerTick, FIELD_MINS[3], FIELD_MAXES[3]);
        int distance = parse(4, initial.blastSearchDistance, FIELD_MINS[4], FIELD_MAXES[4]);
        int scanPerTick = parse(5, initial.blastChunkScansPerTick, FIELD_MINS[5], FIELD_MAXES[5]);
        int lowTps = parse(6, initial.blastLowTpsThreshold, FIELD_MINS[6], FIELD_MAXES[6]);
        String whitelist = String.join("\n", Config.parseWhitelistText(whitelistText()));
        String blacklist = String.join("\n", Config.parseWhitelistText(blacklistText()));
        NetworkHandler.sendConfigUpdate(new NetworkHandler.ConfigUpdateMessage(normal, normalTick, blast, blastTick,
                distance, scanPerTick, lowTps, manhattan, autoReduce, consumeHunger, clearFluids, mode.id(),
                whitelist, blacklist));
        VeinMinerPlusClient.setClientMode(mode);
        mc.displayGuiScreen(null);
    }

    private boolean ruleTextTooLong() {
        return String.join("\n", Config.parseWhitelistText(whitelistText())).length()
                > NetworkHandler.MAX_WHITELIST_TEXT_LENGTH
                || String.join("\n", Config.parseWhitelistText(blacklistText())).length()
                > NetworkHandler.MAX_WHITELIST_TEXT_LENGTH;
    }

    private void updateSaveButton() {
        boolean enabled = !ruleTextTooLong();
        for (GuiButton button : buttonList) {
            if (button.id == 200) {
                button.enabled = enabled;
            }
        }
    }

    private int parse(int index, int fallback, int min, int max) {
        try {
            return MathHelper.clamp(Integer.parseInt(fields.get(index).getText()), min, max);
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    @Override
    public void updateScreen() {
        for (GuiTextField field : fields) {
            field.updateCursorCounter();
        }
        for (GuiTextField row : whitelistRows) {
            row.updateCursorCounter();
        }
        updateSaveButton();
    }

    @Override
    protected void keyTyped(char typedChar, int keyCode) throws IOException {
        for (GuiTextField field : fields) {
            if (field.getVisible()) {
                field.textboxKeyTyped(typedChar, keyCode);
            }
        }
        for (GuiTextField row : whitelistRows) {
            if (row.getVisible()) {
                row.textboxKeyTyped(typedChar, keyCode);
            }
        }
        updateSaveButton();
        super.keyTyped(typedChar, keyCode);
    }

    @Override
    protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
        if (mouseButton == 0 && beginWhitelistScrollbarDrag(mouseX, mouseY)) {
            return;
        }
        for (GuiTextField field : fields) {
            if (field.getVisible()) {
                field.mouseClicked(mouseX, mouseY, mouseButton);
            } else {
                field.setFocused(false);
            }
        }
        for (GuiTextField row : whitelistRows) {
            if (row.getVisible()) {
                row.mouseClicked(mouseX, mouseY, mouseButton);
            } else {
                row.setFocused(false);
            }
        }
        super.mouseClicked(mouseX, mouseY, mouseButton);
    }

    @Override
    protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
        if (draggingWhitelistScrollbar) {
            applyWhitelistScrollbarDrag(mouseY);
            return;
        }
        super.mouseClickMove(mouseX, mouseY, clickedMouseButton, timeSinceLastClick);
    }

    @Override
    protected void mouseReleased(int mouseX, int mouseY, int state) {
        if (draggingWhitelistScrollbar) {
            draggingWhitelistScrollbar = false;
            return;
        }
        super.mouseReleased(mouseX, mouseY, state);
    }

    private ScrollbarGeometry whitelistScrollbarGeometry() {
        int max = maxWhitelistScroll();
        if (max <= 0 || whitelistLineCount <= 0) {
            return null;
        }
        int trackX = whitelistX + whitelistWidth + 2;
        int trackTop = whitelistBaseY;
        int trackHeight = whitelistViewportBottom - whitelistBaseY;
        int thumbHeight = Math.max(10, trackHeight * whitelistVisibleRows / whitelistLineCount);
        int travel = Math.max(0, trackHeight - thumbHeight);
        int thumbY = trackTop + (int) Math.round(travel * (double) whitelistScrollRow / max);
        return new ScrollbarGeometry(trackX, trackTop, trackHeight, thumbY, thumbHeight, travel);
    }

    private boolean beginWhitelistScrollbarDrag(int mouseX, int mouseY) {
        ScrollbarGeometry geometry = whitelistScrollbarGeometry();
        if (geometry == null) {
            return false;
        }
        if (mouseX < geometry.trackX() - 3 || mouseX >= geometry.trackX() + 7
                || mouseY < geometry.top() || mouseY >= geometry.top() + geometry.height()) {
            return false;
        }
        if (mouseY >= geometry.thumbY() && mouseY < geometry.thumbY() + geometry.thumbHeight()) {
            whitelistScrollbarGrabOffset = mouseY - geometry.thumbY();
        } else {
            whitelistScrollbarGrabOffset = geometry.thumbHeight() / 2;
            draggingWhitelistScrollbar = true;
            applyWhitelistScrollbarDrag(mouseY);
            return true;
        }
        draggingWhitelistScrollbar = true;
        return true;
    }

    private void applyWhitelistScrollbarDrag(int mouseY) {
        ScrollbarGeometry geometry = whitelistScrollbarGeometry();
        if (geometry == null || geometry.travel() <= 0) {
            return;
        }
        double position = MathHelper.clamp(mouseY - whitelistScrollbarGrabOffset - geometry.top(),
                0, geometry.travel());
        int next = (int) Math.round(position / geometry.travel() * maxWhitelistScroll());
        next = MathHelper.clamp(next, 0, maxWhitelistScroll());
        if (next != whitelistScrollRow) {
            captureWhitelistDraft();
            whitelistScrollRow = next;
            layoutWhitelistRows();
        }
    }

    @Override
    public void handleMouseInput() throws IOException {
        int wheel = Mouse.getEventDWheel();
        if (wheel != 0) {
            int mouseX = Mouse.getEventX() * width / mc.displayWidth;
            int mouseY = height - Mouse.getEventY() * height / mc.displayHeight - 1;
            if (editingRules && insideWhitelistViewport(mouseX, mouseY) && scrollWhitelist(wheel)) {
                return;
            }
        }
        super.handleMouseInput();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawRect(0, 0, width, height, BACKGROUND_COLOR);
        int left = contentLeft();
        int columnWidth = columnWidth();
        int right = left + columnWidth * 2 + COLUMN_GAP;

        String title = fontRenderer.trimStringToWidth(I18n.format("screen.veinminerplus.config.title"),
                right - left - 78);
        fontRenderer.drawString(title, left + (right - left - 78 - fontRenderer.getStringWidth(title)) / 2,
                6, TEXT_COLOR);

        if (!editingRules) {
            // Draw field groups with improved styling
            int sectionTop = contentTop;

            // Normal Mining Section
            drawSectionHeader(left, sectionTop, right, "screen.veinminerplus.config.section.normal");
            int normalRowStart = sectionTop + SECTION_HEADER_HEIGHT + 2;
            drawFieldSection(left, normalRowStart, columnWidth, right, 0, 1);

            // Blast Mining Section
            int blastTop = normalRowStart + fieldRowHeight + SECTION_SPACING;
            drawSectionHeader(left, blastTop, right, "screen.veinminerplus.config.section.blast");
            int blastRowStart = blastTop + SECTION_HEADER_HEIGHT + 2;
            drawFieldSection(left, blastRowStart, columnWidth, right, 2, 4);

            // Performance Section
            int perfTop = blastRowStart + fieldRowHeight * 2 + SECTION_SPACING;
            drawSectionHeader(left, perfTop, right, "screen.veinminerplus.config.section.performance");
            int perfRowStart = perfTop + SECTION_HEADER_HEIGHT + 2;
            drawFieldSection(left, perfRowStart, columnWidth, right, 5, 6);

            // Player Behavior Section
            int playerTop = perfRowStart + fieldRowHeight + SECTION_SPACING;
            drawSectionHeader(left, playerTop, right, "screen.veinminerplus.config.section.player");
        }

        // Draw all fields
        for (int i = 0; i < fields.size(); i++) {
            fields.get(i).drawTextBox();
        }

        if (editingRules && !whitelistRows.isEmpty()) {
            for (GuiTextField row : whitelistRows) {
                row.drawTextBox();
            }
            drawWhitelistScrollbar();
        }

        super.drawScreen(mouseX, mouseY, partialTicks);

        // Draw tooltips
        for (int i = 0; i < fields.size(); i++) {
            GuiTextField field = fields.get(i);
            if (!field.getVisible()) {
                continue;
            }
            if (mouseX >= field.x && mouseX < field.x + field.width
                    && mouseY >= field.y - 11 && mouseY < field.y + field.height) {
                List<String> tooltip = new ArrayList<String>();
                tooltip.add(I18n.format(FIELD_LABELS[i]));
                tooltip.add(FIELD_MINS[i] + " - " + FIELD_MAXES[i]);
                String descriptionKey = FIELD_LABELS[i] + ".description";
                String description = I18n.format(descriptionKey);
                // I18n returns the key unchanged when no translation exists.
                if (!descriptionKey.equals(description)) {
                    tooltip.addAll(fontRenderer.listFormattedStringToWidth(description, 200));
                }
                drawHoveringText(tooltip, mouseX, mouseY);
                break;
            }
        }
        for (GuiButton button : buttonList) {
            if (mouseX < button.x || mouseX >= button.x + button.width
                    || mouseY < button.y || mouseY >= button.y + button.height) {
                continue;
            }
            if (button.id == 200 && !button.enabled) {
                drawHoveringText(fontRenderer.listFormattedStringToWidth(
                        I18n.format("screen.veinminerplus.config.rules_too_long",
                                NetworkHandler.MAX_WHITELIST_TEXT_LENGTH), 220), mouseX, mouseY);
                break;
            }
            if (button.id == 103) {
                // Mode button: explain every mode including the region picker.
                drawHoveringText(fontRenderer.listFormattedStringToWidth(
                        I18n.format("screen.veinminerplus.config.mode.description"), 220), mouseX, mouseY);
                break;
            }
        }
    }

    private void drawSectionHeader(int x, int y, int right, String translationKey) {
        fontRenderer.drawString(I18n.format(translationKey), x, y + 4, MUTED_TEXT_COLOR);
    }

    private void drawFieldSection(int left, int startY, int columnWidth, int right, int startField, int endField) {
        for (int i = startField; i <= endField && i < fields.size(); i++) {
            int x = left + ((i - startField) % 2) * (columnWidth + COLUMN_GAP);
            int y = startY + ((i - startField) / 2) * fieldRowHeight;
            String label = fontRenderer.trimStringToWidth(I18n.format(FIELD_LABELS[i]), columnWidth);
            fontRenderer.drawString(label, x, y - 10, TEXT_COLOR);
            fields.get(i).drawTextBox();
        }
    }

    private void drawWhitelistScrollbar() {
        ScrollbarGeometry geometry = whitelistScrollbarGeometry();
        if (geometry == null) {
            return;
        }
        drawRect(geometry.trackX(), geometry.top(), geometry.trackX() + 4,
                geometry.top() + geometry.height(), SCROLL_TRACK_COLOR);
        drawRect(geometry.trackX() + 1, geometry.thumbY(), geometry.trackX() + 3,
                geometry.thumbY() + geometry.thumbHeight(), SCROLL_THUMB_COLOR);
    }

    private static final class ScrollbarGeometry {
        private final int trackX;
        private final int top;
        private final int height;
        private final int thumbY;
        private final int thumbHeight;
        private final int travel;

        private ScrollbarGeometry(int trackX, int top, int height, int thumbY, int thumbHeight, int travel) {
            this.trackX = trackX;
            this.top = top;
            this.height = height;
            this.thumbY = thumbY;
            this.thumbHeight = thumbHeight;
            this.travel = travel;
        }

        private int trackX() {
            return trackX;
        }

        private int top() {
            return top;
        }

        private int height() {
            return height;
        }

        private int thumbY() {
            return thumbY;
        }

        private int thumbHeight() {
            return thumbHeight;
        }

        private int travel() {
            return travel;
        }
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
