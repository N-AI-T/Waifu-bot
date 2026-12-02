package com.waifubot.client;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.platform.InputConstants;
import com.waifubot.WaifuBot;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ClientRegistry;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.CompletableFuture;

@Mod.EventBusSubscriber(modid = WaifuBot.ID, value = Dist.CLIENT)
public final class BotClient {
    private static final KeyMapping KEY = new KeyMapping("key.waifubot.open", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_K, "key.categories.waifubot");
    private static final int HISTORY_LIMIT = 12;
    private static final int TRANSCRIPT_LIMIT = 80;
    private static final int ANSWER_LIMIT = 6000;
    private static final GameContext CONTEXT = new GameContext();
    private static final ArrayDeque<OpenAiClient.Turn> HISTORY = new ArrayDeque<>();
    private static final ArrayDeque<Line> TRANSCRIPT = new ArrayDeque<>();

    private static BotConfig config;
    private static Component configError;
    private static boolean busy;
    private static int revision;
    private static int requestId;

    record Line(Component text, int color) {}

    @Mod.EventBusSubscriber(modid = WaifuBot.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void onSetup(FMLClientSetupEvent event) {
            event.enqueueWork(() -> {
                ClientRegistry.registerKeyBinding(KEY);
                try {
                    config = BotConfig.load();
                } catch (IOException | RuntimeException e) {
                    config = BotConfig.DEFAULT;
                    configError = label("settings.load_error");
                }
            });
        }
    }

    @SubscribeEvent
    public static void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft game = Minecraft.getInstance();
        while (KEY.consumeClick()) {
            if (game.player != null && game.screen == null) {
                game.setScreen(new BotScreen());
            }
        }
    }

    @SubscribeEvent
    public static void onChat(ClientChatReceivedEvent event) {
        if (event.getType() != ChatType.GAME_INFO && Minecraft.getInstance().getConnection() != null) {
            CONTEXT.recordChat(event.getMessage().getString());
        }
    }

    @SubscribeEvent
    public static void onDisconnect(ClientPlayerNetworkEvent.LoggedOutEvent event) {
        CONTEXT.clear();
        resetConversation();
    }

    static BotConfig config() {
        return config == null ? BotConfig.DEFAULT : config;
    }

    static Component configError() {
        return configError;
    }

    static boolean busy() {
        return busy;
    }

    static int revision() {
        return revision;
    }

    static List<Line> transcript() {
        return List.copyOf(TRANSCRIPT);
    }

    static Component label(String key, Object... arguments) {
        return new TranslatableComponent("waifubot." + key, arguments);
    }

    static void saveSettings(BotConfig settings, String newKey, boolean removeKey) throws IOException {
        URI endpoint = BotConfig.baseUri(settings.apiUrl());
        if (removeKey || !newKey.isEmpty()) {
            String previousKey = Credentials.read(endpoint);
            changeKey(endpoint, newKey, removeKey);
            try {
                settings.save();
            } catch (IOException e) {
                try {
                    changeKey(endpoint, previousKey, previousKey.isEmpty());
                } catch (BotException restoreError) {
                    e.addSuppressed(restoreError);
                }
                throw e;
            }
        } else {
            settings.save();
        }
        if (!settings.equals(config()) || removeKey || !newKey.isEmpty()) {
            resetConversation();
        }
        config = settings;
        configError = null;
    }

    private static void changeKey(URI endpoint, String key, boolean remove) {
        if (remove) {
            Credentials.remove(endpoint);
        } else {
            Credentials.save(endpoint, key);
        }
    }

    static void ask(String question, boolean publicReply) {
        Minecraft game = Minecraft.getInstance();
        ClientPacketListener connection = game.getConnection();
        if (busy || connection == null || game.player == null || question.isBlank()) {
            return;
        }
        if (configError != null) {
            append(configError, 0xFF9C8E);
            return;
        }
        append(new TextComponent(game.player.getName().getString() + ": " + question), 0xA9DBFF);
        BotConfig selected = config();
        URI endpoint = BotConfig.baseUri(selected.apiUrl());
        try {
            OpenAiClient api = new OpenAiClient(endpoint, Credentials.read(endpoint));
            int id = ++requestId;
            busy = true;
            api.ask(selected, List.copyOf(HISTORY), question, publicReply,
                            (name, arguments) -> lookup(game, connection, id, name, arguments))
                    .whenComplete((answer, error) -> game.execute(
                            () -> receive(game, connection, id, selected, question, answer, error, publicReply)));
        } catch (RuntimeException error) {
            busy = false;
            append(BotException.describe(error), 0xFF9C8E);
        }
    }

    private static CompletableFuture<JsonObject> lookup(Minecraft game, ClientPacketListener connection,
            int id, String name, JsonObject arguments) {
        return game.submit(() -> {
            if (requestId != id || game.getConnection() != connection || game.player == null) {
                throw new BotException("error.world_changed");
            }
            try {
                return CONTEXT.read(name, arguments);
            } catch (RuntimeException e) {
                return GameContext.error("The current game or mod did not expose this data.");
            }
        });
    }

    private static void receive(Minecraft game, ClientPacketListener connection, int id, BotConfig selected,
            String question, String answer, Throwable error, boolean publicReply) {
        if (id != requestId) {
            return;
        }
        busy = false;
        if (game.getConnection() != connection || game.player == null) {
            return;
        }
        if (error != null) {
            append(BotException.describe(error), 0xFF9C8E);
            return;
        }
        String prefix = "[" + selected.botName() + "] ";
        String boundedAnswer = cleanAnswer(answer);
        String display = boundedAnswer;
        if (publicReply) {
            display = GameContext.clean(boundedAnswer, 256 - prefix.length()).strip();
            if (display.isEmpty()) {
                append(label("error.empty"), 0xFF9C8E);
                return;
            }
            String outgoing = prefix + display;
            String allowed = ForgeEventFactory.onClientSendMessage(outgoing);
            if (allowed.isBlank() || !allowed.startsWith(prefix)) {
                append(label("error.chat_cancelled"), 0xFF9C8E);
            } else {
                String chatReply = GameContext.clean(allowed.substring(prefix.length()), 256 - prefix.length());
                if (!chatReply.isEmpty()) {
                    game.gui.getChat().addRecentChat(prefix + chatReply);
                    game.player.chat(prefix + chatReply);
                }
            }
        }
        append(new TextComponent(prefix + display), 0xF8C7F5);
        HISTORY.addLast(new OpenAiClient.Turn(question, display.substring(0,
                display.offsetByCodePoints(0, Math.min(1800, display.codePointCount(0, display.length()))))));
        if (HISTORY.size() > HISTORY_LIMIT) {
            HISTORY.removeFirst();
        }
    }

    private static String cleanAnswer(String answer) {
        String clean = answer.replaceAll("[\\p{Cntrl}&&[^\\n]]|§", " ");
        int end = Math.min(clean.length(), ANSWER_LIMIT);
        if (end > 0 && Character.isHighSurrogate(clean.charAt(end - 1))) {
            end--;
        }
        return clean.substring(0, end).strip();
    }

    private static void append(Component line, int color) {
        TRANSCRIPT.addLast(new Line(line, color));
        if (TRANSCRIPT.size() > TRANSCRIPT_LIMIT) {
            TRANSCRIPT.removeFirst();
        }
        revision++;
    }

    private static void resetConversation() {
        busy = false;
        requestId++;
        HISTORY.clear();
        TRANSCRIPT.clear();
        revision++;
    }
}
