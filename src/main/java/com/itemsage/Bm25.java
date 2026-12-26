package com.itemsage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/** Keyword search (BM25). Great for exact names, mod names and tags. */
final class Bm25 {
    private static final float K1 = 1.2f, B = 0.75f;
    private static final Set<String> STOP = Set.of("the", "an", "of", "to", "for", "and", "or", "in", "on", "is", "it",
            "that", "this", "what", "which", "how", "do", "does", "can", "me", "my", "get", "want", "need", "with",
            "from", "by", "at", "as", "be", "are", "there", "use", "used", "make", "makes", "thing", "something",
            "item", "name", "called", "you", "your", "i", "so", "i'm");

    /** Words players use for the same kind of thing. Matches count half as much as the real word. */
    private static final Map<String, String[]> SYN = Map.ofEntries(
            Map.entry("stick", new String[]{"staff", "wand", "rod"}),
            Map.entry("staff", new String[]{"stick", "wand", "rod"}),
            Map.entry("wand", new String[]{"staff", "rod", "stick"}),
            Map.entry("rod", new String[]{"staff", "wand", "stick"}),
            Map.entry("sword", new String[]{"blade", "saber", "katana"}),
            Map.entry("blade", new String[]{"sword", "saber"}),
            Map.entry("gun", new String[]{"rifle", "pistol", "firearm"}),
            Map.entry("pick", new String[]{"pickaxe"}),
            Map.entry("armour", new String[]{"armor"}),
            Map.entry("armor", new String[]{"armour", "chestplate", "helmet"}),
            Map.entry("bag", new String[]{"backpack", "pouch"}),
            Map.entry("backpack", new String[]{"bag"}),
            Map.entry("hammer", new String[]{"mallet"}),
            Map.entry("book", new String[]{"tome", "grimoire", "spellbook"}),
            Map.entry("spellbook", new String[]{"book", "tome", "grimoire"}),
            Map.entry("spell", new String[]{"magic"}),
            Map.entry("magic", new String[]{"spell", "arcane"}),
            Map.entry("fuel", new String[]{"coal", "burn"}),
            Map.entry("power", new String[]{"energy", "generator"}),
            Map.entry("energy", new String[]{"power", "rf", "fe"}),
            Map.entry("storage", new String[]{"chest", "barrel", "crate"}));

    private static final class Post {
        int[] d = new int[4];
        float[] f = new float[4];
        int n;

        void add(int doc, float tf) {
            if (n == d.length) {
                d = java.util.Arrays.copyOf(d, n * 2);
                f = java.util.Arrays.copyOf(f, n * 2);
            }
            d[n] = doc;
            f[n] = tf;
            n++;
        }
    }

    private final Map<String, Post> index = new HashMap<>();
    private final float[] len;
    private final int n;
    private final float avg;

    Bm25(List<ItemEntry> entries) {
        n = entries.size();
        len = new float[n];
        float total = 0;
        for (int i = 0; i < n; i++) {
            ItemEntry e = entries.get(i);
            Map<String, Float> tf = new HashMap<>();
            add(tf, e.name, 3f);
            add(tf, e.path(), 2f);
            add(tf, e.mod, 1f);
            add(tf, e.modId, 1.5f);
            for (String t : e.tags) add(tf, t, 0.7f);
            add(tf, e.tooltip, 0.5f);
            float l = 0;
            for (Map.Entry<String, Float> en : tf.entrySet()) {
                l += en.getValue();
                index.computeIfAbsent(en.getKey(), k -> new Post()).add(i, en.getValue());
            }
            len[i] = l;
            total += l;
        }
        avg = n == 0 ? 1f : Math.max(1f, total / n);
    }

    private static void add(Map<String, Float> tf, String text, float w) {
        for (String t : tokens(text, false)) tf.merge(t, w, Float::sum);
    }

    static List<String> tokens(String text, boolean dropStop) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.toLowerCase(Locale.ROOT).replace("'", "").replace("\u2019", "").split("[^a-z0-9]+")) {
            if (raw.length() < 2) continue;
            if (dropStop && STOP.contains(raw)) continue;
            String t = raw;
            if (t.length() > 3 && t.endsWith("s") && !t.endsWith("ss")) t = t.substring(0, t.length() - 1);
            out.add(t);
        }
        return out;
    }

    /** Returns entry indices, best first. */
    int[] search(String query, int k) {
        if (n == 0 || k <= 0) return new int[0];
        List<String> terms = new ArrayList<>(new java.util.LinkedHashSet<>(tokens(query, true)));
        if (terms.isEmpty()) terms = new ArrayList<>(new java.util.LinkedHashSet<>(tokens(query, false)));
        Map<String, Float> weights = new java.util.LinkedHashMap<>();
        for (String t : terms) weights.put(t, 1f);
        for (String t : terms) {
            String[] syn = SYN.get(t);
            if (syn != null) for (String sy : syn) weights.putIfAbsent(sy, 0.5f);
        }
        float[] sc = new float[n];
        for (Map.Entry<String, Float> te : weights.entrySet()) {
            Post p = index.get(te.getKey());
            if (p == null) continue;
            double idf = te.getValue() * Math.log(1 + (n - p.n + 0.5) / (p.n + 0.5));
            for (int j = 0; j < p.n; j++) {
                int d = p.d[j];
                float f = p.f[j];
                sc[d] += (float) (idf * f * (K1 + 1) / (f + K1 * (1 - B + B * len[d] / avg)));
            }
        }
        PriorityQueue<Integer> heap = new PriorityQueue<>(k + 1, (a, b) -> Float.compare(sc[a], sc[b]));
        for (int i = 0; i < n; i++) {
            if (sc[i] <= 0) continue;
            if (heap.size() < k) heap.add(i);
            else if (sc[i] > sc[heap.peek()]) {
                heap.poll();
                heap.add(i);
            }
        }
        int[] res = new int[heap.size()];
        for (int i = res.length - 1; i >= 0; i--) res[i] = heap.poll();
        return res;
    }
}
