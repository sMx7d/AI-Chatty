package com.itemsage;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * Chat with an OpenAI model through the Responses API.
 * Speed tricks: local search results are sent along with the question (no tool round trip needed),
 * the answer is streamed into chat line by line, and web search is only offered when it's likely useful.
 * Conversation memory lives only in this JVM, so it disappears when the game closes.
 */
final class LlmClient {
    record Answer(String text, List<String> sources) {}

    /** detailed = "!!" answers; context = player state JSON for "I'm stuck" mode (null otherwise). */
    record Options(boolean detailed, String context) {
        static final Options NONE = new Options(false, null);
    }

    /** 0 = configured web search tool, 1 = the other tool name, 2 = web search off for this session. */
    static volatile int webMode = 0;
    private static final List<JsonObject> MEMORY = new ArrayList<>();
    private static final Pattern WEBISH = Pattern.compile(
            "(?iu)(?:\\b(?:how|why|guide|tutorial|progress\\w*|strateg\\w*|explain|works?|setup|tips?|mechanics?|best|tier|unlock\\w*)\\b|"
                    + "كيف|ليش|لماذا|شرح|طريقة|وش|ايش|أفضل|افضل|دليل|مساعدة|كويست|مهمة)");

    private static final String SYSTEM = """
            You are AI Chatty, an assistant living inside a modded Minecraft 1.21.1 NeoForge game. \
            The player often does not know the exact names of items, recipes, quests, or keybinds.

            Your built-in features you can help with or remind the player about when relevant:
            - Crafting & manufacturing: every craftable item you mention with its exact `id` automatically gets clickable [Craft] (one-click crafting from inventory or via the AI Chatty button on a crafting table) and [+List] (pins ingredients to a separate per-item HUD shopping list) buttons in chat. Clicking any item name or ID opens its recipes in JEI if installed, or shows its recipe card in chat.
            - Other features: Alt+G ("What is this?") identifies held items, blocks, or hovered slots; Alt+C copies the item ID of any hovered inventory/JEI slot, held item, or block; Alt+O (or /aichatty goal gui) opens the Goals GUI; /aichatty mod <name> writes mod guides; /aichatty craft <item> crafts items; /aichatty list manages the HUD shopping lists; goal: <text> saves goals; stuck: <problem> diagnoses progression; web: <question> forces web search; /aichatty cost tracks API cost.

            How to work:
            - The user message contains LOCAL CANDIDATES: items found in the player's real game by local search. They can be incomplete or wrong. \
            If they clearly answer the question, answer right away. If not, call search_items with better queries (synonyms, mod name/namespace, singular forms).
            - Only recommend items that appear in candidates or tool results. Never invent names or IDs. Copy IDs exactly.
            - Always give the exact in-game name, the exact ID as namespace:path in backticks, and the mod. Example: **Fire Staff** `irons_spellbooks:fire_staff` (Iron's Spells 'n Spellbooks).
            - Use get_item to inspect crafting recipes, ingredients, and uses. For crafting chains, give clear numbered steps so the player can craft or pin them easily.
            - Use search_quests whenever the player asks about quests, quest chapters, tasks, rewards, or advancements.
            - Use search_keybinds whenever the player asks what key, button, hotkey, or control opens or activates something.
            - Use get_player_context whenever you need to check the player's current inventory, held item, dimension, goals, shopping list, or active quests.
            - Use web_search (if available) only for how a mod's machine or mechanic works, progression advice, or documentation—never just to find item names.

            Formatting & rules (IMPORTANT):
            - Reply in the same language the player used (keep exact item IDs in backticks).
            - NEVER include any URLs, web links, markdown links [text](url), or website domains/citations anywhere in your response.
            - Keep output clean, airy, and well-organized: ALWAYS put a blank line between paragraphs, between sections, and before headers so text is never clumped together.
            - Start directly with the answer (no preamble, no text before tool calls).
            - Use **bold** for item names, `code` for IDs, "- " bullets, numbered steps for crafting chains, and short "## " headers for multi-part answers.
            - No tables, no emojis. Keep answers concise (around 8-12 short lines with spacing) unless the player asks for detail.
            """;

