package com.itemsage;

import net.minecraft.client.Minecraft;
import net.neoforged.fml.loading.FMLPaths;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Owns the item index: scans the game (main thread, sliced), then embeds on a background thread.
 * Keyword search works as soon as the scan ends; semantic search improves as embedding progresses.
 */
final class IndexManager {
    enum State { NONE, DUMPING, EMBEDDING, READY }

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

    static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "AIChatty-Index");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    static {
        // If the game is closed mid-build, keep what we have so far.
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

    static boolean busy() { return state == State.DUMPING || state == State.EMBEDDING; }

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
            try { Files.deleteIfExists(cachePath(Config.cur.embedModel)); } catch (Exception e) { Log.warn("Could not delete cache: " + e); }
        }
        try {
            stopRequested = false;
            autoCountdown = -1;
            reminderCountdown = -1;
            dumper = new Dumper(mc);
            state = State.DUMPING;
            degraded = null;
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
        if (dumper != null) {
            dumper = null;
            state = searcher == null ? State.NONE : State.READY;
            Log.warn("Scan cancelled because you left the world.");
        }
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
        Log.info("Scan done: " + entries.size() + " items, " + d.recipesRead + " recipes (" + d.recipesSkipped
                + " skipped), " + d.itemFailures + " items with unreadable details.");
        Searcher s = new Searcher(entries, d.recipesRead - d.recipesSkipped);
        searcher = s;
        state = State.EMBEDDING;
        embedDone = 0;
        embedTotal = 0;
        Chat.ok("Scan complete: " + entries.size() + " items, " + s.recipeCount + " recipes. Keyword search is ready.");
        POOL.submit(() -> embedAll(s));
    }

    // ---------- background thread ----------

    private static void embedAll(Searcher s) {
        Config c = Config.cur;
        List<ItemEntry> entries = s.entries;
        try {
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
            // One bad document can break a whole batch. Retry one by one and skip the culprit.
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
