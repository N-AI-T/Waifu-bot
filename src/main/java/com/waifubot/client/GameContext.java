package com.waifubot.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraftforge.common.crafting.IShapedRecipe;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Locale;
import java.util.Objects;

final class GameContext {
    private static final int CHAT_LIMIT = 40;
    private static final int RECIPE_LIMIT = 6;
    private static final int ALTERNATIVE_LIMIT = 8;
    private final ArrayDeque<GameChatMessage> chat = new ArrayDeque<>();
    private final ClientWorldContext world = new ClientWorldContext();

    void observe(Minecraft game) {
        world.observe(game);
    }

    void recordChat(GameChatMessage message) {
        chat.addLast(message);
        if (chat.size() > CHAT_LIMIT) {
            chat.removeFirst();
        }
    }

    void clear() {
        chat.clear();
        world.clear();
    }

    static JsonArray tools(boolean publicReply, boolean automaticPublic) {
        JsonArray tools = new JsonArray();
        if (!automaticPublic) {
            tools.add(tool("read_inventory", "Read the local player's inventory, armor, and offhand."));
            tools.add(tool("list_mods", "List Forge mods installed on the local Minecraft client."));
        }
        tools.add(tool("read_game_chat", "Read recent visible Minecraft chat and the names of its authors."));
        tools.add(tool("list_online_players", "Read the current Minecraft tab list supplied by the server. Use this to check who is online."));
        if (!publicReply) {
            tools.add(tool("read_surroundings", "Read the local player's position, dimension, biome, target under the crosshair, "
                    + "loaded blocks, nearby fixtures, entities and named places. Use this to describe the immediate base."));
            tools.add(tool("read_nearby_activity", "Read visible activity of the local player and nearby players, "
                    + "including the last minute of observed movement and item or hand use."));
            JsonObject places = tool("find_named_places", "Find buildings and locations marked by the player in the current world. "
                    + "Pass a name to filter or leave the query empty for a list.");
            places.add("parameters", JsonParser.parseString("""
                    {"type":"object","properties":{"query":{"type":"string"}},"additionalProperties":false}
                    """));
            tools.add(places);
        }
        JsonObject recipe = tool("find_recipes", "Find synchronized mod or Minecraft recipes by item ID, recipe ID, or localized name.");
        recipe.add("parameters", JsonParser.parseString("""
                {"type":"object","properties":{"query":{"type":"string"}},"required":["query"],"additionalProperties":false}
                """));
        tools.add(recipe);
        return tools;
    }

    private static JsonObject tool(String name, String description) {
        JsonObject result = new JsonObject();
        result.addProperty("name", name);
        result.addProperty("description", description);
        result.add("parameters", JsonParser.parseString("""
                {"type":"object","properties":{},"additionalProperties":false}
                """));
        return result;
    }

    JsonObject read(String tool, JsonObject arguments, boolean publicReply, boolean automaticPublic) {
        Minecraft game = Minecraft.getInstance();
        return switch (tool) {
            case "read_inventory" -> automaticPublic ? error("This player's inventory is private.") : inventory();
            case "list_mods" -> automaticPublic ? error("The local mod list is private.") : mods();
            case "read_game_chat" -> gameChat(publicReply);
            case "list_online_players" -> ClientWorldContext.playerList(game);
            case "read_surroundings" -> publicReply ? privateArea() : ClientWorldContext.surroundings(game);
            case "read_nearby_activity" -> publicReply ? privateArea() : world.activity(game);
            case "find_named_places" -> publicReply ? privateArea() : places(game, arguments);
            case "find_recipes" -> {
                var query = arguments.get("query");
                yield query != null && query.isJsonPrimitive() && query.getAsJsonPrimitive().isString()
                        ? recipes(query.getAsString()) : error("Provide an item name, item ID, or recipe ID.");
            }
            default -> error("Unknown tool.");
        };
    }

    private static JsonObject privateArea() {
        return error("Locations and nearby activity are only available in private conversations.");
    }

    private static JsonObject places(Minecraft game, JsonObject arguments) {
        var value = arguments.get("query");
        String query = value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? clean(value.getAsString(), 120) : "";
        try {
            return NamedPlaces.lookup(game, query);
        } catch (java.io.IOException e) {
            return error("Could not read the local named places file.");
        }
    }

    private JsonObject inventory() {
        Minecraft game = Minecraft.getInstance();
        if (game.player == null) {
            return error("Join a world to read your inventory.");
        }
        Inventory inventory = game.player.getInventory();
        JsonObject result = new JsonObject();
        result.addProperty("selected_hotbar_slot", inventory.selected + 1);
        result.add("inventory", slots(inventory.items));
        result.add("armor", slots(inventory.armor));
        result.add("offhand", slots(inventory.offhand));
        return result;
    }

    private JsonArray slots(java.util.List<ItemStack> stacks) {
        JsonArray result = new JsonArray();
        for (int index = 0; index < stacks.size(); index++) {
            ItemStack stack = stacks.get(index);
            if (!stack.isEmpty()) {
                JsonObject item = item(stack);
                item.addProperty("slot", index + 1);
                result.add(item);
            }
        }
        return result;
    }

    private JsonObject mods() {
        JsonObject result = new JsonObject();
        JsonArray mods = new JsonArray();
        for (var mod : ModList.get().getMods()) {
            JsonObject entry = new JsonObject();
            entry.addProperty("id", mod.getModId());
            entry.addProperty("name", mod.getDisplayName());
            entry.addProperty("version", mod.getVersion().toString());
            mods.add(entry);
        }
        result.add("installed_client_mods", mods);
        return result;
    }

