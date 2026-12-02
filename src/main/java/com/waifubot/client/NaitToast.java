package com.waifubot.client;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.GuiComponent;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastComponent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.util.FormattedCharSequence;

import java.util.List;
import java.util.UUID;

final class NaitToast implements Toast {
    private static final int WIDTH = 236;
    private static final int MAX_LINES = 5;
    private static final long DURATION_MS = 8_000;
    private final Component title;
    private final Component footer;
    private final List<FormattedCharSequence> lines;
    private final UUID session;

    NaitToast(net.minecraft.client.gui.Font font, String name, String answer, Component key, UUID session) {
        title = new TextComponent(font.plainSubstrByWidth(name, WIDTH - 20));
        List<FormattedCharSequence> available = font.split(new TextComponent(answer), WIDTH - 20);
        lines = List.copyOf(available.subList(0, Math.min(MAX_LINES, available.size())));
        footer = BotClient.label(available.size() > MAX_LINES ? "toast.more" : "toast.history", key);
        this.session = session;
    }

    @Override
    public Visibility render(PoseStack pose, ToastComponent toasts, long elapsed) {
        if (!BotClient.isCurrentSession(session) || elapsed >= DURATION_MS) {
            return Visibility.HIDE;
        }
        GuiComponent.fill(pose, 0, 0, width(), height(), 0xF2191621);
        GuiComponent.fill(pose, 0, 0, 3, height(), 0xFFC294F2);
        var font = toasts.getMinecraft().font;
        font.drawShadow(pose, title, 9, 7, 0xF4CCFA);
        int y = 21;
        for (FormattedCharSequence line : lines) {
            font.drawShadow(pose, line, 9, y, 0xF3F0F6);
            y += 10;
        }
        font.drawShadow(pose, footer, 9, y + 4, 0xBBBBCC);
        return Visibility.SHOW;
    }

    @Override
    public int width() {
        return WIDTH;
    }

    @Override
    public int height() {
        return 37 + lines.size() * 10;
    }
}
