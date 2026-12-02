package com.waifubot.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

record GameChatMessage(UUID sender, String name, String text, boolean publicChat) {
    private static final UUID SYSTEM = new UUID(0, 0);
    private static final Pattern FORMATTED_CHAT = Pattern.compile("^<([A-Za-z0-9_]{1,16})>\\s*(.*)$");

    static GameChatMessage from(Minecraft game, ClientPacketListener connection, ClientChatReceivedEvent event) {
        Component component = event.getMessage();
        UUID sender = event.getSenderUUID();
        String name = senderName(game, connection, sender);
        boolean publicChat = event.getType() == ChatType.CHAT;
        String text = component.getString();
        if (component instanceof TranslatableComponent translated
                && translated.getKey().equals("chat.type.text") && translated.getArgs().length >= 2) {
            publicChat = true;
            String displayed = asString(translated.getArgs()[0]);
            if (name == null && (sender == null || SYSTEM.equals(sender))) {
                var player = connection.getPlayerInfo(displayed);
                if (player != null) {
                    sender = player.getProfile().getId();
                    name = player.getProfile().getName();
                }
            }
            text = asString(translated.getArgs()[1]);
        } else if (component instanceof TranslatableComponent translated
                && (translated.getKey().startsWith("commands.message.")
                    || translated.getKey().startsWith("chat.type.team."))) {
            publicChat = false;
        } else if (publicChat && name != null) {
            var formatted = FORMATTED_CHAT.matcher(text);
            if (formatted.matches() && name.equalsIgnoreCase(formatted.group(1))) {
                text = formatted.group(2);
            }
        }
        return new GameChatMessage(name == null ? null : sender, name, GameContext.clean(text, 600), publicChat);
    }

    private static String senderName(Minecraft game, ClientPacketListener connection, UUID sender) {
        if (sender == null || SYSTEM.equals(sender)) {
            return null;
        }
        if (game.player != null && game.player.getUUID().equals(sender)) {
            return game.player.getGameProfile().getName();
        }
        var player = connection.getPlayerInfo(sender);
        return player == null ? null : player.getProfile().getName();
    }

    boolean isBotReply(BotConfig config) {
        String body = text.stripLeading();
        if (body.startsWith("<")) {
            int end = body.indexOf('>');
            if (end >= 0) body = body.substring(end + 1).stripLeading();
        }
        return startsWithTag(body, config.botName()) || startsWithTag(body, "Найт") || startsWithTag(body, "NAIT");
    }

    private static boolean startsWithTag(String text, String name) {
        String tag = "[" + name + "]";
        return text.regionMatches(true, 0, tag, 0, tag.length());
    }

    private static String asString(Object arg) {
        return arg instanceof Component component ? component.getString() : String.valueOf(arg);
    }

    static Pattern triggers(BotConfig settings) {
        List<String> terms = new ArrayList<>();
        terms.add(Pattern.quote(settings.botName()));
        for (String word : settings.triggerWords().split("[,;]")) {
            if (!word.isBlank()) terms.add(Pattern.quote(word.strip()));
        }
        return Pattern.compile("(?<![\\p{L}\\p{N}_])(?:" + String.join("|", terms) + ")(?![\\p{L}\\p{N}_])",
                Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }
}