    private JsonObject gameChat(boolean publicOnly) {
        JsonObject result = new JsonObject();
        JsonArray messages = new JsonArray();
        for (GameChatMessage message : chat) {
            if (publicOnly && (!message.publicChat() || message.sender() == null)) continue;
            JsonObject row = new JsonObject();
            if (message.name() != null) {
                row.addProperty("speaker", message.name());
                row.addProperty("sender_id", message.sender().toString());
            }
            row.addProperty("text", message.text());
            messages.add(row);
        }
        result.add("recent_messages_oldest_first", messages);
        return result;
    }

    private JsonObject recipes(String input) {
        var connection = Minecraft.getInstance().getConnection();
        String query = clean(input.strip(), 120).toLowerCase(Locale.ROOT);
        if (connection == null) {
            return error("Join a world to read synchronized recipes.");
        }
        if (query.isEmpty()) {
            return error("Provide an item name, item ID, or recipe ID.");
        }
        var matches = connection.getRecipeManager().getRecipes().stream()
                .map(recipe -> RecipeMatch.find(recipe, query))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingInt(RecipeMatch::rank)
                        .thenComparing(match -> match.recipe().getId().toString()))
                .limit(RECIPE_LIMIT + 1)
                .toList();
        JsonObject result = new JsonObject();
        JsonArray entries = new JsonArray();
        matches.stream().limit(RECIPE_LIMIT).map(this::recipeDetails).forEach(entries::add);
        result.add("synced_recipes", entries);
        result.addProperty("more_matches", matches.size() > RECIPE_LIMIT);
        return result;
    }

    private JsonObject recipeDetails(RecipeMatch match) {
        Recipe<?> recipe = match.recipe();
        JsonObject result = new JsonObject();
        result.addProperty("id", recipe.getId().toString());
        result.addProperty("type", recipe.getType().toString());
        ResourceLocation serializer = ForgeRegistries.RECIPE_SERIALIZERS.getKey(recipe.getSerializer());
        if (serializer != null) {
            result.addProperty("serializer", serializer.toString());
        }
        if (!match.output().isEmpty()) {
            result.add("output", item(match.output()));
        }
        if (recipe instanceof ShapedRecipe shaped) {
            result.addProperty("width", shaped.getWidth());
            result.addProperty("height", shaped.getHeight());
        } else if (recipe instanceof IShapedRecipe<?> shaped) {
            result.addProperty("width", shaped.getRecipeWidth());
            result.addProperty("height", shaped.getRecipeHeight());
        }
        JsonArray ingredients = new JsonArray();
        try {
            for (Ingredient ingredient : recipe.getIngredients()) {
                JsonObject slot = new JsonObject();
                JsonArray alternatives = new JsonArray();
                ItemStack[] items = ingredient.getItems();
                for (int i = 0; i < Math.min(items.length, ALTERNATIVE_LIMIT); i++) {
                    alternatives.add(item(items[i]));
                }
                slot.add("alternatives", alternatives);
                if (items.length > ALTERNATIVE_LIMIT) {
                    slot.addProperty("total_alternatives", items.length);
                }
                ingredients.add(slot);
            }
        } catch (RuntimeException e) {
            result.addProperty("ingredients_unavailable", true);
        }
        result.add("ingredients", ingredients);
        return result;
    }

    private static JsonObject item(ItemStack stack) {
        JsonObject result = new JsonObject();
        result.addProperty("id", itemId(stack));
        result.addProperty("name", clean(stack.getHoverName().getString(), 160));
        result.addProperty("count", stack.getCount());
        return result;
    }

    private static String itemId(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return id == null ? "" : id.toString();
    }

    private record RecipeMatch(Recipe<?> recipe, ItemStack output, int rank) {
        static RecipeMatch find(Recipe<?> recipe, String query) {
            String recipeId = recipe.getId().toString();
            ItemStack output = ItemStack.EMPTY;
            String itemId = "";
            String name = "";
            try {
                ItemStack result = recipe.getResultItem();
                if (result != null && !result.isEmpty()) {
                    itemId = itemId(result);
                    if (recipeId.contains(query) || itemId.contains(query) || !query.contains(":")) {
                        name = result.getHoverName().getString().toLowerCase(Locale.ROOT);
                    }
                    output = result;
                }
            } catch (RuntimeException ignored) {
                // Some mod recipes only compute a result when used in their machine or menu.
            }
            if (recipeId.equals(query) || itemId.equals(query) || name.equals(query)) {
                return new RecipeMatch(recipe, output, 0);
            }
            if (recipeId.contains(query) || itemId.contains(query) || name.contains(query)) {
                return new RecipeMatch(recipe, output, 1);
            }
            return null;
        }
    }

    static JsonObject error(String message) {
        JsonObject result = new JsonObject();
        result.addProperty("error", message);
        return result;
    }

    static String clean(String text, int limit) {
        String normalized = text.replaceAll("[\\p{Cntrl}§]", " ").strip();
        int end = Math.min(normalized.length(), limit);
        if (end > 0 && Character.isHighSurrogate(normalized.charAt(end - 1))) {
            end--;
        }
        return normalized.substring(0, end);
    }
}
