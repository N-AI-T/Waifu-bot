package com.waifubot.client;

import com.google.gson.JsonObject;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.blaze3d.platform.InputConstants;
import com.waifubot.WaifuBot;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.NarratorStatus;
import net.minecraft.client.gui.chat.NarratorChatListener;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ClientRegistry;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

@Mod.EventBusSubscriber(modid = WaifuBot.ID, value = Dist.CLIENT)
public final class BotClient {
    private static final KeyMapping KEY = new KeyMapping("key.waifubot.open", InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_K, "key.categories.waifubot");
    private static final int TRANSCRIPT_LIMIT = 80;
    private static final int ANSWER_LIMIT = 6000;
    private static final int QUEUE_LIMIT = 64;
    private static final long PUBLIC_REPLY_INTERVAL = 1_500_000_000L;
    private static final long REQUEST_DELAY_AFTER_FAILURE = 3_000_000_000L;
    private static final GameContext CONTEXT = new GameContext();
    private static final ArrayDeque<Line> TRANSCRIPT = new ArrayDeque<>();
    private static final ArrayDeque<Question> QUEUE = new ArrayDeque<>();

    private static BotConfig config;
    private static Pattern triggers = GameChatMessage.triggers(BotConfig.DEFAULT);
    private static Component configError;
    private static boolean busy;
    private static int revision;
    private static int requestId;
    private static UUID session = UUID.randomUUID();
    private static String sessionRealm;
    private static long nextRequest;
    private static long lastQueueNotice;
    private static boolean warnedNarrator;

    record Line(Component text, int color) {}
    private record Question(String message, UUID sender, String nickname, boolean publicReply, boolean automatic) {
        boolean fromOtherPlayer() {
            return automatic && publicReply;
        }
    }

    @Mod.EventBusSubscriber(modid = WaifuBot.ID, value = Dist.CLIENT, bus = Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent
        public static void onSetup(FMLClientSetupEvent event) {
            event.enqueueWork(() -> {
                ClientRegistry.registerKeyBinding(KEY);
                try {
                    config = BotConfig.load();
                    triggers = GameChatMessage.triggers(config);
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
        CONTEXT.observe(game);
        if (!busy && !QUEUE.isEmpty() && game.player != null && game.getConnection() != null
                && System.nanoTime() - nextRequest >= 0) {
            start(game, game.getConnection(), QUEUE.removeFirst());
        }
        while (KEY.consumeClick()) {
            if (game.player != null && game.screen == null) {
                game.setScreen(new BotScreen());
            }
        }
    }

    @SubscribeEvent
    public static void onClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("nait")
                .then(Commands.literal("mark").then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(context -> editPlace(StringArgumentType.getString(context, "name"), false))))
                .then(Commands.literal("unmark").then(Commands.argument("name", StringArgumentType.greedyString())
                        .executes(context -> editPlace(StringArgumentType.getString(context, "name"), true)))));
    }

    private static int editPlace(String name, boolean remove) {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null || game.level == null || game.getConnection() == null) return 0;
        try {
            if (remove) {
                boolean removed = NamedPlaces.remove(game, name);
                game.player.displayClientMessage(label(removed ? "places.removed" : "places.not_found", name), false);
                return removed ? 1 : 0;
            }
            NamedPlaces.mark(game, name);
            game.player.displayClientMessage(label("places.marked", name), false);
            return 1;
        } catch (IOException e) {
            game.player.displayClientMessage(label("places.io_error"), false);
        } catch (RuntimeException e) {
            game.player.displayClientMessage(e instanceof BotException ? BotException.describe(e)
                    : label("places.io_error"), false);
        }
        return 0;
    }

