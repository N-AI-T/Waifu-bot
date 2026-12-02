package com.waifubot.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraftforge.client.gui.ScrollPanel;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.List;

import static com.waifubot.client.BotClient.label;

final class BotScreen extends Screen {
    private EditBox input;
    private Button ask;
    private Button publish;
    private Transcript transcript;

    BotScreen() {
        super(label("title"));
    }

    @Override
    protected void init() {
        minecraft.keyboardHandler.setSendRepeatsToGui(true);
        int contentWidth = Math.min(620, width - 24);
        int left = (width - contentWidth) / 2;
        int buttonWidth = (contentWidth - 12) / 3;
        int bottom = height - 29;
        String draft = input == null ? "" : input.getValue();
        addRenderableWidget(new Button(left, 9, 96, 20, label("chat.tab"), button -> {})).active = false;
        addRenderableWidget(new Button(left + 102, 9, 110, 20, label("settings.tab"),
                button -> minecraft.setScreen(new BotSettingsScreen(this))));

        transcript = addRenderableWidget(new Transcript(contentWidth, Math.max(20, height - 110), left, 35));
        input = new EditBox(font, left, bottom - 26, contentWidth, 20, label("chat.input"));
        input.setMaxLength(1200);
        input.setValue(draft);
        input.setSuggestion(input.getValue().isEmpty() ? label("chat.input").getString() : null);
        input.setResponder(value -> {
            input.setSuggestion(value.isEmpty() ? label("chat.input").getString() : null);
            updateButtons();
        });
        addRenderableWidget(input);
        setFocused(input);
        input.setFocus(true);

        ask = addRenderableWidget(new Button(left, bottom, buttonWidth, 20, label("chat.ask"),
                button -> submit(false)));
        publish = addRenderableWidget(new Button(left + buttonWidth + 6, bottom, buttonWidth, 20,
                label("chat.publish"), button -> submit(true)));
        addRenderableWidget(new Button(left + 2 * (buttonWidth + 6), bottom, contentWidth - 2 * (buttonWidth + 6),
                20, label("close"), button -> onClose()));
        updateButtons();
    }

    @Override
    public void tick() {
        input.tick();
        transcript.refresh();
        updateButtons();
    }

    private void updateButtons() {
        boolean ready = !input.getValue().isBlank() && BotClient.configError() == null;
        ask.active = ready;
        publish.active = ready;
    }

    private void submit(boolean publicReply) {
        if (!ask.active) {
            return;
        }
        if (BotClient.ask(input.getValue().strip(), publicReply)) input.setValue("");
        setFocused(input);
        input.setFocus(true);
        transcript.refresh();
    }

    @Override
    public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (input.isFocused() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER)) {
            submit(false);
            return true;
        }
        return super.keyPressed(key, scanCode, modifiers);
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float partialTick) {
        renderBackground(pose);
        Component status = BotClient.configError();
        if (status == null) {
            int waiting = BotClient.waiting();
            status = waiting > 0 ? label("chat.queue", waiting)
                    : label(BotClient.busy() ? "chat.wait" : "chat.hint");
        }
        font.draw(pose, font.plainSubstrByWidth(status.getString(), transcript.widthForText()),
                (width - transcript.widthForText()) / 2f, height - 70, 0xCBCBD8);
        super.render(pose, mouseX, mouseY, partialTick);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        minecraft.keyboardHandler.setSendRepeatsToGui(false);
    }

    private final class Transcript extends ScrollPanel {
        private static final int LINE_HEIGHT = 11;
        private int currentRevision = -1;
        private List<RenderedLine> lines = List.of();

        Transcript(int width, int height, int left, int top) {
            super(BotScreen.this.minecraft, width, height, top, left);
            refresh();
        }

        int widthForText() {
            return width - 14;
        }

        void refresh() {
            if (currentRevision == BotClient.revision()) {
                return;
            }
            currentRevision = BotClient.revision();
            List<RenderedLine> wrapped = new ArrayList<>();
            for (BotClient.Line entry : BotClient.transcript()) {
                for (FormattedCharSequence line : font.split(entry.text(), widthForText())) {
                    wrapped.add(new RenderedLine(line, entry.color()));
                }
            }
            lines = wrapped;
            scrollDistance = Math.max(0, getContentHeight() - height + border);
        }

        @Override
        protected int getContentHeight() {
            return lines.size() * LINE_HEIGHT + 3;
        }

        @Override
        protected void drawPanel(PoseStack pose, int entryRight, int relativeY,
                                 com.mojang.blaze3d.vertex.Tesselator tesselator, int mouseX, int mouseY) {
            if (lines.isEmpty()) {
                font.draw(pose, label("chat.empty"), left + 5, relativeY, 0xA8A8B8);
            }
            int y = relativeY;
            for (RenderedLine line : lines) {
                if (y + LINE_HEIGHT >= top && y < bottom) {
                    font.draw(pose, line.text(), left + 5, y, line.color());
                }
                y += LINE_HEIGHT;
            }
        }

        @Override
        public NarrationPriority narrationPriority() {
            return NarrationPriority.NONE;
        }

        @Override
        public void updateNarration(net.minecraft.client.gui.narration.NarrationElementOutput output) {}
    }

    private record RenderedLine(FormattedCharSequence text, int color) {}
}
