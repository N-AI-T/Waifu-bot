package com.waifubot.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

final class NaitClient {
    private static final int TOOL_ROUNDS = 4;
    private static final int TOOL_CALLS = 6;
    private static final Pattern TURN_ID = Pattern.compile("[a-f0-9-]{36}");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private final URI endpoint;
    private final String token;

    NaitClient(URI endpoint, String token) {
        this.endpoint = endpoint;
        this.token = token;
    }

    CompletableFuture<List<String>> models() {
        return send("/models", null).thenApply(response -> {
            JsonElement data = response.get("data");
            if (data == null || !data.isJsonArray()) {
                throw new BotException("error.format");
            }
            List<String> models = new ArrayList<>();
            for (JsonElement row : data.getAsJsonArray()) {
                if (row.isJsonObject()) {
                    String id = text(row.getAsJsonObject(), "id");
                    if (!id.isBlank() && id.length() <= BotConfig.MODEL_LIMIT
                            && id.chars().noneMatch(Character::isISOControl)) {
                        models.add(id);
                    }
                }
            }
            return models.stream().distinct().sorted().toList();
        });
    }

    CompletableFuture<String> ask(JsonObject request,
            BiFunction<String, JsonObject, CompletableFuture<JsonObject>> lookup) {
        return send("/chat", request).thenCompose(reply -> continueChat(reply, lookup, TOOL_ROUNDS));
    }

    private CompletableFuture<String> continueChat(JsonObject reply,
            BiFunction<String, JsonObject, CompletableFuture<JsonObject>> lookup, int remaining) {
        String answer = text(reply, "answer");
        if (!answer.isBlank()) {
            return CompletableFuture.completedFuture(answer);
        }
        String id = text(reply, "turnId");
        JsonElement tools = reply.get("tools");
        if (!TURN_ID.matcher(id).matches() || tools == null || !tools.isJsonArray()) {
            throw new BotException("error.format");
        }
        JsonArray calls = tools.getAsJsonArray();
        if (remaining == 0 || calls.isEmpty() || calls.size() > TOOL_CALLS) {
            throw new BotException("error.tools_limit");
        }
        JsonArray results = new JsonArray();
        CompletableFuture<Void> pending = CompletableFuture.completedFuture(null);
        for (JsonElement element : calls) {
            if (!element.isJsonObject()) {
                throw new BotException("error.format");
            }
            JsonObject call = element.getAsJsonObject();
            String callId = text(call, "id");
            String name = text(call, "name");
            if (callId.isEmpty() || name.isEmpty() || !(call.get("arguments") instanceof JsonObject arguments)) {
                throw new BotException("error.format");
            }
            pending = pending.thenCompose(ignored -> lookup.apply(name, arguments).thenAccept(data -> {
                JsonObject result = new JsonObject();
                result.addProperty("id", callId);
                result.add("data", data);
                results.add(result);
            }));
        }
        JsonObject body = new JsonObject();
        body.add("results", results);
        return pending.thenCompose(ignored -> send("/chat/" + id + "/tools", body))
                .thenCompose(next -> continueChat(next, lookup, remaining - 1));
    }

    private CompletableFuture<JsonObject> send(String route, JsonObject body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(endpoint.toASCIIString() + route))
                .timeout(Duration.ofSeconds(310))
                .header("Accept", "application/json");
        if (!token.isEmpty()) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        }
        return HTTP.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            int status = response.statusCode();
            try {
                JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
                if (status >= 200 && status < 300) {
                    return json;
                }
                if (json.get("upstreamStatus") instanceof com.google.gson.JsonPrimitive code && code.isNumber()) {
                    throw new BotException("error.provider", code.getAsInt());
                }
                switch (text(json, "error")) {
                    case "empty_reply" -> throw new BotException("error.empty");
                    case "provider_unreachable" -> throw new BotException("error.provider_unreachable");
                    case "too_many_tools" -> throw new BotException("error.tools_limit");
                    default -> { }
                }
            } catch (com.google.gson.JsonParseException | IllegalStateException ignored) {
                if (status >= 200 && status < 300) {
                    throw new BotException("error.format");
                }
            }
            throw new BotException("error.http", status);
        });
    }

    private static String text(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : "";
    }
}
