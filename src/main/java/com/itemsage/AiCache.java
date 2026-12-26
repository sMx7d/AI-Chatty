package com.itemsage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/** Remembers AI explanations on disk so asking about the same item or mod twice is instant and free. */
final class AiCache {
    private static final int MAX_ENTRIES = 3000;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static Map<String, String> map;
    static Path fileOverride; // used by tests

    private AiCache() {}

    private static Path file() {
        return fileOverride != null ? fileOverride : FMLPaths.GAMEDIR.get().resolve("aichatty").resolve("ai_cache.json");
    }

    static String key(String kind, String id) { return Config.cur.model + "|" + kind + "|" + id; }

    static synchronized String get(String key) {
        load();
        String v = map.get(key);
        if (v != null) Usage.CACHE_HITS.incrementAndGet();
        return v;
    }

    static synchronized void put(String key, String value) {
        load();
        map.put(key, value);
        Iterator<String> it = map.keySet().iterator();
        while (map.size() > MAX_ENTRIES && it.hasNext()) { it.next(); it.remove(); }
        save();
    }

    static synchronized void clear() {
        map = new LinkedHashMap<>();
        save();
    }

    private static void load() {
        if (map != null) return;
        map = new LinkedHashMap<>();
        Path f = file();
        if (!Files.exists(f)) return;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            Map<String, String> m = GSON.fromJson(r, new TypeToken<LinkedHashMap<String, String>>() {}.getType());
            if (m != null) map.putAll(m);
        } catch (Exception e) {
            Log.warn("AI cache unreadable, starting fresh: " + e);
        }
    }

    private static void save() {
        try {
            Path f = file();
            Files.createDirectories(f.getParent());
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) { GSON.toJson(map, w); }
            try {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            Log.warn("Could not save AI cache: " + e);
        }
    }
}
