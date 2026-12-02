package com.waifubot.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.util.FormattedCharSequence;

import java.io.IOException;
import java.net.URI;
import java.util.List;

import static com.waifubot.client.BotClient.label;

final class BotSettingsScreen extends Screen {
    private final BotScreen chatScreen;
    private EditBox url;
    private EditBox model;
    private EditBox name;
    private EditBox key;
    private Button modelsButton;
    private Button clearKey;
    private String prompt;
    private Behavior behavior;
    private String keyDraft = "";
    private String selectedModel;
    private boolean removeKey;
    private boolean loadingModels;
    private Component status;
    private int statusColor = 0xCCCCDD;
    private int left;
    private int fieldWidth;

    record Behavior(String triggers, boolean autoReply, boolean notifications, boolean narrate) {}

    BotSettingsScreen(BotScreen chatScreen) {
        super(label("settings.tab"));
        this.chatScreen = chatScreen;
        BotConfig config = BotClient.config();
        prompt = config.systemPrompt();
        behavior = new Behavior(config.triggerWords(), config.autoReply(), config.notifications(), config.narrate());
    }

    @Override
    protected void init() {
        minecraft.keyboardHandler.setSendRepeatsToGui(true);
        fieldWidth = Math.min(530, width - 24);
        left = (width - fieldWidth) / 2;
        addRenderableWidget(new Button(left, 9, 96, 20, label("chat.tab"), button -> onClose()));
        addRenderableWidget(new Button(left + 102, 9, 110, 20, getTitle(), button -> {})).active = false;
        BotConfig defaults = BotClient.config();
        url = field("url", 44, fieldWidth, BotConfig.URL_LIMIT, value(url, defaults.apiUrl()));
        String modelValue = selectedModel == null ? value(model, defaults.model()) : selectedModel;
        selectedModel = null;
        model = field("model", 77, fieldWidth - 96, BotConfig.MODEL_LIMIT, modelValue);
        modelsButton = addRenderableWidget(new Button(left + fieldWidth - 90, 77, 90, 20,
                label("settings.models"), button -> listModels()));
        modelsButton.active = !loadingModels;
        name = field("name", 110, fieldWidth, BotConfig.NAME_LIMIT, value(name, defaults.botName()));
        key = addRenderableWidget(new EditBox(font, left, 143, fieldWidth - 96, 20, label("settings.key")) {
            @Override
            public boolean keyPressed(int code, int scanCode, int modifiers) {
                return (isFocused() && (Screen.isCopy(code) || Screen.isCut(code)))
                        || super.keyPressed(code, scanCode, modifiers);
            }

            @Override
            protected MutableComponent createNarrationMessage() {
                return label("settings.key").copy();
            }
        });
        key.setMaxLength(Credentials.KEY_LIMIT);
        key.setFormatter((value, offset) -> FormattedCharSequence.forward("*".repeat(value.length()), Style.EMPTY));
        key.setValue(keyDraft);
        key.setResponder(value -> {
            keyDraft = value;
            if (!value.isEmpty()) {
                removeKey = false;
                updateKeyControls();
            }
        });
        clearKey = addRenderableWidget(new Button(left + fieldWidth - 90, 143, 90, 20,
                label("settings.clear_key"), button -> {
                    removeKey = !removeKey;
                    if (removeKey) {
                        key.setValue("");
                    }
                    updateKeyControls();
                }));
        updateKeyControls();
        int halfWidth = (fieldWidth - 6) / 2;
        addRenderableWidget(new Button(left, 174, halfWidth, 20, label("settings.edit_prompt"),
                button -> minecraft.setScreen(new PromptScreen(this, prompt))));
        addRenderableWidget(new Button(left + halfWidth + 6, 174, halfWidth, 20, label("settings.behavior"),
                button -> minecraft.setScreen(new BotBehaviorScreen(this, behavior))));
        addRenderableWidget(new Button(left, height - 26, (fieldWidth - 6) / 2, 20,
                label("settings.save"), button -> save()));
        addRenderableWidget(new Button(left + (fieldWidth - 6) / 2 + 6, height - 26, fieldWidth / 2 - 3, 20,
                label("cancel"), button -> onClose()));
    }

    private static String value(EditBox field, String fallback) {
        return field == null ? fallback : field.getValue();
    }

    private EditBox field(String label, int y, int size, int max, String value) {
        EditBox field = new EditBox(font, left, y, size, 20, label("settings." + label));
        field.setMaxLength(max);
        field.setValue(value);
        return addRenderableWidget(field);
    }

    private void updateKeyControls() {
        if (clearKey != null) {
            clearKey.setMessage(label(removeKey ? "settings.undo_clear" : "settings.clear_key"));
        }
        key.setSuggestion(keyDraft.isEmpty() && !removeKey ? label("settings.key_placeholder").getString() : null);
    }