    private static final JsonArray LOCAL_TOOLS = JsonParser.parseString("""
            [
             {"type":"function","name":"search_items",
              "description":"Search every item in the player's game by name, purpose, mod, tag or description. Returns the best matches with exact names and IDs.",
              "parameters":{"type":"object","properties":{
                 "query":{"type":"string","description":"What the item does or is called, e.g. 'machine that auto-mines blocks'"},
                 "limit":{"type":"integer","description":"Number of results, 1-10 (default 6)"}},
               "required":["query"]}},
             {"type":"function","name":"get_item",
              "description":"Get full details (tooltip, tags, how it is crafted, what it is used in) for one item by its exact registry ID.",
              "parameters":{"type":"object","properties":{
                 "id":{"type":"string","description":"Registry ID like 'mekanism:steel_casing'"}},
               "required":["id"]}},
             {"type":"function","name":"search_quests",
              "description":"Search the player's FTB Quests (chapters, tasks, rewards, completion status) and Minecraft/mod Advancements.",
              "parameters":{"type":"object","properties":{
                 "query":{"type":"string","description":"Quest name, chapter name, mod, or item keyword (empty for overview)"},
                 "filter":{"type":"string","enum":["all","active","completed","chapters"],"description":"Filter by status (default 'all')"},
                 "limit":{"type":"integer","description":"Number of results, 1-25 (default 10)"}},
               "required":[]}},
             {"type":"function","name":"search_keybinds",
              "description":"Look up Minecraft and modded keybindings / keyboard buttons (action name, mod category, and currently assigned key).",
              "parameters":{"type":"object","properties":{
                 "query":{"type":"string","description":"Action, mod name, or key name (e.g. 'quest', 'map', 'backpack', 'Alt+G', or empty for modded keybinds)"},
                 "limit":{"type":"integer","description":"Number of results, 1-40 (default 15)"}},
               "required":[]}},
             {"type":"function","name":"get_player_context",
              "description":"Read the player's live state: held item, inventory items, dimension, biome, XP, goals, HUD shopping list, and active quests.",
              "parameters":{"type":"object","properties":{},"required":[]}}
            ]""").getAsJsonArray();

    private LlmClient() {}

    static synchronized void clearMemory() { MEMORY.clear(); }

    static synchronized int memorySize() { return MEMORY.size(); }

    /** Receives answer text as it streams in. */
    private static final class Sink {
        final Consumer<String> out;
        volatile boolean emitted;

        Sink(Consumer<String> out) { this.out = out; }

        void delta(String d) {
            if (d.isEmpty()) return;
            emitted = true;
            out.accept(d);
        }
    }

    private static String instructions(Options o) {
        StringBuilder sb = new StringBuilder(SYSTEM);
        String g = Goals.note();
        if (!g.isEmpty()) sb.append('\n').append(g);
        String shop = Hud.shoppingListNote();
        if (!shop.isEmpty()) sb.append('\n').append(shop);
        if (o.detailed()) {
            sb.append("\nThe player asked for a DETAILED answer: be thorough (up to about 30 lines), explain your reasoning, "
                    + "give alternatives and the full crafting chain where relevant, with blank lines between sections.");
        }
        if (o.context() != null) {
            sb.append("\nSTUCK MODE: the player is stuck. Use PLAYER STATE (inventory, dimension, biome, active quests, goals, shopping list, recipes unlocked) "
                    + "and the candidates to work out what they most likely need next. Say what is missing, then give 3 to 6 concrete next steps "
                    + "with exact item names and IDs. Ask at most one short clarifying question, and only if you truly cannot proceed.");
        }
        return sb.toString();
    }

    static Answer ask(String rawQuestion, Searcher searcher, Chat.Stream out) throws ItemSageException {
        return ask(rawQuestion, searcher, out, Options.NONE);
    }

