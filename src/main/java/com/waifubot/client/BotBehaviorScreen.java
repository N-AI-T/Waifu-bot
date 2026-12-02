package com.waifubot.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;

import static com.waifubot.client.BotClient.label;

final class BotBehaviorScreen extends Screen {
    private final BotSettingsScreen parent;
    private final BotSettingsScreen.Behavior initial;
    private EditBox triggers;
    private Checkbox autoReply;
    private Checkbox notifications;
    private Checkbox narrate;
    private int left;
    private int contentWidth;

    BotBehaviorScreen(BotSettingsScreen parent, BotSettingsScreen.Behavior initial) {
        super(label("settings.behavior"));
        this.parent = parent;
        this.initial = initial;
    }

    @Override
    protected void init() {
        minecraft.keyboardHandler.setSendRepeatsToGui(true);
        contentWidth = Math.min(530, width - 24);
        left = (width - contentWidth) / 2;
        String draft = triggers == null ? initial.triggers() : triggers.getValue();
        triggers = new EditBox(font, left, 47, contentWidth, 20, label("settings.triggers"));
        triggers.setMaxLength(BotConfig.TRIGGERS_LIMIT);
        triggers.setValue(draft);
        addRenderableWidget(triggers);
        autoReply = toggle("auto_reply", 87, autoReply, initial.autoReply());
        notifications = toggle("notifications", 113, notifications, initial.notifications());
        narrate = toggle("narrate", 139, narrate, initial.narrate());
        int buttonWidth = (contentWidth - 6) / 2;
        addRenderableWidget(new Button(left, height - 26, buttonWidth, 20, label("settings.apply"),
                button -> parent.editBehavior(new BotSettingsScreen.Behavior(triggers.getValue(),
                        autoReply.selected(), notifications.selected(), narrate.selected()))));
        addRenderableWidget(new Button(left + buttonWidth + 6, height - 26, buttonWidth, 20, label("cancel"),
                button -> onClose()));
    }

    private Checkbox toggle(String key, int y, Checkbox existing, boolean initialValue) {
        return addRenderableWidget(new Checkbox(left, y, contentWidth, 20, label("settings." + key),
                existing == null ? initialValue : existing.selected()));
    }

    @Override
    public void tick() {
        triggers.tick();
    }

    @Override
    public void render(PoseStack pose, int mouseX, int mouseY, float partialTick) {
        renderBackground(pose);
        drawCenteredString(pose, font, getTitle(), width / 2, 13, 0xFFFFFF);
        font.draw(pose, label("settings.triggers"), left, 36, 0xFFFFFF);
        font.draw(pose, font.plainSubstrByWidth(label("settings.triggers_hint").getString(), contentWidth),
                left, 71, 0xCCCCDD);
        font.draw(pose, font.plainSubstrByWidth(label("settings.narrate_hint").getString(), contentWidth),
                left, 164, 0xCCCCDD);
        super.render(pose, mouseX, mouseY, partialTick);
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        minecraft.keyboardHandler.setSendRepeatsToGui(false);
    }
}
