package com.itemsage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Typo/partial-word search using 3-letter chunks (trigrams) of name + id + mod.
 * Catches things like "fire stik" or "iron spells fire" when exact words don't match.
 */
final class Fuzzy {
    private final Map<Integer, int[]> post = new HashMap<>();
    private final short[] size;
    private final int n;

    Fuzzy(List<ItemEntry> entries) {
        n = entries.size();
        size = new short[n];
        Map<Integer, Integer> counts = new HashMap<>();
        int[][] grams = new int[n][];
        for (int i = 0; i < n; i++) {
            ItemEntry e = entries.get(i);
            int[] g = grams(Searcher.norm(e.name + " " + e.path().replace('_', ' ') + " " + e.modId.replace('_', ' ')));
            grams[i] = g;
            size[i] = (short) Math.min(Short.MAX_VALUE, g.length);
            for (int x : g) counts.merge(x, 1, Integer::sum);
        }
        Map<Integer, Integer> fill = new HashMap<>();
        for (Map.Entry<Integer, Integer> en : counts.entrySet()) post.put(en.getKey(), new int[en.getValue()]);
        for (int i = 0; i < n; i++) {
            for (int x : grams[i]) {
                int at = fill.merge(x, 1, Integer::sum) - 1;
                post.get(x)[at] = i;
            }
        }
    }

    static int[] grams(String text) {
        String t = " " + text + " ";
        Set<Integer> set = new HashSet<>();
        for (int i = 0; i + 3 <= t.length(); i++) {
            set.add((t.charAt(i) << 20) ^ (t.charAt(i + 1) << 10) ^ t.charAt(i + 2));
        }
        int[] out = new int[set.size()];
        int k = 0;
        for (int x : set) out[k++] = x;
        return out;
    }

    /** Entry indices, best first. */
    int[] search(String query, int k) {
        if (n == 0) return new int[0];
        int[] q = grams(Searcher.norm(query.replace(':', ' ').replace('.', ' ')));
        if (q.length == 0) return new int[0];
        short[] cnt = new short[n];
        List<Integer> touched = new ArrayList<>();
        for (int g : q) {
            int[] p = post.get(g);
            if (p == null || p.length > Math.max(10, n / 5)) continue; // too common to be useful
            for (int d : p) {
                if (cnt[d]++ == 0) touched.add(d);
            }
        }
        PriorityQueue<double[]> heap = new PriorityQueue<>(k + 1, (a, b) -> Double.compare(a[0], b[0]));
        for (int d : touched) {
            double dice = 2.0 * cnt[d] / (q.length + size[d]);
            if (dice < 0.3) continue;
            if (heap.size() < k) heap.add(new double[]{dice, d});
            else if (dice > heap.peek()[0]) {
                heap.poll();
                heap.add(new double[]{dice, d});
            }
        }
        int[] res = new int[heap.size()];
        for (int i = res.length - 1; i >= 0; i--) res[i] = (int) heap.poll()[1];
        return res;
    }
}