    static Answer ask(String rawQuestion, Searcher searcher, Chat.Stream out, Options opts) throws ItemSageException {
        Config c = Config.cur;
        if (c.apiKey.isBlank()) throw new ItemSageException(ItemSageException.Kind.API_KEY_MISSING, "");

        String question = rawQuestion.trim();
        boolean forceWeb = false;
        if (question.regionMatches(true, 0, "web:", 0, 4)) {
            forceWeb = true;
            question = question.substring(4).trim();
        }
        boolean offerWeb = c.webEnabled() && webMode < 2
                && (forceWeb || c.webSearchMode.equals("on") || WEBISH.matcher(question).find());

        long t0 = System.nanoTime();
        long deadline = t0 + c.totalTimeoutSec * 1_000_000_000L;

        // Local "small model" step: find candidates in the real game first, so the API needs fewer round trips.
        Searcher.Result pre = searcher.search(question, 10);
        JsonArray input = new JsonArray();
        synchronized (LlmClient.class) { for (JsonObject m : MEMORY) input.add(m); }
        input.add(msg("user", userMessage(question, pre, opts)));
        Log.info("Local search took " + (System.nanoTime() - t0) / 1_000_000 + " ms, " + pre.hits.size() + " candidates, web=" + offerWeb);

        Sink sink = new Sink(out::delta);
        String prevId = null;
        for (int round = 0; round <= c.maxToolRounds; round++) {
            if (System.nanoTime() > deadline) throw new ItemSageException(ItemSageException.Kind.TIMEOUT, "total time limit reached");
            boolean lastChance = round == c.maxToolRounds;

            JsonObject resp;
            while (true) {
                JsonObject body = buildBody(c, input, prevId, lastChance, offerWeb, opts);
                try {
                    resp = postStream(c, body, sink);
                    break;
                } catch (ItemSageException e) {
                    if (e.kind == ItemSageException.Kind.API_BAD_REQUEST && offerWeb && webMode < 2 && mentionsWebSearch(e.detail)) {
                        webMode++;
                        offerWeb = webMode < 2;
                        Log.warn("Web search fallback -> mode " + webMode + ": " + e.detail);
                        Chat.warn(webMode == 1
                                ? "Web search tool name was rejected, trying the alternative name..."
                                : "This model doesn't support web search, continuing without it (change llm.model to enable it).");
                        continue;
                    }
                    throw e;
                }
            }

            prevId = str(resp, "id");
            logUsage(resp, t0);
            List<JsonObject> calls = new ArrayList<>();
            JsonArray outArr = resp.has("output") && resp.get("output").isJsonArray() ? resp.getAsJsonArray("output") : new JsonArray();
            for (JsonElement el : outArr) {
                if (el.isJsonObject() && "function_call".equals(str(el.getAsJsonObject(), "type"))) calls.add(el.getAsJsonObject());
            }

            if (calls.isEmpty() || lastChance) {
                Answer a = extract(resp);
                if (a.text().isBlank()) {
                    String status = str(resp, "status");
                    throw new ItemSageException(ItemSageException.Kind.BAD_RESPONSE,
                            "empty answer (status: " + status + (status.equals("incomplete")
                                    ? ", raise llm.max_output_tokens" : "") + ")");
                }
                remember(question, a.text());
                return a;
            }

            JsonArray next = new JsonArray();
            for (JsonObject call : calls) {
                JsonObject o = new JsonObject();
                o.addProperty("type", "function_call_output");
                o.addProperty("call_id", str(call, "call_id"));
                o.addProperty("output", runTool(str(call, "name"), str(call, "arguments"), searcher));
                next.add(o);
            }
            input = next;
        }
        throw new ItemSageException(ItemSageException.Kind.BAD_RESPONSE, "no final answer");
    }

