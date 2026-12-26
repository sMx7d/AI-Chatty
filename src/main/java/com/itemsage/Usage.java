package com.itemsage;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** Counts tokens and web searches used this session (until the game is closed) for /itemsage cost. */
final class Usage {
    static final AtomicLong IN = new AtomicLong(), OUT = new AtomicLong(), REQUESTS = new AtomicLong(),
            WEB = new AtomicLong(), CACHE_HITS = new AtomicLong();

    private Usage() {}

    static void record(JsonObject resp) {
        try {
            REQUESTS.incrementAndGet();
            if (resp.has("usage") && resp.get("usage").isJsonObject()) {
                JsonObject u = resp.getAsJsonObject("usage");
                IN.addAndGet(num(u, "input_tokens"));
                OUT.addAndGet(num(u, "output_tokens"));
            }
            if (resp.has("output") && resp.get("output").isJsonArray()) {
                for (JsonElement el : resp.getAsJsonArray("output")) {
                    if (el.isJsonObject() && "web_search_call".equals(LlmClient.str(el.getAsJsonObject(), "type"))) WEB.incrementAndGet();
                }
            }
        } catch (RuntimeException e) {
            Log.warn("Could not read usage: " + e);
        }
    }

    private static long num(JsonObject o, String k) {
        try { return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsLong() : 0; } catch (RuntimeException e) { return 0; }
    }

    static double tokenCost(Config c) { return IN.get() / 1e6 * c.priceInPerM + OUT.get() / 1e6 * c.priceOutPerM; }

    static double webCost(Config c) { return WEB.get() * c.priceWebSearch; }

    static String report(Config c) {
        double tok = tokenCost(c), web = webCost(c);
        return String.format(Locale.ROOT,
                "This session: %d API requests, %,d input + %,d output tokens, %d web searches, %d answers from cache.%n"
                        + "Estimated cost: $%.4f (tokens $%.4f + web searches $%.4f).%n"
                        + "Prices used: $%.3f/M input, $%.3f/M output, $%.3f per web search (edit llm.price_* in the config; "
                        + "embeddings run locally and are free).",
                REQUESTS.get(), IN.get(), OUT.get(), WEB.get(), CACHE_HITS.get(), tok + web, tok, web,
                c.priceInPerM, c.priceOutPerM, c.priceWebSearch);
    }

    static void reset() { IN.set(0); OUT.set(0); REQUESTS.set(0); WEB.set(0); CACHE_HITS.set(0); }
}