    @SubscribeEvent
    public static void onChat(ClientChatReceivedEvent event) {
        if (event.getType() == ChatType.GAME_INFO) return;
        Minecraft game = Minecraft.getInstance();
        ClientPacketListener connection = game.getConnection();
        if (connection == null || game.player == null) return;
        GameChatMessage message = GameChatMessage.from(game, connection, event);
        CONTEXT.recordChat(message);
        if (config().autoReply() && configError == null && message.publicChat() && message.sender() != null
                && !message.isBotReply(config()) && triggers.matcher(message.text()).find()) {
            boolean publicReply = !game.player.getUUID().equals(message.sender());
            enqueue(new Question(message.text(), message.sender(), message.name(), publicReply, true));
        }
    }

    @SubscribeEvent
    public static void onDisconnect(ClientPlayerNetworkEvent.LoggedOutEvent event) {
        CONTEXT.clear();
        QUEUE.clear();
        TRANSCRIPT.clear();
        busy = false;
        requestId++;
        session = UUID.randomUUID();
        sessionRealm = null;
        nextRequest = System.nanoTime();
        lastQueueNotice = 0;
        revision++;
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

    static int waiting() {
        return QUEUE.size();
    }

    static boolean isCurrentSession(UUID expected) {
        return expected.equals(session);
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
        config = settings;
        triggers = GameChatMessage.triggers(settings);
        configError = null;
        if (!settings.autoReply()) {
            QUEUE.removeIf(Question::automatic);
        }
    }

    private static void changeKey(URI endpoint, String key, boolean remove) {
        if (remove) {
            Credentials.remove(endpoint);
        } else {
            Credentials.save(endpoint, key);
        }
    }

    static boolean ask(String question, boolean publicReply) {
        Minecraft game = Minecraft.getInstance();
        if (game.getConnection() == null || game.player == null || question.isBlank()) {
            return false;
        }
        if (configError != null) {
            append(configError, 0xFF9C8E);
            return false;
        }
        return enqueue(new Question(question, game.player.getUUID(), game.player.getGameProfile().getName(),
                publicReply, false));
    }

    private static boolean enqueue(Question question) {
        if (QUEUE.size() >= QUEUE_LIMIT) {
            long now = System.nanoTime();
            if (!question.automatic() || lastQueueNotice == 0 || now - lastQueueNotice >= PUBLIC_REPLY_INTERVAL) {
                append(label("chat.queue_full"), 0xFF9C8E);
                lastQueueNotice = now;
            }
            return false;
        }
        QUEUE.addLast(question);
        if (nextRequest == 0) nextRequest = System.nanoTime();
        return true;
    }

    private static void start(Minecraft game, ClientPacketListener connection, Question question) {
        append(new TextComponent(question.nickname() + ": " + question.message()), 0xA9DBFF);
        BotConfig selected = config();
        try {
            URI endpoint = BotConfig.baseUri(selected.apiUrl());
            NaitClient api = new NaitClient(endpoint, Credentials.read(endpoint));
            int id = ++requestId;
            busy = true;
            api.ask(request(game, connection, selected, question),
                            (name, arguments) -> lookup(game, connection, id, question, name, arguments))
                    .whenComplete((answer, error) -> game.execute(
                            () -> receive(game, connection, id, selected, question, answer, error)));
        } catch (RuntimeException error) {
            busy = false;
            nextRequest = System.nanoTime() + REQUEST_DELAY_AFTER_FAILURE;
            append(BotException.describe(error), 0xFF9C8E);
        }
    }

    private static JsonObject request(Minecraft game, ClientPacketListener connection, BotConfig settings,
            Question question) {
        JsonObject request = new JsonObject();
        request.addProperty("game", "minecraft");
        request.addProperty("session", session.toString());
        request.addProperty("visibility", question.publicReply() ? "public" : "private");
        if (sessionRealm == null) sessionRealm = realm(game, connection);
        request.addProperty("realm", sessionRealm);
        if (question.publicReply()) {
            request.addProperty("maxReply", 253 - settings.botName().length()
                    - (question.fromOtherPlayer() ? 2 + question.nickname().length() : 0));
        }
        JsonObject speaker = new JsonObject();
        speaker.addProperty("id", question.sender().toString());
        speaker.addProperty("name", question.nickname());
        request.add("speaker", speaker);
        request.addProperty("message", question.message());
        request.addProperty("name", settings.botName());
        request.addProperty("systemPrompt", settings.systemPrompt());
        request.addProperty("model", settings.model());
        request.add("tools", GameContext.tools(question.publicReply(), question.fromOtherPlayer()));
        return request;
    }

    static String realm(Minecraft game, ClientPacketListener connection) {
        var localServer = game.getSingleplayerServer();
        String location;
        if (localServer != null) {
            location = "local:" + localServer.getWorldPath(LevelResource.ROOT).normalize();
        } else if (game.getCurrentServer() != null) {
            location = "remote:" + game.getCurrentServer().ip.toLowerCase(java.util.Locale.ROOT);
        } else {
            location = "remote:" + connection.getConnection().getRemoteAddress();
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(location.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static CompletableFuture<JsonObject> lookup(Minecraft game, ClientPacketListener connection,
            int id, Question question, String name, JsonObject arguments) {
        return game.submit(() -> {
            if (requestId != id || game.getConnection() != connection || game.player == null
                    || (question.automatic() && !config().autoReply())) {
                throw new BotException("error.world_changed");
            }
            try {
                return CONTEXT.read(name, arguments, question.publicReply(), question.fromOtherPlayer());
            } catch (RuntimeException e) {
                return GameContext.error("The current game or mod did not expose this data.");
            }
        });
    }

    private static void receive(Minecraft game, ClientPacketListener connection, int id, BotConfig selected,
            Question question, String answer, Throwable error) {
        if (id != requestId) {
            return;
        }
        busy = false;
        if (game.getConnection() != connection || game.player == null) {
            return;
        }
        if (error != null) {
            nextRequest = System.nanoTime() + REQUEST_DELAY_AFTER_FAILURE;
            append(BotException.describe(error), 0xFF9C8E);
            return;
        }
        if (question.automatic() && !config().autoReply()) return;
        String prefix = "[" + selected.botName() + "] ";
        String display = cleanAnswer(answer);
        if (display.isEmpty()) {
            append(label("error.empty"), 0xFF9C8E);
            return;
        }
        if (question.publicReply()) {
            if (question.fromOtherPlayer()) prefix += question.nickname() + ", ";
            display = publish(game, prefix, display);
            nextRequest = System.nanoTime() + PUBLIC_REPLY_INTERVAL;
        } else {
            if (config().notifications()) {
                game.getToasts().addToast(new NaitToast(game.font, selected.botName(), display,
                        KEY.getTranslatedKeyMessage(), session));
            }
        }
        append(new TextComponent(prefix + display), 0xF8C7F5);
        if (config().narrate()) {
            var status = game.options.narratorStatus;
            if (!question.publicReply() || (status != NarratorStatus.ALL && status != NarratorStatus.CHAT)) {
                var narrator = NarratorChatListener.INSTANCE.narrator;
                if (narrator.active()) {
                    narrator.say(GameContext.clean(display, 1800), false);
                } else if (!warnedNarrator) {
                    append(label("error.narration_unavailable"), 0xFF9C8E);
                    warnedNarrator = true;
                }
            }
        }
    }

    private static String publish(Minecraft game, String prefix, String display) {
        String prepared = GameContext.clean(display, 256 - prefix.length());
        if (prepared.isEmpty()) return display;
        String allowed = ForgeEventFactory.onClientSendMessage(prefix + prepared);
        if (allowed.startsWith(prefix)) {
            String chatReply = GameContext.clean(allowed.substring(prefix.length()), 256 - prefix.length());
            if (!chatReply.isEmpty()) {
                game.gui.getChat().addRecentChat(prefix + chatReply);
                game.player.chat(prefix + chatReply);
                return chatReply;
            }
        }
        append(label("error.chat_cancelled"), 0xFF9C8E);
        return prepared;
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

}
