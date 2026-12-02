package com.waifubot.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.font.TextFieldHelper;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static com.waifubot.client.BotClient.label;

final class PromptScreen extends Screen {
    private static final int LINE_HEIGHT = 12;
    private static final int TOP = 32;
    private final BotSettingsScreen settings;
    private String text;
    private TextFieldHelper editor;
    private List<Row> rows = List.of();
    private int left;
    private int contentWidth;
    private int shownRows;
    private int firstRow;
    private boolean editing = true;

    PromptScreen(BotSettingsScreen settings, String prompt) {
        super(label("settings.edit_prompt"));
        this.settings = settings;
        text = prompt;
    }

    @Override
    protected void init() {
        minecraft.keyboardHandler.setSendRepeatsToGui(true);
        contentWidth = Math.min(600, width - 24);
        left = (width - contentWidth) / 2;
        shownRows = Math.max(1, (height - TOP - 36) / LINE_HEIGHT);
        rebuildRows();
        if (editor == null) {
            editor = new TextFieldHelper(() -> text, this::replaceText,
                    () -> cleanPaste(minecraft.keyboardHandler.getClipboard()),
                    value -> minecraft.keyboardHandler.setClipboard(value),
                    value -> value.length() <= BotConfig.PROMPT_LIMIT);
            editor.setCursorToEnd();
        }
        keepCursorVisible();
        int y = height - 26;
        int buttonWidth = (contentWidth - 6) / 2;
        addRenderableWidget(new Button(left, y, buttonWidth, 20, label("settings.use_prompt"),
                button -> settings.editPrompt(text)));
        addRenderableWidget(new Button(left + buttonWidth + 6, y, buttonWidth, 20, label("cancel"),
                button -> onClose()));
    }

    private static String cleanPaste(String value) {
        return value.replace("\r\n", "\n").replace('\r', '\n').replace('\t', ' ')
                .replaceAll("[\\p{Cntrl}&&[^\\n]]|§", "");
    }

    private void replaceText(String value) {
        text = value;
        rebuildRows();
    }

    private void rebuildRows() {
        List<Row> lines = new ArrayList<>();
        int start = 0;
        for (String paragraph : text.split("\n", -1)) {
            int paragraphEnd = start + paragraph.length();
            if (paragraph.isEmpty()) {
                lines.add(new Row(start, start));
            }
            while (start < paragraphEnd) {
                String remaining = text.substring(start, paragraphEnd);
                int count = font.plainSubstrByWidth(remaining, contentWidth - 12).length();
                if (count == 0) {
                    count = Character.charCount(remaining.codePointAt(0));
                }
                if (count < remaining.length()) {
                    int space = remaining.lastIndexOf(' ', count - 1);
                    if (space > 0) {
                        count = space + 1;
                    }
                }
                lines.add(new Row(start, start + count));
                start += count;
            }
            start = paragraphEnd + 1;
        }
        rows = lines;
        firstRow = Mth.clamp(firstRow, 0, maxScroll());
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (!editing || key == GLFW.GLFW_KEY_ESCAPE || key == GLFW.GLFW_KEY_TAB) {
            if (key == GLFW.GLFW_KEY_TAB) {
                editing = false;
            }
            return super.keyPressed(key, scanCode, modifiers);
        }
        boolean handled = true;
        switch (key) {
            case GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_KP_ENTER -> editor.insertText("\n");
            case GLFW.GLFW_KEY_UP -> moveVertically(-1);
            case GLFW.GLFW_KEY_DOWN -> moveVertically(1);
            default -> handled = editor.keyPressed(key);
        }
        if (handled) {
            keepCursorVisible();
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char character, int modifiers) {
        if (editing && editor.charTyped(character)) {
            keepCursorVisible();
            return true;
        }
        return super.charTyped(character, modifiers);
    }

    private void moveVertically(int direction) {
        int cursor = editor.getCursorPos();
        int index = rowAt(cursor);
        Row current = rows.get(index);
        int x = font.width(text.substring(current.start(), cursor));
        Row target = rows.get(Mth.clamp(index + direction, 0, rows.size() - 1));
        editor.setCursorPos(position(target, x), hasShiftDown());
    }

    private int rowAt(int cursor) {
        for (int i = rows.size() - 1; i > 0; i--) {
            if (rows.get(i).start() <= cursor) {
                return i;
            }
        }
        return 0;
    }

    private void keepCursorVisible() {
        int row = rowAt(editor.getCursorPos());
        firstRow = Math.min(firstRow, row);
        firstRow = Mth.clamp(Math.max(firstRow, row - shownRows + 1), 0, maxScroll());
    }

    private int maxScroll() {
        return Math.max(0, rows.size() - shownRows);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && inside(mouseX, mouseY)) {
            editing = true;
            setFocused(null);
            editor.setCursorPos(positionAt(mouseX, mouseY), hasShiftDown());
            return true;
        }
        editing = false;
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double deltaX, double deltaY) {
        if (editing && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            editor.setCursorPos(positionAt(mouseX, mouseY), true);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, deltaX, deltaY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
        if (inside(mouseX, mouseY) && amount != 0) {
            firstRow = Mth.clamp(firstRow + (amount > 0 ? -3 : 3), 0, maxScroll());
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, amount);
    }

    private boolean inside(double x, double y) {
        return x >= left && x < left + contentWidth && y >= TOP && y < TOP + shownRows * LINE_HEIGHT + 4;
    }

    private int positionAt(double x, double y) {
        int row = Mth.clamp((int) ((y - TOP - 3) / LINE_HEIGHT), 0, shownRows - 1);
        return position(rows.get(Math.min(rows.size() - 1, row + firstRow)), (int) (x - left - 5));
    }

    private int position(Row row, int x) {
        return row.start() + font.plainSubstrByWidth(text.substring(row.start(), row.end()), Math.max(0, x)).length();
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float partialTick) {
        renderBackground(pose);
        drawCenteredString(pose, font, getTitle(), width / 2, 12, 0xFFFFFF);
        fill(pose, left, TOP, left + contentWidth, TOP + shownRows * LINE_HEIGHT + 4, 0xD0101018);
        int x = left + 5;
        int cursor = editor.getCursorPos();
        int selection = editor.getSelectionPos();
        int cursorRow = rowAt(cursor);
        for (int index = firstRow; index < Math.min(rows.size(), firstRow + shownRows); index++) {
            Row row = rows.get(index);
            int y = TOP + 3 + (index - firstRow) * LINE_HEIGHT;
            int from = Math.max(row.start(), Math.min(cursor, selection));
            int to = Math.min(row.end(), Math.max(cursor, selection));
            if (from < to) {
                fill(pose, x + font.width(text.substring(row.start(), from)), y - 1,
                        x + font.width(text.substring(row.start(), to)), y + 9, 0xA05064A0);
            }
            font.draw(pose, text.substring(row.start(), row.end()), x, y, 0xEEEEEE);
            if (editing && index == cursorRow && (net.minecraft.Util.getMillis() / 500) % 2 == 0) {
                int caret = x + font.width(text.substring(row.start(), cursor));
                fill(pose, caret, y - 1, caret + 1, y + 9, 0xFFF2F2F2);
            }
        }
        super.render(pose, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(settings);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        minecraft.keyboardHandler.setSendRepeatsToGui(false);
    }

    private record Row(int start, int end) {}
}
