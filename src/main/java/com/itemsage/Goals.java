package com.itemsage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * Persistent player goals saved to aichatty/goals.json until checked off or deleted.
 * Active (unchecked) goals are sent with AI questions and optionally shown on the HUD.
 */
final class Goals {
    static final int MAX_GOALS = 50;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    record Entry(String text, boolean done) {}

    private static final List<Entry> GOALS = new ArrayList<>();
    private static boolean hudVisible = true;
    private static boolean loaded = false;

    private Goals() {}

    private static Path file() {
        return FMLPaths.GAMEDIR.get().resolve("aichatty").resolve("goals.json");
    }

    static synchronized void load() {
        if (loaded) return;
        loaded = true;
        GOALS.clear();
        hudVisible = true;
        Path f = file();
        if (!Files.exists(f)) return;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            JsonElement rootEl = JsonParser.parseReader(r);
            if (!rootEl.isJsonObject()) return;
            JsonObject root = rootEl.getAsJsonObject();
            if (root.has("hudVisible") && root.get("hudVisible").isJsonPrimitive()) {
                hudVisible = root.get("hudVisible").getAsBoolean();
            }
            if (root.has("goals") && root.get("goals").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("goals")) {
                    if (!el.isJsonObject()) continue;
                    JsonObject o = el.getAsJsonObject();
                    String text = o.has("text") && !o.get("text").isJsonNull() ? o.get("text").getAsString().trim() : "";
                    boolean done = o.has("done") && o.get("done").isJsonPrimitive() && o.get("done").getAsBoolean();
                    if (!text.isEmpty() && GOALS.size() < MAX_GOALS) {
                        GOALS.add(new Entry(ItemEntry.cut(text, 200), done));
                    }
                }
            }
        } catch (Exception e) {
            Log.warn("Could not read goals.json, starting fresh: " + e);
        }
    }

    private static void save() {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("hudVisible", hudVisible);
            JsonArray arr = new JsonArray();
            for (Entry e : GOALS) {
                JsonObject o = new JsonObject();
                o.addProperty("text", e.text());
                o.addProperty("done", e.done());
                arr.add(o);
            }
            root.add("goals", arr);

            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
                GSON.toJson(root, w);
            }
            try {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            Log.warn("Could not save goals.json: " + e);
        }
    }

    static synchronized boolean add(String g) {
        load();
        String t = g == null ? "" : g.trim();
        if (t.isEmpty() || GOALS.size() >= MAX_GOALS) return false;
        GOALS.add(new Entry(ItemEntry.cut(t, 200), false));
        save();
        return true;
    }

    static synchronized void toggleDone(int index) {
        load();
        if (index >= 0 && index < GOALS.size()) {
            Entry cur = GOALS.get(index);
            GOALS.set(index, new Entry(cur.text(), !cur.done()));
            save();
        }
    }

    static synchronized boolean edit(int index, String newText) {
        load();
        String t = newText == null ? "" : newText.trim();
        if (t.isEmpty() || index < 0 || index >= GOALS.size()) return false;
        Entry cur = GOALS.get(index);
        GOALS.set(index, new Entry(ItemEntry.cut(t, 200), cur.done()));
        save();
        return true;
    }

    static synchronized void remove(int index) {
        load();
        if (index >= 0 && index < GOALS.size()) {
            GOALS.remove(index);
            save();
        }
    }

    static synchronized int clearDone() {
        load();
        int before = GOALS.size();
        GOALS.removeIf(Entry::done);
        int removed = before - GOALS.size();
        if (removed > 0) save();
        return removed;
    }

    static synchronized void clear() {
        load();
        GOALS.clear();
        save();
    }

    static synchronized boolean isHudVisible() {
        load();
        return hudVisible;
    }

    static synchronized boolean toggleHudVisible() {
        load();
        hudVisible = !hudVisible;
        save();
        return hudVisible;
    }

    /** All saved goals (both active and checked). */
    static synchronized List<Entry> entries() {
        load();
        return new ArrayList<>(GOALS);
    }

    /** Active (unchecked) goal texts for HUD display and AI context. */
    static synchronized List<String> all() {
        load();
        List<String> out = new ArrayList<>();
        for (Entry e : GOALS) {
            if (!e.done()) out.add(e.text());
        }
        return out;
    }

    static synchronized String note() {
        List<String> active = all();
        if (active.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("The player's current active goals (keep them in mind and tailor your advice to them): ");
        for (int i = 0; i < active.size(); i++) {
            sb.append(i == 0 ? "" : "; ").append(i + 1).append(") ").append(active.get(i));
        }
        return sb.toString();
    }
}
