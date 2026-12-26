package com.itemsage;

import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Settings live in config/aichatty.properties (plain text, edit it freely). */
final class Config {
    static volatile Config cur = new Config();

    String ollamaUrl = "http://localhost:11434";
    String embedModel = "nomic-embed-text";
    String docPrefixRaw = "auto";
    String queryPrefixRaw = "auto";
    String keepAlive = "2m";

    boolean llmEnabled = true;
    String baseUrl = "https://api.openai.com/v1";
    String apiKey = "";
    String model = "gpt-6-luna";
    /** "auto" = try Responses API, auto-fallback to Chat Completions; "responses" or "chat" to force. */
    String apiMode = "auto";
    /** Optional extra instructions appended to the AI system prompt (e.g. preferred language or style). */
    String customPrompt = "";
    /** "auto" = offer web search only for how/why/guide style questions; "on" = always; "off" = never. */
    String webSearchMode = "auto";
    String reasoningEffort = "";
    String webSearchTool = "web_search";
    int timeoutSec = 60;
    int totalTimeoutSec = 120;
    int maxToolRounds = 4;
    int maxOutputTokens = 1200;
    int memoryMessages = 24;
    double priceInPerM = 0.15, priceOutPerM = 0.60, priceWebSearch = 0.025;

    int topK = 6;
    String chatPrefix = "!";

    boolean autoBuild = false;
    int autoBuildDelaySec = 15;
    int batchSize = 32;
    int maxDocChars = 900;
    int throttleMs = 0;

    final List<String> problems = new ArrayList<>();

    static Path file() { return FMLPaths.CONFIGDIR.get().resolve("aichatty.properties"); }

