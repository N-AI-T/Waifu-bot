package com.waifubot.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraftforge.fml.loading.FMLPaths;

import java.io.IOException;
import java.lang.reflect.Type;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class NamedPlaces {
    private static final int MAX_PLACES = 128;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Type FILE_TYPE = new TypeToken<Map<String, List<Place>>>() {}.getType();

    private static final class Place {
        private String name;
        private String dimension;
        private int x;
        private int y;
        private int z;

        Place(String name, String dimension, int x, int y, int z) {
            this.name = name;
            this.dimension = dimension;
            this.x = x;
            this.y = y;
            this.z = z;
        }

        BlockPos position() {
            return new BlockPos(x, y, z);
        }
    }

    static void mark(Minecraft game, String rawName) throws IOException {
        String name = GameContext.clean(rawName, 81);
        if (name.isBlank() || name.length() > 80) throw new BotException("places.bad_name");
        String realm = BotClient.realm(game, game.getConnection());
        var file = read();
        var places = new ArrayList<>(file.getOrDefault(realm, List.of()));
        places.removeIf(place -> place.name.equalsIgnoreCase(name));
        if (places.size() >= MAX_PLACES) throw new BotException("places.full");
        BlockPos here = game.player.blockPosition();
        places.add(new Place(name, game.level.dimension().location().toString(), here.getX(), here.getY(), here.getZ()));
        file.put(realm, places);
        save(file);
    }

    static boolean remove(Minecraft game, String name) throws IOException {
        String realm = BotClient.realm(game, game.getConnection());
        var file = read();
        var places = new ArrayList<>(file.getOrDefault(realm, List.of()));
        if (!places.removeIf(place -> place.name.equalsIgnoreCase(name.strip()))) return false;
        if (places.isEmpty()) file.remove(realm);
        else file.put(realm, places);
        save(file);
        return true;
    }

    static JsonObject lookup(Minecraft game, String query) throws IOException {
        if (game.level == null || game.player == null || game.getConnection() == null) {
            return GameContext.error("Join a world to read your named places.");
        }
        JsonObject result = new JsonObject();
        result.addProperty("source", "Named places explicitly marked by the local player. They may be outside loaded chunks.");
        result.add("places", rows(game, game.player.blockPosition(), query, 32, false));
        return result;
    }

    static JsonArray nearest(Minecraft game, BlockPos center) {
        try {
            return rows(game, center, "", 12, true);
        } catch (IOException | RuntimeException e) {
            return new JsonArray();
        }
    }

    private static JsonArray rows(Minecraft game, BlockPos center, String query, int limit,
            boolean nearbyOnly) throws IOException {
        String realm = BotClient.realm(game, game.getConnection());
        String dimension = game.level.dimension().location().toString();
        String term = query.toLowerCase(Locale.ROOT).strip();
        JsonArray rows = new JsonArray();
        read().getOrDefault(realm, List.of()).stream()
                .filter(place -> place.name.toLowerCase(Locale.ROOT).contains(term))
                .filter(place -> !nearbyOnly || (place.dimension.equals(dimension)
                        && place.position().distSqr(center) <= 128 * 128))
                .sorted(Comparator.comparingDouble(place -> place.dimension.equals(dimension)
                        ? place.position().distSqr(center) : Double.POSITIVE_INFINITY))
                .limit(limit).forEach(place -> {
                    JsonObject row = ClientWorldContext.position(place.position());
                    row.addProperty("name", place.name);
                    row.addProperty("dimension", place.dimension);
                    if (place.dimension.equals(dimension)) {
                        row.addProperty("distance_blocks", Math.round(Math.sqrt(place.position().distSqr(center))));
                    }
                    rows.add(row);
                });
        return rows;
    }

    private static Map<String, List<Place>> read() throws IOException {
        Path path = path();
        if (!Files.exists(path)) return new java.util.HashMap<>();
        Map<String, List<Place>> data = GSON.fromJson(Files.readString(path), FILE_TYPE);
        if (data == null) throw new IOException("Invalid named places file");
        return data;
    }

    private static void save(Map<String, List<Place>> places) throws IOException {
        Path path = path();
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "nait-places-", ".tmp");
        try {
            Files.writeString(temp, GSON.toJson(places, FILE_TYPE));
            try {
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static Path path() {
        return FMLPaths.CONFIGDIR.get().resolve("nait-places.json");
    }
}
