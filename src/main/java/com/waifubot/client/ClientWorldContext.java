package com.waifubot.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class ClientWorldContext {
    private static final int OBSERVE_RADIUS = 32;
    private static final int BLOCK_RADIUS = 15;
    private static final int VERTICAL_RADIUS = 6;
    private static final int MAX_EVENTS = 32;
    private static final long EVENT_TICKS = 20 * 60;
    private final Map<UUID, Sample> samples = new HashMap<>();
    private final ArrayDeque<Activity> events = new ArrayDeque<>();
    private ClientLevel observedLevel;
    private long ticks;

    private record Sample(Vec3 position, String name, String action) {}
    private record Activity(long tick, String name, String action, BlockPos position) {}
    private record Fixture(int distanceSquared, BlockPos position) {}

    void observe(Minecraft game) {
        if (game.level != observedLevel) {
            clear();
            observedLevel = game.level;
        }
        if (game.level == null || game.player == null || ++ticks % 4 != 0) return;
        Set<UUID> present = new HashSet<>();
        for (Player player : game.level.players()) {
            if (player.distanceToSqr(game.player) > OBSERVE_RADIUS * OBSERVE_RADIUS) continue;
            UUID id = player.getUUID();
            present.add(id);
            Sample prior = samples.get(id);
            String action = action(player, prior);
            Sample current = new Sample(player.position(), player.getGameProfile().getName(), action);
            samples.put(id, current);
            if (!"idle".equals(action) && (prior == null || !action.equals(prior.action()))) {
                events.addLast(new Activity(ticks, current.name(), action, player.blockPosition()));
                if (events.size() > MAX_EVENTS) events.removeFirst();
            }
        }
        samples.keySet().retainAll(present);
        while (!events.isEmpty() && ticks - events.peekFirst().tick() >= EVENT_TICKS) events.removeFirst();
    }

    void clear() {
        samples.clear();
        events.clear();
        observedLevel = null;
        ticks = 0;
    }

    private static String action(Player player, Sample prior) {
        if (player.isUsingItem()) return "using " + ForgeRegistries.ITEMS.getKey(player.getUseItem().getItem());
        if (player.swinging) return "swinging a hand or item";
        if (player.isSwimming()) return "swimming";
        if (player.isSprinting()) return "sprinting";
        if (player.isShiftKeyDown()) return "crouching";
        if (prior != null && prior.position().distanceToSqr(player.position()) >= 0.01) return "moving";
        return "idle";
    }

    static JsonObject playerList(Minecraft game) {
        var connection = game.getConnection();
        if (connection == null) return GameContext.error("Join a server to read its player list.");
        var players = connection.getOnlinePlayers().stream()
                .filter(info -> info.getProfile().getId() != null && info.getProfile().getName() != null)
                .sorted(Comparator.comparing(info -> info.getProfile().getName(), String.CASE_INSENSITIVE_ORDER))
                .toList();
        JsonArray rows = new JsonArray();
        for (var info : players.stream().limit(250).toList()) {
            JsonObject row = new JsonObject();
            row.addProperty("name", info.getProfile().getName());
            row.addProperty("id", info.getProfile().getId().toString());
            if (info.getGameMode() != null) row.addProperty("game_mode", info.getGameMode().getName());
            rows.add(row);
        }
        JsonObject result = new JsonObject();
        result.addProperty("source", "Server-provided tab list; hidden players may be missing.");
        result.addProperty("count", players.size());
        result.addProperty("truncated", players.size() > rows.size());
        result.add("players", rows);
        return result;
    }

    JsonObject activity(Minecraft game) {
        if (game.player == null || game.level == null) return GameContext.error("Join a world to observe nearby activity.");
        JsonObject result = new JsonObject();
        result.addProperty("source", "Client-synchronized players within 32 blocks in this dimension. "
                + "Actions are visual signals, not proof of intentions or of actions elsewhere.");
        JsonArray players = new JsonArray();
        samples.values().stream().sorted(Comparator.comparing(Sample::name)).limit(40).forEach(sample -> {
            JsonObject row = new JsonObject();
            row.addProperty("player", sample.name());
            row.addProperty("activity", sample.action());
            row.add("observed_position", position(new BlockPos(sample.position())));
            players.add(row);
        });
        result.add("nearby_players", players);
        JsonArray history = new JsonArray();
        for (Activity event : events) {
            JsonObject row = new JsonObject();
            row.addProperty("player", event.name());
            row.addProperty("activity", event.action());
            row.addProperty("seconds_ago", (ticks - event.tick()) / 20);
            row.add("observed_position", position(event.position()));
            history.add(row);
        }
        result.add("recent_activity", history);
        return result;
    }

    static JsonObject surroundings(Minecraft game) {
        if (game.level == null || game.player == null) return GameContext.error("Join a world to read your surroundings.");
        ClientLevel level = game.level;
        BlockPos center = game.player.blockPosition();
        JsonObject result = new JsonObject();
        result.addProperty("source", "Loaded client data around the local player. Block patterns do not identify whole buildings.");
        result.addProperty("dimension", level.dimension().location().toString());
        result.addProperty("biome", level.getBiome(center).unwrapKey().map(key -> key.location().toString()).orElse("unknown"));
        result.addProperty("observer", game.player.getGameProfile().getName());
        result.addProperty("facing", game.player.getDirection().getName());
        result.addProperty("day_time_ticks", Math.floorMod(level.getDayTime(), 24000));
        result.add("position", position(center));
        result.addProperty("horizontal_scan_radius", BLOCK_RADIUS);
        result.addProperty("vertical_scan_radius", VERTICAL_RADIUS);

        if (game.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            JsonObject target = position(hit.getBlockPos());
            target.addProperty("block", blockId(level, hit.getBlockPos()));
            result.add("looking_at", target);
        } else if (game.hitResult instanceof EntityHitResult hit) {
            Entity entity = hit.getEntity();
            JsonObject target = position(entity.blockPosition());
            target.addProperty("entity", Registry.ENTITY_TYPE.getKey(entity.getType()).toString());
            target.addProperty("name", GameContext.clean(entity.getName().getString(), 80));
            result.add("looking_at", target);
        }

        Map<String, Integer> counts = new HashMap<>();
        Map<String, Fixture> fixtures = new HashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int skippedColumns = 0;
        for (int dx = -BLOCK_RADIUS; dx <= BLOCK_RADIUS; dx++) {
            for (int dz = -BLOCK_RADIUS; dz <= BLOCK_RADIUS; dz++) {
                pos.set(center.getX() + dx, center.getY(), center.getZ() + dz);
                if (!level.hasChunkAt(pos)) {
                    skippedColumns++;
                    continue;
                }
                for (int dy = -VERTICAL_RADIUS; dy <= VERTICAL_RADIUS; dy++) {
                    int y = center.getY() + dy;
                    if (y < level.getMinBuildHeight() || y >= level.getMaxBuildHeight()) continue;
                    pos.setY(y);
                    var state = level.getBlockState(pos);
                    if (state.isAir()) continue;
                    var key = ForgeRegistries.BLOCKS.getKey(state.getBlock());
                    if (key == null) continue;
                    String id = key.toString();
                    counts.merge(id, 1, Integer::sum);
                    if (state.hasBlockEntity() || isFixture(key.getPath())) {
                        int distance = dx * dx + dy * dy + dz * dz;
                        Fixture prior = fixtures.get(id);
                        if (prior == null || distance < prior.distanceSquared()) {
                            fixtures.put(id, new Fixture(distance, pos.immutable()));
                        }
                    }
                }
            }
        }
        JsonObject mostCommon = new JsonObject();
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()
                .thenComparing(Map.Entry.comparingByKey())).limit(16)
                .forEach(entry -> mostCommon.addProperty(entry.getKey(), entry.getValue()));
        result.add("common_blocks", mostCommon);
        result.addProperty("unloaded_columns_skipped", skippedColumns);
        JsonArray nearbyFixtures = new JsonArray();
        fixtures.entrySet().stream().sorted(Comparator.comparingInt(entry -> entry.getValue().distanceSquared()))
                .limit(32).forEach(entry -> {
                    JsonObject row = position(entry.getValue().position());
                    row.addProperty("block", entry.getKey());
                    row.addProperty("count_in_scan", counts.get(entry.getKey()));
                    nearbyFixtures.add(row);
                });
        result.add("fixtures", nearbyFixtures);
        JsonObject nearbyEntities = new JsonObject();
        Map<String, Integer> entityCounts = new HashMap<>();
        for (Entity entity : level.getEntities(game.player, game.player.getBoundingBox().inflate(16),
                entity -> !(entity instanceof Player) && entity.isAlive())) {
            entityCounts.merge(Registry.ENTITY_TYPE.getKey(entity.getType()).toString(), 1, Integer::sum);
        }
        entityCounts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(20).forEach(entry -> nearbyEntities.addProperty(entry.getKey(), entry.getValue()));
        result.add("nearby_entities", nearbyEntities);
        result.add("named_places", NamedPlaces.nearest(game, center));
        return result;
    }

    private static boolean isFixture(String path) {
        return path.endsWith("_door") || path.endsWith("_bed") || path.endsWith("_fence")
                || path.endsWith("_torch") || path.endsWith("crafting_table") || path.endsWith("farmland")
                || path.equals("wheat") || path.equals("carrots") || path.equals("potatoes");
    }

    private static String blockId(ClientLevel level, BlockPos pos) {
        return String.valueOf(ForgeRegistries.BLOCKS.getKey(level.getBlockState(pos).getBlock()));
    }

    static JsonObject position(BlockPos pos) {
        JsonObject result = new JsonObject();
        result.addProperty("x", pos.getX());
        result.addProperty("y", pos.getY());
        result.addProperty("z", pos.getZ());
        return result;
    }
}