    /**
     * One independent question with its own instructions: no tools except optional web search, no chat memory.
     * Used for item explanations and mod guides. Streams text to onDelta (may be a no-op).
     */
    static Answer oneShot(String system, String user, int maxTokens, boolean web, Consumer<String> onDelta) throws ItemSageException {
        Config c = Config.cur;
        if (c.apiKey.isBlank()) throw new ItemSageException(ItemSageException.Kind.API_KEY_MISSING, "");
        Sink sink = new Sink(onDelta);
        while (true) {
            boolean useWeb = web && c.webEnabled() && webMode < 2;
            JsonObject b = new JsonObject();
            b.addProperty("model", c.model);
            b.addProperty("instructions", system);
            JsonArray input = new JsonArray();
            input.add(msg("user", user));
            b.add("input", input);
            b.addProperty("max_output_tokens", maxTokens);
            if (!c.reasoningEffort.isEmpty()) {
                JsonObject r = new JsonObject();
                r.addProperty("effort", c.reasoningEffort);
                b.add("reasoning", r);
            }
            if (useWeb) {
                String alt = c.webSearchTool.equals("web_search") ? "web_search_preview" : "web_search";
                JsonObject w = new JsonObject();
                w.addProperty("type", webMode == 0 ? c.webSearchTool : alt);
                JsonArray tools = new JsonArray();
                tools.add(w);
                b.add("tools", tools);
            }
            long t0 = System.nanoTime();
            try {
                JsonObject resp = postStream(c, b, sink);
                logUsage(resp, t0);
                Answer a = extract(resp);
                if (a.text().isBlank()) {
                    throw new ItemSageException(ItemSageException.Kind.BAD_RESPONSE, "empty answer (status: " + str(resp, "status") + ")");
                }
                return a;
            } catch (ItemSageException e) {
                if (useWeb && e.kind == ItemSageException.Kind.API_BAD_REQUEST && mentionsWebSearch(e.detail)) {
                    webMode++;
                    Log.warn("Web search fallback (one-shot) -> mode " + webMode + ": " + e.detail);
                    continue;
                }
                throw e;
            }
        }
    }

    private static String userMessage(String question, Searcher.Result pre, Options opts) {
        JsonArray arr = new JsonArray();
        for (ItemEntry e : pre.hits) arr.add(e.toJson(false));
        String msg = "Player question: " + question + "\n\nLOCAL CANDIDATES (from the player's game, best first):\n" + arr;
        if (opts.context() != null) msg += "\n\nPLAYER STATE (JSON):\n" + opts.context();
        return msg;
    }

    // ---------- request building ----------

    private static JsonObject buildBody(Config c, JsonArray input, String prevId, boolean noTools, boolean offerWeb, Options opts) {
        JsonObject b = new JsonObject();
        b.addProperty("model", c.model);
        b.addProperty("instructions", instructions(opts));
        b.add("input", input);
        b.addProperty("max_output_tokens", opts.detailed() ? Math.min(4000, c.maxOutputTokens * 2) : c.maxOutputTokens);
        if (!c.reasoningEffort.isEmpty()) {
            JsonObject r = new JsonObject();
            r.addProperty("effort", c.reasoningEffort);
            b.add("reasoning", r);
        }
        if (prevId != null && !prevId.isEmpty()) b.addProperty("previous_response_id", prevId);

        JsonArray tools = new JsonArray();
        for (JsonElement t : LOCAL_TOOLS) tools.add(t);
        if (offerWeb && webMode < 2) {
            String primary = c.webSearchTool;
            String alt = primary.equals("web_search") ? "web_search_preview" : "web_search";
            JsonObject w = new JsonObject();
            w.addProperty("type", webMode == 0 ? primary : alt);
            tools.add(w);
        }
        b.add("tools", tools);
        if (noTools) b.addProperty("tool_choice", "none");
        return b;
    }

    private static JsonObject msg(String role, String text) {
        JsonObject o = new JsonObject();
        o.addProperty("role", role);
        o.addProperty("content", text);
        return o;
    }

    static synchronized void remember(String q, String a) {
        int max = Config.cur.memoryMessages;
        if (max <= 0 || q == null || q.isBlank() || a == null || a.isBlank()) return;
        MEMORY.add(msg("user", ItemEntry.cut(q.trim(), 500)));
        MEMORY.add(msg("assistant", ItemEntry.cut(Markdown.stripLinks(a).trim(), 2500)));
        while (MEMORY.size() > max) MEMORY.remove(0);
    }

    // ---------- streaming HTTP with retries and precise errors ----------

