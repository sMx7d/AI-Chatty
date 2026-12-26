package com.itemsage;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.List;

/** Everything we know about one item, collected from the live game. */
final class ItemEntry {
    String id = "", name = "", modId = "", mod = "", tooltip = "";
    final List<String> tags = new ArrayList<>();
    final List<String> madeFrom = new ArrayList<>();
    final List<String> usedIn = new ArrayList<>();
    final List<String> recipeIds = new ArrayList<>(); // recipe ids (any type) that make this item
    final List<String> craftIds = new ArrayList<>(); // crafting-table recipe ids that make this item
    int madeFromCount, usedInCount;

    // only filled while embedding, then cleared to save memory
    String doc;
    long hash;

    String path() {
        int i = id.indexOf(':');
        return i < 0 ? id : id.substring(i + 1);
    }

    /** The text that gets turned into a vector. Most important facts first, because we truncate. */
    String buildDoc(int maxChars) {
        StringBuilder sb = new StringBuilder();
        sb.append(name).append(" [").append(id).append("] from the mod ").append(mod).append('.');
        if (!tags.isEmpty()) sb.append(" Tags: ").append(String.join(", ", tags.subList(0, Math.min(8, tags.size())))).append('.');
        if (!tooltip.isEmpty()) sb.append(" Info: ").append(tooltip).append('.');
        if (!madeFrom.isEmpty()) sb.append(" Crafted from: ").append(String.join("; ", madeFrom.subList(0, Math.min(3, madeFrom.size())))).append('.');
        if (!usedIn.isEmpty()) sb.append(" Used to make: ").append(String.join("; ", usedIn.subList(0, Math.min(5, usedIn.size())))).append('.');
        return cut(sb.toString(), maxChars);
    }

    JsonObject toJson(boolean full) {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("name", name);
        o.addProperty("mod", mod);
        if (!tooltip.isEmpty()) o.addProperty("info", cut(tooltip, full ? 300 : 120));
        o.add("tags", arr(tags, full ? 12 : 4));
        o.add("crafted_from", arr(madeFrom, full ? 6 : 2));
        o.add("used_in", arr(usedIn, full ? 8 : 3));
        if (!craftIds.isEmpty()) o.addProperty("craftable_at_crafting_table", true);
        if (full) {
            o.addProperty("recipes_that_make_it", madeFromCount);
            o.addProperty("recipes_that_use_it", usedInCount);
        }
        return o;
    }

    private static JsonArray arr(List<String> l, int max) {
        JsonArray a = new JsonArray();
        for (int i = 0; i < Math.min(max, l.size()); i++) a.add(l.get(i));
        return a;
    }

    static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
