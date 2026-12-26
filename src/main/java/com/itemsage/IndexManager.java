package com.itemsage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforgespi.language.IModInfo;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Owns the item index: caches scanned game items/recipes on disk keyed by modpack+recipe fingerprint,
 * scans the game (main thread, sliced) when needed, then embeds on a background thread.
 */
final class IndexManager {
    enum State { NONE, DUMPING, EMBEDDING, READY }

    private static final Gson GSON = new GsonBuilder().create();

    static volatile State state = State.NONE;
    static volatile Searcher searcher;
    /** Non-null when the index works but something (e.g. Ollama) is broken. */
    static volatile String degraded;
    static volatile int embedDone, embedTotal;

    private static Dumper dumper;                 // main thread only
    private static int autoCountdown = -1;        // ticks, main thread only
    private static int reminderCountdown = -1;    // ticks, main thread only
    private static int progressTick = 0;
    private static volatile VectorStore active;
    private static volatile boolean stopRequested = false;
    private static volatile String activeFingerprint = "";

    static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AIChatty-Index");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            VectorStore s = active;
            if (s != null && state == State.EMBEDDING) {
                try { s.save(cachePath(s.model)); } catch (Throwable ignored) {}
            }
        }, "AIChatty-Shutdown"));
    }

    private IndexManager() {}

    static Path cachePath(String model) {
        return FMLPaths.GAMEDIR.get().resolve("aichatty").resolve("vectors_" + model.replaceAll("[^A-Za-z0-9._-]", "_") + ".bin");
    }

    private static Path itemCachePath() {
        return FMLPaths.GAMEDIR.get().resolve("aichatty").resolve("items_cache.json");
    }

    static boolean busy() { return state == State.DUMPING || state == State.EMBEDDING; }

    private static String fingerprint(Minecraft mc) {
        StringBuilder sb = new StringBuilder();
        try {
            List<IModInfo> mods = new ArrayList<>(ModList.get().getMods());
            mods.sort(Comparator.comparing(IModInfo::getModId));
            for (IModInfo m : mods) {
                sb.append(m.getModId()).append('=').append(m.getVersion()).append(';');
            }
        } catch (Throwable ignored) {}
        int recipes = mc.level != null ? mc.level.getRecipeManager().getRecipes().size() : 0;
        sb.append("recipes=").append(recipes);
        return Integer.toHexString(sb.toString().hashCode()) + "_" + recipes;
    }

    // ---------- main-thread entry points ----------

    static void start(boolean wipeCache) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) {
            Chat.error(new ItemSageException(ItemSageException.Kind.NO_WORLD, ""));
            return;
        }
        if (busy()) {
            Chat.warn("Indexing is already running (" + status() + ").");
            return;
        }
        if (wipeCache) {
            try { Files.deleteIfExists(cachePath(Config.cur.embedModel)); } catch (Exception e) { Log.warn("Could not delete vector cache: " + e); }
            try { Files.deleteIfExists(itemCachePath()); } catch (Exception e) { Log.warn("Could not delete item cache: " + e); }
        }

        stopRequested = false;
        autoCountdown = -1;
        reminderCountdown = -1;
        degraded = null;
        activeFingerprint = fingerprint(mc);

        // Try fast disk cache first (instant startup when modpack + recipe count unchanged)
        if (!wipeCache) {
            Searcher cached = tryLoadItemCache(activeFingerprint);
            if (cached != null) {
                searcher = cached;
                state = State.EMBEDDING;
                embedDone = 0;
                embedTotal = 0;
                Hud.rebuildFromSaved(cached);
                Chat.ok("Loaded " + cached.entries.size() + " items and " + cached.recipeCount + " recipes from cache instantly!");
                POOL.submit(() -> embedAll(cached));
                return;
            }
        }

        try {
            dumper = new Dumper(mc);
            state = State.DUMPING;
            progressTick = 0;
            Chat.info("Scanning " + dumper.totalItems() + " items and " + dumper.totalRecipes + " recipes... (run /aichatty stop to cancel)");
        } catch (Throwable t) {
            dumper = null;
            state = searcher == null ? State.NONE : State.READY;
            Log.error("Could not start scan", t);
            Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, t.toString(), t));
        }
    }

    static void stop() {
        autoCountdown = -1;
        reminderCountdown = -1;
        if (!busy()) {
            Chat.info("No scan or indexing is currently running.");
            return;
        }
        stopRequested = true;
        if (dumper != null) {
            dumper = null;
            state = searcher == null ? State.NONE : State.READY;
            Chat.ok("Stopped item scanning.");
        } else {
            Chat.ok("Stopping indexing after the current batch (progress will be saved)...");
        }
    }

    static void onLogin() {
        Config c = Config.cur;
        if (searcher == null && !busy()) {
            if (c.autoBuild) {
                autoCountdown = c.autoBuildDelaySec * 20;
                reminderCountdown = -1;
            } else {
                autoCountdown = -1;
                reminderCountdown = 60; // ~3 seconds after joining so chat is ready
            }
        }
    }

    static void onLogout() {
        autoCountdown = -1;
        reminderCountdown = -1;
        stopRequested = true;
        if (dumper != null) {
            dumper = null;
            Log.warn("Scan cancelled because you left the world.");
        }
        // Reset searcher on world switch so another world/server's Datapacks/KubeJS recipes are never stale
        searcher = null;
        state = State.NONE;
        degraded = null;
    }

    static void onTick() {
        if (reminderCountdown > 0 && --reminderCountdown == 0) {
            reminderCountdown = -1;
            if (!busy() && searcher == null) Chat.indexReminder();
        }
        if (autoCountdown > 0 && --autoCountdown == 0) {
            autoCountdown = -1;
            if (!busy() && searcher == null) start(false);
        }
        Dumper d = dumper;
        if (d == null) return;
        try {
            if (d.step()) {
                dumper = null;
                finishScan(d);
            } else if (++progressTick % 100 == 0) {
                Log.info("Scan progress: " + d.progress());
            }
        } catch (Throwable t) {
            dumper = null;
            state = searcher == null ? State.NONE : State.READY;
            Log.error("Scan failed", t);
            Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, "scan failed: " + t, t));
        }
    }

    private static void finishScan(Dumper d) {
        List<ItemEntry> entries = d.entries();
        int recipeCount = d.recipesRead - d.recipesSkipped;
        Log.info("Scan done: " + entries.size() + " items, " + d.recipesRead + " recipes (" + d.recipesSkipped
                + " skipped), " + d.itemFailures + " items with unreadable details.");
        Searcher s = new Searcher(entries, recipeCount);
        searcher = s;
        state = State.EMBEDDING;
        embedDone = 0;
        embedTotal = 0;
        Hud.rebuildFromSaved(s);
        Chat.ok("Scan complete: " + entries.size() + " items, " + s.recipeCount + " recipes. Keyword search is ready.");
        final String fp = activeFingerprint;
        POOL.submit(() -> {
            saveItemCache(fp, entries, recipeCount);
            embedAll(s);
        });
    }

    // ---------- fast disk cache for scanned items & recipes ----------

    private static void saveItemCache(String fp, List<ItemEntry> entries, int recipeCount) {
        try {
            Path f = itemCachePath();
            Files.createDirectories(f.getParent());
            JsonObject root = new JsonObject();
            root.addProperty("fingerprint", fp);
            root.addProperty("recipeCount", recipeCount);
            JsonArray arr = new JsonArray();
            for (ItemEntry e : entries) {
                JsonObject o = new JsonObject();
                o.addProperty("id", e.id);
                o.addProperty("name", e.name);
                o.addProperty("modId", e.modId);
                o.addProperty("mod", e.mod);
                if (!e.tooltip.isEmpty()) o.addProperty("tooltip", e.tooltip);
                if (!e.tags.isEmpty()) o.add("tags", strArr(e.tags));
                if (!e.madeFrom.isEmpty()) o.add("madeFrom", strArr(e.madeFrom));
                if (!e.usedIn.isEmpty()) o.add("usedIn", strArr(e.usedIn));
                if (!e.recipeIds.isEmpty()) o.add("recipeIds", strArr(e.recipeIds));
                if (!e.craftIds.isEmpty()) o.add("craftIds", strArr(e.craftIds));
                o.addProperty("mfc", e.madeFromCount);
                o.addProperty("uic", e.usedInCount);
                arr.add(o);
            }
            root.add("entries", arr);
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
            Log.warn("Could not save item cache: " + e);
        }
    }

    private static Searcher tryLoadItemCache(String expectedFp) {
        Path f = itemCachePath();
        if (!Files.exists(f)) return null;
        try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
            JsonElement rootEl = JsonParser.parseReader(r);
            if (!rootEl.isJsonObject()) return null;
            JsonObject root = rootEl.getAsJsonObject();
            String fp = root.has("fingerprint") ? root.get("fingerprint").getAsString() : "";
            if (!expectedFp.equals(fp)) return null;
            int recipeCount = root.has("recipeCount") ? root.get("recipeCount").getAsInt() : 0;
            JsonArray arr = root.getAsJsonArray("entries");
            if (arr == null || arr.isEmpty()) return null;
            List<ItemEntry> list = new ArrayList<>(arr.size());
            for (JsonElement el : arr) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                ItemEntry e = new ItemEntry();
                e.id = LlmClient.str(o, "id");
                e.name = LlmClient.str(o, "name");
                e.modId = LlmClient.str(o, "modId");
                e.mod = LlmClient.str(o, "mod");
                e.tooltip = LlmClient.str(o, "tooltip");
                readStrArr(o, "tags", e.tags);
                readStrArr(o, "madeFrom", e.madeFrom);
                readStrArr(o, "usedIn", e.usedIn);
                readStrArr(o, "recipeIds", e.recipeIds);
                readStrArr(o, "craftIds", e.craftIds);
                e.madeFromCount = o.has("mfc") ? o.get("mfc").getAsInt() : 0;
                e.usedInCount = o.has("uic") ? o.get("uic").getAsInt() : 0;
                list.add(e);
            }
            return new Searcher(list, recipeCount);
        } catch (Exception e) {
            Log.warn("Item cache unreadable, will re-scan: " + e);
            return null;
        }
    }

    private static JsonArray strArr(List<String> list) {
        JsonArray a = new JsonArray();
        for (String s : list) a.add(s);
        return a;
    }

    private static void readStrArr(JsonObject o, String key, List<String> target) {
        if (!o.has(key) || !o.get(key).isJsonArray()) return;
        for (JsonElement el : o.getAsJsonArray(key)) {
            if (!el.isJsonNull()) target.add(el.getAsString());
        }
    }

    // ---------- background thread ----------

    private static void embedAll(Searcher s) {
        Config c = Config.cur;
        List<ItemEntry> entries = s.entries;
        try {
            if (stopRequested) {
                state = State.READY;
                return;
            }
            OllamaClient.ping();

            VectorStore store = VectorStore.load(cachePath(c.embedModel), c.embedModel);
            Set<String> ids = new HashSet<>();
            List<ItemEntry> todo = new ArrayList<>();
            for (ItemEntry e : entries) {
                e.doc = e.buildDoc(c.maxDocChars);
                e.hash = ((long) (c.docPrefix() + e.doc).hashCode() << 32) ^ e.doc.length();
                ids.add(e.id);
                VectorStore.Vec v = store.map.get(e.id);
                if (v == null || v.hash != e.hash) todo.add(e);
            }
            store.retainOnly(ids);
            active = store;
            s.vectors = store;
            embedTotal = todo.size();
            embedDone = 0;

            if (todo.isEmpty()) {
                state = State.READY;
                Chat.ok("Index ready (all " + entries.size() + " items loaded from cache). Ask away!");
                return;
            }
            if (store.size() == 0) {
                Chat.info("First-time indexing of " + todo.size() + " items. This can take 10-30 minutes; you can keep playing "
                        + "(keyword search works now, semantic search improves as it goes).");
            } else {
                Chat.info("Updating index: " + todo.size() + " new or changed items.");
            }

            long startNs = System.nanoTime();
            int nextMark = 25;
            int batches = 0;
            for (int i = 0; i < todo.size(); i += c.batchSize) {
                if (stopRequested) {
                    store.save(cachePath(c.embedModel));
                    state = State.READY;
                    Chat.ok("Indexing stopped (" + embedDone + "/" + todo.size() + " saved). Keyword search still works; run /aichatty index to resume.");
                    return;
                }
                List<ItemEntry> batch = todo.subList(i, Math.min(todo.size(), i + c.batchSize));
                embedBatch(store, batch);
                embedDone = i + batch.size();
                batches++;
                if (batches % 40 == 0) store.save(cachePath(c.embedModel));
                int pct = (int) (100L * embedDone / todo.size());
                if (pct >= nextMark && pct < 100) {
                    double secs = (System.nanoTime() - startNs) / 1e9;
                    long etaMin = Math.round(secs / embedDone * (todo.size() - embedDone) / 60.0);
                    Chat.info("Indexing " + pct + "% (" + embedDone + "/" + todo.size() + "), about " + Math.max(1, etaMin) + " min left.");
                    nextMark += 25;
                }
                if (c.throttleMs > 0) Thread.sleep(c.throttleMs);
            }
            store.save(cachePath(c.embedModel));
            state = State.READY;
            Chat.ok("Index complete: " + entries.size() + " items searchable by meaning. Ask away!");
        } catch (ItemSageException e) {
            degraded = e.getMessage();
            state = State.READY;
            Log.warn("Embedding stopped: " + e.getMessage());
            Chat.error(e);
            Chat.info("Keyword search still works. Fix the problem above, then run /aichatty index to continue (progress is saved).");
            VectorStore st = active;
            if (st != null) try { st.save(cachePath(c.embedModel)); } catch (Exception ex) { Log.warn("Could not save partial index: " + ex); }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            degraded = "internal error: " + t;
            state = State.READY;
            Log.error("Indexing crashed", t);
            Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, t.toString(), t));
        } finally {
            for (ItemEntry e : entries) e.doc = null;
        }
    }

    private static void embedBatch(VectorStore store, List<ItemEntry> batch) throws ItemSageException {
        List<String> texts = new ArrayList<>(batch.size());
        String pre = Config.cur.docPrefix();
        for (ItemEntry e : batch) texts.add(pre + e.doc);
        try {
            put(store, batch, OllamaClient.embed(texts));
        } catch (ItemSageException ex) {
            if (ex.kind != ItemSageException.Kind.OLLAMA_ERROR || batch.size() == 1) throw ex;
            Log.warn("Batch failed (" + ex.getMessage() + "), retrying items individually");
            for (ItemEntry e : batch) {
                try {
                    put(store, List.of(e), OllamaClient.embed(List.of(pre + e.doc)));
                } catch (ItemSageException single) {
                    if (single.kind != ItemSageException.Kind.OLLAMA_ERROR) throw single;
                    Log.warn("Skipping " + e.id + ": " + single.getMessage());
                }
            }
        }
    }

    private static void put(VectorStore store, List<ItemEntry> batch, List<float[]> vecs) {
        for (int j = 0; j < batch.size(); j++) {
            float[] v = vecs.get(j);
            store.dims = v.length;
            store.map.put(batch.get(j).id, VectorStore.quantize(batch.get(j).hash, VectorStore.normalize(v)));
        }
    }

    static String status() {
        Searcher s = searcher;
        int n = s == null ? 0 : s.entries.size();
        return switch (state) {
            case NONE -> "not built yet";
            case DUMPING -> "scanning game data";
            case EMBEDDING -> "embedding " + embedDone + "/" + embedTotal + " (" + n + " items searchable by keyword)";
            case READY -> n + " items" + (degraded != null ? " (degraded: " + degraded + ")" : "");
        };
    }
}