    private void save() {
        try {
            BotConfig config = new BotConfig(url.getValue(), model.getValue(), name.getValue(), prompt,
                    behavior.triggers(), behavior.autoReply(), behavior.notifications(), behavior.narrate()).validated();
            BotClient.saveSettings(config, Credentials.validate(key.getValue()), removeKey);
            onClose();
        } catch (BotException e) {
            setError(BotException.describe(e));
        } catch (IOException e) {
            setError(label("settings.save_error"));
        }
    }

    private void listModels() {
        try {
            URI endpoint = BotConfig.baseUri(url.getValue());
            String draft = Credentials.validate(key.getValue());
            String apiKey = removeKey || !draft.isEmpty() ? draft : Credentials.read(endpoint);
            loadingModels = true;
            modelsButton.active = false;
            status = label("settings.loading_models");
            statusColor = 0xCCCCDD;
            new NaitClient(endpoint, apiKey).models().whenComplete((models, error) ->
                    minecraft.execute(() -> showModels(endpoint, models, error)));
        } catch (BotException e) {
            setError(BotException.describe(e));
        }
    }

    private void showModels(URI endpoint, List<String> models, Throwable error) {
        loadingModels = false;
        status = null;
        modelsButton.active = true;
        if (minecraft.screen != this) {
            return;
        }
        try {
            if (!endpoint.equals(BotConfig.baseUri(url.getValue()))) {
                return;
            }
        } catch (BotException ignored) {
            return;
        }
        if (error != null || models.isEmpty()) {
            setError(label("settings.models_error"));
        } else {
            minecraft.setScreen(new ModelScreen(this, models));
        }
    }

    void selectModel(String modelId) {
        selectedModel = modelId;
        minecraft.setScreen(this);
    }

    void editPrompt(String value) {
        prompt = value;
        minecraft.setScreen(this);
    }

    void editBehavior(Behavior value) {
        behavior = value;
        minecraft.setScreen(this);
    }

    private void setError(Component message) {
        status = message;
        statusColor = 0xFF9C8E;
    }

    @Override
    public void tick() {
        url.tick();
        model.tick();
        name.tick();
        key.tick();
    }

    @Override
    public void onClose() {
        key.setValue("");
        minecraft.setScreen(chatScreen);
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float partialTick) {
        renderBackground(pose);
        font.draw(pose, label("settings.url"), left, 34, 0xFFFFFF);
        font.draw(pose, label("settings.model"), left, 67, 0xFFFFFF);
        font.draw(pose, label("settings.name"), left, 100, 0xFFFFFF);
        font.draw(pose, label(Credentials.isPersistent() ? "settings.key_windows" : "settings.key_session"),
                left, 133, 0xFFFFFF);
        if (status != null) {
            String visible = font.plainSubstrByWidth(status.getString(), fieldWidth);
            font.draw(pose, visible, left, 199, statusColor);
            if (!visible.equals(status.getString()) && mouseX >= left && mouseX < left + fieldWidth
                    && mouseY >= 197 && mouseY < 209) {
                renderTooltip(pose, status, mouseX, mouseY);
            }
        }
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

    private static final class ModelScreen extends Screen {
        private final BotSettingsScreen settings;
        private final List<String> models;
        private int page;
        private int pageSize;

        ModelScreen(BotSettingsScreen settings, List<String> models) {
            super(label("settings.pick_model"));
            this.settings = settings;
            this.models = models;
        }

        @Override
        protected void init() {
            pageSize = Math.max(1, (height - 60) / 23);
            page = Math.min(page, (models.size() - 1) / pageSize);
            int contentWidth = Math.min(530, width - 24);
            int x = (width - contentWidth) / 2;
            for (int i = 0; i < pageSize && page * pageSize + i < models.size(); i++) {
                String id = models.get(page * pageSize + i);
                Component visible = new TextComponent(font.plainSubstrByWidth(id, contentWidth - 12));
                addRenderableWidget(new Button(x, 29 + i * 23, contentWidth, 20, visible,
                        button -> settings.selectModel(id),
                        (button, pose, mouseX, mouseY) ->
                                renderTooltip(pose, new TextComponent(id), mouseX, mouseY)));
            }
            int y = height - 26;
            addRenderableWidget(new Button(x, y, 36, 20, new TextComponent("<"),
                    button -> move(-1))).active = page > 0;
            addRenderableWidget(new Button(x + 41, y, 36, 20, new TextComponent(">"),
                    button -> move(1))).active = (page + 1) * pageSize < models.size();
            addRenderableWidget(new Button(x + contentWidth - 78, y, 78, 20, label("cancel"),
                    button -> onClose()));
        }

        private void move(int amount) {
            page += amount;
            clearWidgets();
            init();
        }

        @Override
        public void render(PoseStack pose, int mouseX, int mouseY, float partialTick) {
            renderBackground(pose);
            drawCenteredString(pose, font, getTitle(), width / 2, 11, 0xFFFFFF);
            drawCenteredString(pose, font, (page + 1) + " / " + ((models.size() - 1) / pageSize + 1),
                    width / 2, height - 20, 0xCCCCDD);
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
    }
}
