package com.itemsage;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Talks to the local Ollama server for embeddings. */
final class OllamaClient {
    private static final Map<String, String> JSON = Map.of("Content-Type", "application/json");

    private OllamaClient() {}

    /** Throws a precise error if Ollama is down or the model isn't installed. */
    static void ping() throws ItemSageException {
        Config c = Config.cur;
        Http.Resp r;
        try {
            r = Http.request("GET", c.ollamaUrl + "/api/tags", Map.of(), null, 3000, 5000);
        } catch (IOException e) {
            throw ItemSageException.fromNetwork(e, true);
        }
        if (r.status() != 200) {
            throw new ItemSageException(ItemSageException.Kind.OLLAMA_ERROR, "HTTP " + r.status() + " " + snippet(r.body()));
        }
        try {
            JsonArray models = JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonArray("models");
            String want = c.embedModel;
            boolean found = false;
            if (models != null) {
                for (JsonElement m : models) {
                    String name = m.getAsJsonObject().get("name").getAsString();
                    if (name.equals(want) || name.startsWith(want + ":")) { found = true; break; }
                }
            }
            if (!found) {
                throw new ItemSageException(ItemSageException.Kind.OLLAMA_MODEL_MISSING, "ollama pull " + want);
            }
        } catch (ItemSageException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ItemSageException(ItemSageException.Kind.OLLAMA_ERROR, "unreadable /api/tags reply", e);
        }
    }

    static float[] embedQuery(String q) throws ItemSageException {
        return embed(List.of(Config.cur.queryPrefix() + q)).get(0);
    }

    static List<float[]> embed(List<String> texts) throws ItemSageException {
        Config c = Config.cur;
        JsonObject body = new JsonObject();
        body.addProperty("model", c.embedModel);
        JsonArray in = new JsonArray();
        for (String t : texts) in.add(t);
        body.add("input", in);
        body.addProperty("keep_alive", c.keepAlive);
        body.addProperty("truncate", true);
        String payload = body.toString();

        ItemSageException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                Http.Resp r = Http.request("POST", c.ollamaUrl + "/api/embed", JSON, payload, 5000, 180_000);
                if (r.status() == 200) return parse(r.body(), texts.size());
                if (r.status() == 404) {
                    throw new ItemSageException(ItemSageException.Kind.OLLAMA_MODEL_MISSING, "ollama pull " + c.embedModel);
                }
                last = new ItemSageException(ItemSageException.Kind.OLLAMA_ERROR,
                        "HTTP " + r.status() + " " + snippet(r.body()));
                if (r.status() < 500) throw last;
            } catch (IOException e) {
                last = ItemSageException.fromNetwork(e, true);
                if (last.kind == ItemSageException.Kind.OLLAMA_DOWN) throw last;
            }
            Log.warn("Ollama embed attempt " + attempt + " failed: " + last.getMessage());
            if (attempt < 3) sleep(1000L * attempt);
        }
        throw last;
    }

    private static List<float[]> parse(String body, int expected) throws ItemSageException {
        try {
            JsonArray arr = JsonParser.parseString(body).getAsJsonObject().getAsJsonArray("embeddings");
            if (arr == null || arr.size() != expected) {
                throw new ItemSageException(ItemSageException.Kind.BAD_RESPONSE,
                        "Ollama returned " + (arr == null ? 0 : arr.size()) + " vectors for " + expected + " texts");
            }
            List<float[]> out = new ArrayList<>(expected);
            for (JsonElement row : arr) {
                JsonArray a = row.getAsJsonArray();
                float[] v = new float[a.size()];
                for (int i = 0; i < v.length; i++) v[i] = a.get(i).getAsFloat();
                out.add(v);
            }
            return out;
        } catch (ItemSageException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ItemSageException(ItemSageException.Kind.BAD_RESPONSE, "could not parse Ollama reply", e);
        }
    }

    static String snippet(String s) {
        if (s == null) return "";
        String t = s.replace('\n', ' ').trim();
        return t.length() > 200 ? t.substring(0, 200) + "..." : t;
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
