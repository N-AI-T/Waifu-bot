package com.waifubot.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.SharedConstants;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

record BotConfig(String apiUrl, String model, String botName, String systemPrompt) {
    static final int URL_LIMIT = 512;
    static final int MODEL_LIMIT = 256;
    static final int NAME_LIMIT = 32;
    static final int PROMPT_LIMIT = 6000;
    static final String DEFAULT_PROMPT = "You are a friendly Minecraft companion. Answer in the player's language.";
    static final BotConfig DEFAULT = new BotConfig("https://api.openai.com/v1", "gpt-4.1-mini",
            "WaifuBot", DEFAULT_PROMPT);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    static BotConfig load() throws IOException {
        Path path = path();
        if (!Files.exists(path)) {
            return DEFAULT;
        }
        JsonObject stored = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
        return new BotConfig(read(stored, "apiUrl", DEFAULT.apiUrl()), read(stored, "model", DEFAULT.model()),
                read(stored, "botName", DEFAULT.botName()), read(stored, "systemPrompt", DEFAULT.systemPrompt()))
                .validated();
    }

    BotConfig validated() {
        URI uri = baseUri(apiUrl);
        String cleanName = botName == null ? "" : botName.strip();
        if (cleanName.isEmpty() || cleanName.length() > NAME_LIMIT
                || cleanName.indexOf('[') >= 0 || cleanName.indexOf(']') >= 0
                || cleanName.chars().anyMatch(c -> !SharedConstants.isAllowedChatCharacter((char) c))) {
            throw new BotException("settings.bad_name");
        }
        if (model == null || model.isBlank() || model.length() > MODEL_LIMIT
                || model.codePoints().anyMatch(Character::isISOControl)) {
            throw new BotException("settings.bad_model");
        }
        String prompt = systemPrompt == null ? "" : systemPrompt;
        if (prompt.length() > PROMPT_LIMIT) {
            throw new BotException("settings.bad_prompt");
        }
        return new BotConfig(uri.toASCIIString(), model.strip(), cleanName, prompt);
    }

    static URI baseUri(String value) {
        try {
            if (value == null || value.length() > URL_LIMIT) {
                throw new BotException("settings.bad_url");
            }
            URI uri = new URI(value.strip()).normalize();
            String host = uri.getHost();
            String scheme = uri.getScheme();
            if (host == null || scheme == null || uri.getRawUserInfo() != null
                    || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() > 65535
                    || !(scheme.equalsIgnoreCase("https") || (scheme.equalsIgnoreCase("http") && isLoopback(host)))) {
                throw new BotException("settings.bad_url");
            }
            String path = uri.getRawPath();
            while (path.endsWith("/")) {
                path = path.substring(0, path.length() - 1);
            }
            String authority = host.toLowerCase(Locale.ROOT);
            int port = uri.getPort();
            if (port != -1 && !(scheme.equalsIgnoreCase("https") && port == 443)
                    && !(scheme.equalsIgnoreCase("http") && port == 80)) {
                authority += ":" + port;
            }
            return URI.create(scheme.toLowerCase(Locale.ROOT) + "://" + authority + path);
        } catch (URISyntaxException e) {
            throw new BotException("settings.bad_url");
        }
    }

    private static boolean isLoopback(String host) {
        return host.equalsIgnoreCase("localhost") || host.equals("127.0.0.1") || host.equals("[::1]");
    }

    void save() throws IOException {
        Path path = path();
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "waifubot-", ".tmp");
        try {
            JsonObject stored = new JsonObject();
            stored.addProperty("apiUrl", apiUrl);
            stored.addProperty("model", model);
            stored.addProperty("botName", botName);
            stored.addProperty("systemPrompt", systemPrompt);
            Files.writeString(temp, GSON.toJson(stored));
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String read(JsonObject stored, String property, String fallback) {
        return stored.has(property) ? stored.get(property).getAsString() : fallback;
    }

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("waifubot.json");
    }
}