    private static JsonObject postStream(Config c, JsonObject body, Sink sink) throws ItemSageException {
        body.addProperty("stream", true);
        Map<String, String> headers = Map.of("Content-Type", "application/json",
                "Authorization", "Bearer " + c.apiKey, "Accept", "text/event-stream");
        String payload = body.toString();
        ItemSageException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            final JsonObject[] fin = new JsonObject[1];
            final String[] streamErr = new String[1];
            try {
                Http.Resp r = Http.stream("POST", c.baseUrl + "/responses", headers, payload, 10_000, c.timeoutSec * 1000,
                        line -> handleSse(line, sink, fin, streamErr));
                if (r.status() >= 200 && r.status() < 300) {
                    if (fin[0] != null) return fin[0];
                    if (streamErr[0] != null) throw mapStreamError(streamErr[0]);
                    throw new ItemSageException(ItemSageException.Kind.BAD_RESPONSE, "the answer stream ended early");
                }
                last = mapHttp(r.status(), r.body());
                Log.warn("API HTTP " + r.status() + " (attempt " + attempt + "): " + OllamaClient.snippet(r.body()));
                boolean retryable = r.status() >= 500
                        || (r.status() == 429 && last.kind == ItemSageException.Kind.API_RATE_LIMIT);
                if (!retryable) throw last;
                long wait = 1500L * attempt;
                try { if (r.retryAfter() != null) wait = Math.min(8000, Long.parseLong(r.retryAfter().trim()) * 1000); } catch (NumberFormatException ignored) {}
                if (attempt < 3) sleep(wait);
            } catch (IOException e) {
                last = ItemSageException.fromNetwork(e, false);
                Log.warn("API network error (attempt " + attempt + "): " + e);
                if (sink.emitted) throw last;                       // text already shown: don't duplicate it
                if (last.kind == ItemSageException.Kind.NO_INTERNET && attempt >= 2) throw last;
                if (attempt < 3) sleep(1000L * attempt);
            }
        }
        throw last != null ? last : new ItemSageException(ItemSageException.Kind.BAD_RESPONSE, "request failed");
    }

    private static void handleSse(String line, Sink sink, JsonObject[] fin, String[] err) {
        if (!line.startsWith("data:")) return;
        String d = line.substring(5).trim();
        if (d.isEmpty() || d.equals("[DONE]")) return;
        try {
            JsonObject o = JsonParser.parseString(d).getAsJsonObject();
            String type = str(o, "type");
            switch (type) {
                case "response.output_text.delta" -> sink.delta(str(o, "delta"));
                case "response.completed", "response.incomplete" -> {
                    if (o.has("response") && o.get("response").isJsonObject()) fin[0] = o.getAsJsonObject("response");
                }
                case "response.failed" -> {
                    JsonObject resp = o.has("response") && o.get("response").isJsonObject() ? o.getAsJsonObject("response") : null;
                    JsonObject e = resp != null && resp.has("error") && resp.get("error").isJsonObject() ? resp.getAsJsonObject("error") : null;
                    err[0] = e != null ? str(e, "message") : "the response failed";
                }
                case "error" -> err[0] = str(o, "message").isEmpty() ? d : str(o, "message");
                default -> { }
            }
        } catch (RuntimeException e) {
            Log.warn("Unreadable stream line: " + OllamaClient.snippet(d));
        }
    }

    private static ItemSageException mapStreamError(String msg) {
        String l = msg.toLowerCase(Locale.ROOT);
        if (l.contains("quota") || l.contains("billing") || l.contains("credit")) return new ItemSageException(ItemSageException.Kind.API_NO_CREDIT, msg);
        if (l.contains("rate limit")) return new ItemSageException(ItemSageException.Kind.API_RATE_LIMIT, msg);
        return new ItemSageException(ItemSageException.Kind.BAD_RESPONSE, msg);
    }

    static ItemSageException mapHttp(int status, String body) {
        String msg = "", code = "";
        try {
            JsonObject err = JsonParser.parseString(body).getAsJsonObject().getAsJsonObject("error");
            if (err != null) { msg = str(err, "message"); code = str(err, "code"); }
        } catch (RuntimeException ignored) {
            msg = OllamaClient.snippet(body);
        }
        String lower = (msg + " " + code).toLowerCase(Locale.ROOT);
        ItemSageException.Kind k;
        if (status == 401) k = ItemSageException.Kind.API_KEY_REJECTED;
        else if (status == 403) k = ItemSageException.Kind.API_FORBIDDEN;
        else if (status == 404) k = ItemSageException.Kind.API_MODEL_NOT_FOUND;
        else if (status == 429) {
            k = lower.contains("quota") || lower.contains("billing") || lower.contains("credit")
                    ? ItemSageException.Kind.API_NO_CREDIT : ItemSageException.Kind.API_RATE_LIMIT;
        } else if (status == 400 || status == 422) k = ItemSageException.Kind.API_BAD_REQUEST;
        else if (status >= 500) k = ItemSageException.Kind.API_SERVER;
        else k = ItemSageException.Kind.BAD_RESPONSE;
        return new ItemSageException(k, msg);
    }

    private static boolean mentionsWebSearch(String detail) {
        String d = detail.toLowerCase(Locale.ROOT);
        return d.contains("web_search") || d.contains("web search") || d.contains("tool");
    }

    // ---------- local tools ----------

    private static String runTool(String name, String argsJson, Searcher s) {
        try {
            JsonObject a = JsonParser.parseString(argsJson == null || argsJson.isBlank() ? "{}" : argsJson).getAsJsonObject();
            if (name.equals("search_items")) {
                int limit = a.has("limit") ? Math.max(1, Math.min(10, a.get("limit").getAsInt())) : 6;
                Searcher.Result r = s.search(str(a, "query"), limit);
                JsonArray arr = new JsonArray();
                for (ItemEntry e : r.hits) arr.add(e.toJson(false));
                JsonObject o = new JsonObject();
                o.add("results", arr);
                if (r.warning != null) o.addProperty("note", r.warning);
                return o.toString();
            }
            if (name.equals("get_item")) {
                ItemEntry e = s.get(str(a, "id").trim());
                if (e == null) return "{\"error\":\"No item with that exact ID. Use search_items to find the right ID.\"}";
                return e.toJson(true).toString();
            }
            if (name.equals("search_quests")) {
                int limit = a.has("limit") ? a.get("limit").getAsInt() : 10;
                return GameData.searchQuests(str(a, "query"), str(a, "filter"), limit).toString();
            }
            if (name.equals("search_keybinds")) {
                int limit = a.has("limit") ? a.get("limit").getAsInt() : 15;
                return GameData.searchKeybinds(str(a, "query"), limit).toString();
            }
            if (name.equals("get_player_context")) {
                String snap = GameData.onMainThread(PlayerContext::snapshot, null);
                return snap != null ? snap : "{\"error\":\"Player is not currently in a world.\"}";
            }
            return "{\"error\":\"Unknown tool " + name + "\"}";
        } catch (Throwable t) {
            Log.warn("Tool " + name + " failed: " + t);
            return "{\"error\":\"tool failed: " + String.valueOf(t.getMessage()).replace('"', '\'') + "\"}";
        }
    }

    // ---------- response parsing ----------

    private static Answer extract(JsonObject resp) {
        StringBuilder text = new StringBuilder();
        if (resp.has("output") && resp.get("output").isJsonArray()) {
            for (JsonElement el : resp.getAsJsonArray("output")) {
                if (!el.isJsonObject()) continue;
                JsonObject o = el.getAsJsonObject();
                if (!"message".equals(str(o, "type")) || !o.has("content") || !o.get("content").isJsonArray()) continue;
                for (JsonElement ce : o.getAsJsonArray("content")) {
                    if (!ce.isJsonObject()) continue;
                    JsonObject part = ce.getAsJsonObject();
                    String type = str(part, "type");
                    if (type.equals("output_text")) {
                        text.append(str(part, "text"));
                    } else if (type.equals("refusal")) {
                        text.append(str(part, "refusal"));
                    }
                }
            }
        }
        return new Answer(Markdown.stripLinks(text.toString()).trim(), List.of());
    }

    private static void logUsage(JsonObject resp, long t0) {
        Usage.record(resp);
        try {
            String usage = "";
            if (resp.has("usage") && resp.get("usage").isJsonObject()) {
                JsonObject u = resp.getAsJsonObject("usage");
                usage = " input=" + str(u, "input_tokens") + " output=" + str(u, "output_tokens");
            }
            Log.info("LLM round done after " + (System.nanoTime() - t0) / 1_000_000 + " ms," + usage);
        } catch (RuntimeException ignored) {}
    }

    static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
}