    static Config load() {
        Config c = new Config();
        Path f = file();
        try {
            if (!Files.exists(f)) {
                Files.createDirectories(f.getParent());
                Path legacy = FMLPaths.CONFIGDIR.get().resolve("itemsage.properties");
                if (Files.exists(legacy)) {
                    Files.copy(legacy, f);
                    Log.info("Migrated legacy config to: " + f);
                } else {
                    Files.writeString(f, TEMPLATE, StandardCharsets.UTF_8);
                    Log.info("Created default config: " + f);
                }
            }
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) { p.load(r); }

            c.ollamaUrl = trimSlash(str(p, "ollama.url", c.ollamaUrl));
            c.embedModel = str(p, "ollama.embed_model", c.embedModel);
            c.keepAlive = str(p, "ollama.keep_alive", c.keepAlive);
            c.docPrefixRaw = str(p, "ollama.doc_prefix", c.docPrefixRaw);
            c.queryPrefixRaw = str(p, "ollama.query_prefix", c.queryPrefixRaw);

            c.llmEnabled = bool(c, p, "llm.enabled", c.llmEnabled);
            c.baseUrl = trimSlash(str(p, "llm.base_url", c.baseUrl));
            c.apiKey = str(p, "llm.api_key", "");
            c.model = str(p, "llm.model", c.model);
            c.apiMode = apiMode(c, p, c.apiMode);
            c.customPrompt = str(p, "llm.custom_prompt", c.customPrompt);
            c.webSearchMode = webMode(c, p, c.webSearchMode);
            c.reasoningEffort = str(p, "llm.reasoning_effort", c.reasoningEffort);
            c.webSearchTool = str(p, "llm.web_search_tool", c.webSearchTool);
            c.timeoutSec = num(c, p, "llm.timeout_seconds", c.timeoutSec, 5, 600);
            c.totalTimeoutSec = num(c, p, "llm.total_timeout_seconds", c.totalTimeoutSec, 10, 900);
            c.maxToolRounds = num(c, p, "llm.max_tool_rounds", c.maxToolRounds, 1, 10);
            c.maxOutputTokens = num(c, p, "llm.max_output_tokens", c.maxOutputTokens, 100, 16000);
            c.memoryMessages = num(c, p, "llm.memory_messages", c.memoryMessages, 0, 200);
            c.priceInPerM = dbl(c, p, "llm.price_input_per_million", c.priceInPerM);
            c.priceOutPerM = dbl(c, p, "llm.price_output_per_million", c.priceOutPerM);
            c.priceWebSearch = dbl(c, p, "llm.price_per_web_search", c.priceWebSearch);

            c.topK = num(c, p, "search.results", c.topK, 1, 15);
            c.chatPrefix = str(p, "chat.prefix", c.chatPrefix);

            c.autoBuild = bool(c, p, "index.auto_build", c.autoBuild);
            c.autoBuildDelaySec = num(c, p, "index.auto_build_delay_seconds", c.autoBuildDelaySec, 0, 300);
            c.batchSize = num(c, p, "index.batch_size", c.batchSize, 1, 256);
            c.maxDocChars = num(c, p, "index.max_doc_chars", c.maxDocChars, 200, 4000);
            c.throttleMs = num(c, p, "index.throttle_ms", c.throttleMs, 0, 5000);
        } catch (Exception e) {
            c.problems.add("Could not read config file: " + e);
            Log.error("Config load failed, using defaults", e);
        }
        if (c.apiKey.isBlank()) {
            String env = System.getenv("OPENAI_API_KEY");
            if (env != null && !env.isBlank()) c.apiKey = env.trim();
        }
        Log.setSecret(c.apiKey);
        for (String pr : c.problems) Log.warn("Config: " + pr);
        cur = c;
        return c;
    }

    /** Updates the given keys in config/aichatty.properties (preserving comments) and reloads Config.cur. */
    static void save(Map<String, String> updates) {
        Path f = file();
        try {
            Files.createDirectories(f.getParent());
            List<String> lines = Files.exists(f)
                    ? Files.readAllLines(f, StandardCharsets.UTF_8)
                    : new ArrayList<>(List.of(TEMPLATE.split("\\R", -1)));

            Map<String, String> remaining = new LinkedHashMap<>(updates);
            List<String> out = new ArrayList<>(lines.size() + remaining.size());
            for (String line : lines) {
                String trimmed = line.trim();
                if (!trimmed.isEmpty() && !trimmed.startsWith("#") && !trimmed.startsWith("!")) {
                    int eq = line.indexOf('=');
                    if (eq > 0) {
                        String key = line.substring(0, eq).trim();
                        if (remaining.containsKey(key)) {
                            out.add(key + "=" + remaining.remove(key));
                            continue;
                        }
                    }
                }
                out.add(line);
            }
            for (Map.Entry<String, String> e : remaining.entrySet()) {
                out.add(e.getKey() + "=" + e.getValue());
            }
            Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
            Files.writeString(tmp, String.join(System.lineSeparator(), out) + System.lineSeparator(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException ex) {
                Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            Log.error("Config save failed", e);
        }
        load();
    }

    String docPrefix() {
        if (!docPrefixRaw.equalsIgnoreCase("auto")) return withSpace(docPrefixRaw);
        return embedModel.toLowerCase().startsWith("nomic-embed-text") ? "search_document: " : "";
    }

    String queryPrefix() {
        if (!queryPrefixRaw.equalsIgnoreCase("auto")) return withSpace(queryPrefixRaw);
        String m = embedModel.toLowerCase();
        if (m.startsWith("nomic-embed-text")) return "search_query: ";
        if (m.startsWith("mxbai-embed") || m.startsWith("snowflake-arctic-embed")) return "Represent this sentence for searching relevant passages: ";
        return "";
    }

    boolean webEnabled() { return !webSearchMode.equals("off"); }

    private static String withSpace(String s) { return s.isEmpty() || s.endsWith(" ") ? s : s + " "; }

    private static String apiMode(Config c, Properties p, String def) {
        String v = p.getProperty("llm.api_mode");
        if (v == null || v.isBlank()) return def;
        v = v.trim().toLowerCase();
        return switch (v) {
            case "auto", "responses", "chat" -> v;
            default -> { c.problems.add("llm.api_mode must be auto, responses or chat (got '" + v + "'), using auto"); yield "auto"; }
        };
    }

    private static String webMode(Config c, Properties p, String def) {
        String v = p.getProperty("llm.web_search");
        if (v == null || v.isBlank()) return def;
        v = v.trim().toLowerCase();
        return switch (v) {
            case "true", "yes", "on", "always" -> "on";
            case "false", "no", "off" -> "off";
            case "auto" -> "auto";
            default -> { c.problems.add("llm.web_search must be auto, on or off (got '" + v + "'), using auto"); yield "auto"; }
        };
    }

    String maskedKey() {
        if (apiKey.isBlank()) return "(not set)";
        if (apiKey.length() <= 8) return "(set)";
        return apiKey.substring(0, 3) + "..." + apiKey.substring(apiKey.length() - 4);
    }

    private static String trimSlash(String s) {
        String t = s.trim();
        while (t.endsWith("/")) t = t.substring(0, t.length() - 1);
        return t;
    }

    private static String str(Properties p, String key, String def) {
        String v = p.getProperty(key);
        return v == null ? def : v.trim();
    }

    private static boolean bool(Config c, Properties p, String key, boolean def) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) return def;
        v = v.trim().toLowerCase();
        if (v.equals("true") || v.equals("yes") || v.equals("on")) return true;
        if (v.equals("false") || v.equals("no") || v.equals("off")) return false;
        c.problems.add(key + " must be true or false (got '" + v + "'), using " + def);
        return def;
    }

    private static double dbl(Config c, Properties p, String key, double def) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) return def;
        try {
            double d = Double.parseDouble(v.trim());
            if (d < 0 || d > 1000) throw new NumberFormatException();
            return d;
        } catch (NumberFormatException e) {
            c.problems.add(key + " must be a number like 0.15 (got '" + v + "'), using " + def);
            return def;
        }
    }

    private static int num(Config c, Properties p, String key, int def, int min, int max) {
        String v = p.getProperty(key);
        if (v == null || v.isBlank()) return def;
        try {
            int n = Integer.parseInt(v.trim());
            if (n < min || n > max) {
                c.problems.add(key + " must be between " + min + " and " + max + " (got " + n + "), using " + def);
                return def;
            }
            return n;
        } catch (NumberFormatException e) {
            c.problems.add(key + " must be a whole number (got '" + v + "'), using " + def);
            return def;
        }
    }

    private static final String TEMPLATE = """
            # AI Chatty config. Edit in-game via Mods -> AI Chatty -> Config, or edit here and run /aichatty reload.

            # ---------- AI answers (OpenAI Responses API) ----------
            # Set to false to use plain search results only (no API calls at all).
            llm.enabled=true
            # Paste your key after the = sign. You can instead set an OPENAI_API_KEY environment variable.
            llm.api_key=
            llm.base_url=https://api.openai.com/v1
            llm.model=gpt-6-luna
            # auto = use Responses API and auto-fallback to /chat/completions for OpenAI-compatible providers.
            # Set to "chat" to force /chat/completions or "responses" to force /responses.
            llm.api_mode=auto
            # Optional extra instructions for the AI (e.g. "Always reply in Arabic" or "Keep answers under 5 lines").
            llm.custom_prompt=
            # auto = web search is offered only for how/why/guide style questions (faster, cheaper).
            # on = always offered, off = never. Start a question with "web:" to force it for that question.
            llm.web_search=auto
            # web_search is the current tool name; the mod auto-falls back to web_search_preview if needed.
            llm.web_search_tool=web_search
            llm.timeout_seconds=60
            llm.total_timeout_seconds=120
            llm.max_tool_rounds=4
            # Reasoning models spend output tokens thinking, so keep this generous.
            llm.max_output_tokens=1200
            # Messages remembered for follow-up questions (kept until you close the game).
            llm.memory_messages=24
            # Used only by /aichatty cost. Defaults are gpt-4o-mini's list prices and OpenAI's 4o-series web search price;
            # check your provider pricing and edit these if you change the model.
            llm.price_input_per_million=0.15
            llm.price_output_per_million=0.60
            llm.price_per_web_search=0.025
            # Optional, only for reasoning models (e.g. minimal, low). Leave empty for gpt-4o-mini.
            llm.reasoning_effort=

            # ---------- Embeddings (Ollama, runs on your GPU) ----------
            ollama.url=http://localhost:11434
            # nomic-embed-text is small and fast. bge-m3 / mxbai-embed-large are bigger and a bit slower.
            ollama.embed_model=nomic-embed-text
            # auto picks the right text prefixes for known models.
            ollama.doc_prefix=auto
            ollama.query_prefix=auto
            # How long the model stays in VRAM after the last use.
            ollama.keep_alive=2m

            # ---------- Chat ----------
            # Type this at the start of a chat message to ask (for example: !what makes power).
            # /ask <question> always works. Leave empty so EVERY normal chat message goes directly to AI Chatty.
            chat.prefix=!
            search.results=6

            # ---------- Indexing ----------
            index.auto_build=false
            index.auto_build_delay_seconds=15
            index.batch_size=32
            index.max_doc_chars=900
            # Raise this (for example 50) if the game stutters while indexing.
            index.throttle_ms=0
            """;
}
