package com.itemsage;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Hybrid search: keyword (BM25) + fuzzy (typos / partial words) + semantic (embeddings),
 * merged with weighted reciprocal rank fusion.
 */
final class Searcher {
    static final class Result {
        final List<ItemEntry> hits = new ArrayList<>();
        String warning;
    }

    final List<ItemEntry> entries;
    final Map<String, Integer> idx = new HashMap<>();
    final Map<String, List<Integer>> byName = new HashMap<>();
    final Set<String> firstWords = new HashSet<>();
    final Bm25 bm25;
    final Fuzzy fuzzy;
    volatile VectorStore vectors;
    final int recipeCount;

    Searcher(List<ItemEntry> entries, int recipeCount) {
        this.entries = entries;
        this.recipeCount = recipeCount;
        for (int i = 0; i < entries.size(); i++) {
            ItemEntry e = entries.get(i);
            idx.put(e.id, i);
            String normalized = norm(e.name);
            byName.computeIfAbsent(normalized, k -> new ArrayList<>()).add(i);
            int sp = normalized.indexOf(' ');
            String fw = sp < 0 ? normalized : normalized.substring(0, sp);
            if (!fw.isEmpty()) firstWords.add(fw);
        }
        this.bm25 = new Bm25(entries);
        this.fuzzy = new Fuzzy(entries);
    }

    ItemEntry get(String id) {
        Integer i = idx.get(id);
        return i == null ? null : entries.get(i);
    }

    boolean hasFirstWord(String word) {
        if (word == null || word.isEmpty()) return false;
        String w = norm(word);
        if (firstWords.contains(w)) return true;
        if (w.length() > 3 && w.endsWith("s") && firstWords.contains(w.substring(0, w.length() - 1))) return true;
        return w.length() > 4 && w.endsWith("es") && firstWords.contains(w.substring(0, w.length() - 2));
    }

    ItemEntry findByName(String name) {
        if (name == null || name.isBlank()) return null;
        String n = norm(name);
        List<Integer> hits = byName.get(n);
        if (hits != null && !hits.isEmpty()) return entries.get(hits.get(0));
        if (n.length() > 3 && n.endsWith("s") && !n.endsWith("ss")) {
            hits = byName.get(n.substring(0, n.length() - 1));
            if (hits != null && !hits.isEmpty()) return entries.get(hits.get(0));
        }
        if (n.length() > 4 && n.endsWith("es")) {
            hits = byName.get(n.substring(0, n.length() - 2));
            if (hits != null && !hits.isEmpty()) return entries.get(hits.get(0));
        }
        return null;
    }

    /** Fast ASCII normalization without Regex overhead (hot path during chat streaming). */
    static String norm(String s) {
        if (s == null || s.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(s.length());
        boolean lastSpace = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\'' || c == '\u2019') continue;
            if (c >= 'A' && c <= 'Z') {
                sb.append((char) (c + 32));
                lastSpace = false;
            } else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                sb.append(c);
                lastSpace = false;
            } else if (!lastSpace) {
                sb.append(' ');
                lastSpace = true;
            }
        }
        int len = sb.length();
        if (len > 0 && sb.charAt(len - 1) == ' ') sb.setLength(len - 1);
        return sb.toString();
    }

    Result search(String query, int k) {
        Result r = new Result();
        int pool = Math.max(40, k * 5);
        Map<Integer, Double> score = new HashMap<>();

        int[] kw = bm25.search(query, pool);
        for (int rank = 0; rank < kw.length; rank++) score.merge(kw[rank], 1.0 / (60 + rank), Double::sum);

        int[] fz = fuzzy.search(query, pool);
        for (int rank = 0; rank < fz.length; rank++) score.merge(fz[rank], 0.7 / (60 + rank), Double::sum);

        VectorStore vs = vectors;
        if (vs != null && !vs.isEmpty()) {
            try {
                float[] q = VectorStore.normalize(OllamaClient.embedQuery(query));
                List<VectorStore.Scored> top = vs.search(q, pool);
                int rank = 0;
                for (VectorStore.Scored sc : top) {
                    Integer i = idx.get(sc.id());
                    if (i == null) continue;
                    score.merge(i, 1.0 / (60 + rank), Double::sum);
                    rank++;
                }
                int pct = entries.isEmpty() ? 100 : (int) (100L * vs.size() / entries.size());
                if (pct < 95) r.warning = "Semantic index is only " + pct + "% built, so results may be incomplete.";
            } catch (ItemSageException ex) {
                r.warning = "Semantic search unavailable (" + ex.kind.title + "), using keyword search only.";
                Log.warn("Semantic search failed: " + ex.getMessage());
            }
        } else {
            r.warning = IndexManager.state == IndexManager.State.EMBEDDING
                    ? "Semantic index is still building, using keyword search for now."
                    : "Semantic search isn't ready, using keyword search only.";
        }

        List<Integer> exact = byName.get(norm(query));
        if (exact != null) for (int i : exact) score.merge(i, 1.0, Double::sum);
        Integer idHit = idx.get(query.trim().toLowerCase(Locale.ROOT));
        if (idHit != null) score.merge(idHit, 1.0, Double::sum);

        List<Map.Entry<Integer, Double>> sorted = new ArrayList<>(score.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        for (int i = 0; i < Math.min(k, sorted.size()); i++) r.hits.add(entries.get(sorted.get(i).getKey()));
        return r;
    }
}
