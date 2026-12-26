package com.itemsage;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Commands (/ask, /aichatty, /itemsage) and the question pipeline. Nothing in here may crash or stay silent. */
final class AskHandler {
    private static final Pattern STUCK = Pattern.compile("(?i)^stuck\\b\\s*[:,-]?\\s*");
    private static final Pattern GOAL = Pattern.compile("(?is)^(?:my\\s+)?goal\\s*:\\s*(.+)$");
    private static final Pattern TRAILING_COUNT = Pattern.compile("^(.*?)(?:\\s+(\\d{1,3}))?$");

    private static final ExecutorService ASK_POOL = pool("AIChatty-Ask");
    private static final ExecutorService QUICK_POOL = pool("AIChatty-Quick");

    private AskHandler() {}

    private static ExecutorService pool(String name) {
        return Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, name);
            t.setDaemon(true);
            return t;
        });
    }

    /** Background work for hover summaries, explanations and mod guides (kept apart from the chat queue). */
    static void submitQuick(Runnable r) { QUICK_POOL.submit(r); }

    static void register(CommandDispatcher<CommandSourceStack> d) {
        d.register(Commands.literal("ask")
                .then(Commands.argument("question", StringArgumentType.greedyString())
                        .executes(ctx -> { ask(StringArgumentType.getString(ctx, "question")); return 1; }))
                .executes(ctx -> { help(); return 1; }));

        registerRoot(d, "aichatty");
        registerRoot(d, "itemsage");
    }

    private static void registerRoot(CommandDispatcher<CommandSourceStack> d, String root) {
        d.register(Commands.literal(root)
                .then(Commands.literal("status").executes(ctx -> { status(); return 1; }))
                .then(Commands.literal("index")
                        .executes(ctx -> { IndexManager.start(false); return 1; })
                        .then(Commands.literal("stop").executes(ctx -> { IndexManager.stop(); return 1; })))
                .then(Commands.literal("stop").executes(ctx -> { IndexManager.stop(); return 1; }))
                .then(Commands.literal("reindex").executes(ctx -> { IndexManager.start(true); return 1; }))
                .then(Commands.literal("reload").executes(ctx -> { reload(); return 1; }))
                .then(Commands.literal("cost").executes(ctx -> { cost(); return 1; }))
                .then(Commands.literal("craft")
                        .then(Commands.argument("item", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> suggestItems(b, true))
                                .executes(ctx -> { CraftHelper.craft(StringArgumentType.getString(ctx, "item")); return 1; })))
                .then(Commands.literal("find")
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(ctx -> { find(StringArgumentType.getString(ctx, "text")); return 1; })))
                .then(Commands.literal("jei")
                        .then(Commands.argument("item", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> suggestItems(b, false))
                                .executes(ctx -> { jei(StringArgumentType.getString(ctx, "item")); return 1; })))
                .then(Commands.literal("uses")
                        .then(Commands.argument("item", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> suggestItems(b, false))
                                .executes(ctx -> { uses(StringArgumentType.getString(ctx, "item")); return 1; })))
                .then(Commands.literal("cancel").executes(ctx -> {
                    if (LlmClient.cancelActive()) Chat.ok("Cancelled the active AI request.");
                    else Chat.info("No AI request is currently running.");
                    return 1;
                }))
                .then(Commands.literal("history").executes(ctx -> { ChatHistoryScreen.open(); return 1; }))
                .then(Commands.literal("mod")
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .suggests((ctx, b) -> suggestMods(b))
                                .executes(ctx -> { Explain.modOverview(StringArgumentType.getString(ctx, "name")); return 1; })))
                .then(Commands.literal("stuck")
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(ctx -> { ask("stuck: " + StringArgumentType.getString(ctx, "text")); return 1; })))
                .then(Commands.literal("goal")
                        .executes(ctx -> { showGoals(); return 1; })
                        .then(Commands.literal("gui").executes(ctx -> { GoalsScreen.open(); return 1; }))
                        .then(Commands.literal("hud").executes(ctx -> {
                            boolean vis = Goals.toggleHudVisible();
                            Chat.ok("Goals HUD is now " + (vis ? "visible" : "hidden") + ".");
                            return 1;
                        }))
                        .then(Commands.literal("clear").executes(ctx -> { Goals.clear(); Chat.ok("Goals cleared."); return 1; }))
                        .then(Commands.argument("text", StringArgumentType.greedyString())
                                .executes(ctx -> { addGoal(StringArgumentType.getString(ctx, "text")); return 1; })))
                .then(Commands.literal("list")
                        .executes(ctx -> { showList(); return 1; })
                        .then(Commands.literal("gui").executes(ctx -> { ShoppingListScreen.open(); return 1; }))
                        .then(Commands.literal("hud").executes(ctx -> {
                            boolean vis = Hud.toggleShoppingHudVisible();
                            Chat.ok("Shopping lists HUD is now " + (vis ? "visible" : "hidden") + ".");
                            return 1;
                        }))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("number", IntegerArgumentType.integer(1, 50))
                                        .executes(ctx -> {
                                            int n = IntegerArgumentType.getInteger(ctx, "number");
                                            if (Hud.removeList(n - 1)) Chat.ok("Removed shopping list #" + n + ".");
                                            else Chat.warn("No shopping list #" + n + " exists.");
                                            return 1;
                                        })))
                        .then(Commands.literal("clear").executes(ctx -> { Hud.clearList(); Chat.ok("Shopping list cleared."); return 1; }))
                        .then(Commands.literal("add")
                                .then(Commands.argument("item", StringArgumentType.greedyString())
                                        .suggests((ctx, b) -> suggestItems(b, false))
                                        .executes(ctx -> { listAdd(StringArgumentType.getString(ctx, "item")); return 1; }))))
                .then(Commands.literal("clear").executes(ctx -> {
                    LlmClient.clearMemory();
                    Chat.ok("Conversation memory cleared.");
                    return 1;
                }))
                .then(Commands.literal("cache").then(Commands.literal("clear").executes(ctx -> {
                    AiCache.clear();
                    Chat.ok("Saved explanations and mod guides cleared.");
                    return 1;
                })))
                .then(Commands.literal("log").executes(ctx -> {
                    Chat.info("Log file: " + Log.file());
                    return 1;
                }))
                .executes(ctx -> { help(); return 1; }));
    }

    /** Tab auto-complete for installed mod IDs and display names. */
    private static CompletableFuture<Suggestions> suggestMods(SuggestionsBuilder builder) {
        try {
            String rem = builder.getRemainingLowerCase().trim();
            Map<String, String> mods = new LinkedHashMap<>();
            Searcher s = IndexManager.searcher;
            if (s != null) {
                for (ItemEntry e : s.entries) mods.putIfAbsent(e.modId, e.mod);
            }
            for (IModInfo info : ModList.get().getMods()) {
                mods.putIfAbsent(info.getModId(), info.getDisplayName());
            }
            List<String> prefixMatches = new ArrayList<>();
            List<String> containsMatches = new ArrayList<>();
            for (Map.Entry<String, String> m : mods.entrySet()) {
                String id = m.getKey();
                String display = m.getValue();
                if (id.equals("minecraft") || id.equals("neoforge") || id.equals("forge")) continue;
                String idL = id.toLowerCase(Locale.ROOT);
                String dispL = display.toLowerCase(Locale.ROOT);
                if (rem.isEmpty()) {
                    prefixMatches.add(id);
                } else if (idL.startsWith(rem)) {
                    prefixMatches.add(id);
                } else if (dispL.startsWith(rem)) {
                    prefixMatches.add(display);
                } else if (idL.contains(rem)) {
                    containsMatches.add(id);
                } else if (dispL.contains(rem)) {
                    containsMatches.add(display);
                }
            }
            int added = 0;
            for (String v : prefixMatches) {
                builder.suggest(v);
                if (++added >= 50) break;
            }
            for (String v : containsMatches) {
                if (added >= 50) break;
                builder.suggest(v);
                added++;
            }
        } catch (Throwable t) {
            Log.warn("Mod autocomplete failed: " + t);
        }
        return builder.buildFuture();
    }

    /** Tab auto-complete for item IDs (prioritizes startsWith matches over contains matches). */
    private static CompletableFuture<Suggestions> suggestItems(SuggestionsBuilder builder, boolean craftableOnly) {
        try {
            Searcher s = IndexManager.searcher;
            if (s == null) return builder.buildFuture();
            String rem = builder.getRemainingLowerCase().trim();
            List<String> prefix = new ArrayList<>();
            List<String> contains = new ArrayList<>();
            for (ItemEntry e : s.entries) {
                if (craftableOnly && e.craftIds.isEmpty()) continue;
                if (rem.isEmpty()) {
                    prefix.add(e.id);
                    if (prefix.size() >= 40) break;
                    continue;
                }
                String idL = e.id.toLowerCase(Locale.ROOT);
                String pathL = e.path().toLowerCase(Locale.ROOT);
                String nameL = e.name.toLowerCase(Locale.ROOT);
                if (idL.startsWith(rem) || pathL.startsWith(rem) || nameL.startsWith(rem)) {
                    if (prefix.size() < 40) prefix.add(e.id);
                } else if (idL.contains(rem) || nameL.contains(rem)) {
                    if (contains.size() < 40) contains.add(e.id);
                }
            }
            int added = 0;
            for (String id : prefix) { builder.suggest(id); if (++added >= 40) break; }
            for (String id : contains) { if (added >= 40) break; builder.suggest(id); added++; }
        } catch (Throwable t) {
            Log.warn("Item autocomplete failed: " + t);
        }
        return builder.buildFuture();
    }

    static void help() {
        String p = Config.cur.chatPrefix;
        Chat.blank();
        Chat.info("AI Chatty Help:");
        if (p.isEmpty()) {
            Chat.line("  Chat: just type any message to ask AI Chatty (or use /ask <question>)", ChatFormatting.WHITE);
        } else {
            Chat.line("  Ask: /ask <question>  or  " + p + "<question> in chat (empty prefix = all chat)", ChatFormatting.WHITE);
        }
        Chat.line("  " + (p.isEmpty() ? "!!" : p + p) + "<question>       detailed answer", ChatFormatting.GRAY);
        Chat.line("  " + p + "stuck <problem>     diagnose using inventory, quests & progress", ChatFormatting.GRAY);
        Chat.line("  " + p + "goal: <goal>        remember what you're building", ChatFormatting.GRAY);
        Chat.line("  " + p + "web: <question>     force a web search", ChatFormatting.GRAY);
        Chat.blank();
        Chat.line("  Alt+G                    What is this? (held item, block, or hovered slot)", ChatFormatting.GRAY);
        Chat.line("  Alt+C                    Copy item ID (hovered inventory/JEI slot, held item, or block)", ChatFormatting.GRAY);
        Chat.line("  Alt+O                    Open Goals GUI (or /aichatty goal gui)", ChatFormatting.GRAY);
        Chat.line("  Alt+L                    Open Shopping Lists GUI (or /aichatty list gui)", ChatFormatting.GRAY);
        Chat.line("  Alt+H                    Open AI Chat History GUI (or /aichatty history)", ChatFormatting.GRAY);
        Chat.line("  /aichatty mod <name>     beginner guide for a mod (with tab autocomplete)", ChatFormatting.GRAY);
        Chat.line("  /aichatty craft <item>   one-click craft from your inventory", ChatFormatting.GRAY);
        Chat.line("  /aichatty uses <item>    see what recipes use an item", ChatFormatting.GRAY);
        Chat.line("  /aichatty list [gui|add|remove|hud|clear]  HUD shopping lists", ChatFormatting.GRAY);
        Chat.line("  /aichatty cost | cancel | goal | status | find | jei | index [stop] | reload | clear", ChatFormatting.GRAY);
        Chat.blank();
    }

    static void reload() {
        Config c = Config.load();
        LlmClient.resetMode();
        Chat.ok("Config reloaded. Model: " + c.model + ", mode: " + c.apiMode + ", key: " + c.maskedKey()
                + ", web search: " + c.webSearchMode + ", embeddings: " + c.embedModel);
        for (String p : c.problems) Chat.warn("Config: " + p);
    }

    static void cost() {
        for (String line : Usage.report(Config.cur).split("\n")) Chat.info(line.trim());
    }

    // ---------- goals ----------

    static void addGoal(String text) {
        String t = text.trim();
        if (!Goals.add(t)) {
            Chat.warn("Could not add goal (empty or limit of " + Goals.MAX_GOALS + " reached).");
            return;
        }
        LlmClient.remember("My goal is: " + t, "Noted! I will keep your goal in mind: " + t);
        Chat.ok("Goal saved permanently: " + t + "  (Press Alt+O to view, check off, or toggle HUD)");
    }

    static void showGoals() {
        var g = Goals.entries();
        if (g.isEmpty()) {
            Chat.info("No goals set. Press Alt+O for the Goals GUI, use /aichatty goal <text>, or type goal: <text> in chat.");
            return;
        }
        Chat.blank();
        Chat.info("Your goals (HUD: " + (Goals.isHudVisible() ? "visible" : "hidden") + " — press Alt+O to manage):");
        for (int i = 0; i < g.size(); i++) {
            Goals.Entry e = g.get(i);
            Chat.line("  " + (e.done() ? "[\u2713] " : "[ ] ") + (i + 1) + ". " + e.text(),
                    e.done() ? ChatFormatting.GREEN : ChatFormatting.WHITE);
        }
        Chat.blank();
    }

    // ---------- shopping list ----------

    private static ItemEntry resolve(String text, Searcher s) {
        ItemEntry e = s.get(text.trim());
        if (e != null) return e;
        var r = s.search(text.trim(), 1);
        return r.hits.isEmpty() ? null : r.hits.get(0);
    }

    static void listAdd(String raw) {
        Searcher s = IndexManager.searcher;
        if (s == null) { Chat.warn("The item index isn't built yet."); return; }
        Matcher m = TRAILING_COUNT.matcher(raw.trim());
        String name = raw.trim();
        int count = 1;
        if (m.matches() && m.group(2) != null && !s.idx.containsKey(raw.trim())) {
            name = m.group(1);
            count = Math.max(1, Integer.parseInt(m.group(2)));
        }
        ItemEntry e = resolve(name, s);
        if (e == null) { Chat.warn("No item matches '" + name + "'."); return; }
        String msg = Hud.addFor(e, count);
        LlmClient.remember("Add " + count + "x " + e.name + " (" + e.id + ") to my shopping list", msg);
        Chat.info(msg);
    }

    static void showList() {
        if (Hud.LISTS.isEmpty()) {
            Chat.info("Your shopping list is empty. Click [+List] next to an item, or use /aichatty list add <item> [count].");
            return;
        }
        Hud.recount();
        Chat.blank();
        Chat.info("Shopping lists (press Alt+L for GUI):");
        int idx = 1;
        for (Hud.ShoppingList list : Hud.LISTS) {
            Chat.line("  #" + (idx++) + " " + list.displayTitle() + ":", ChatFormatting.GOLD);
            for (Hud.Need n : list.needs) {
                Chat.line("    " + (n.have >= n.need ? "[\u2713] " : "[ ] ") + n.label + "  " + n.have + "/" + n.need,
                        n.have >= n.need ? ChatFormatting.GREEN : ChatFormatting.WHITE);
            }
        }
        Chat.blank();
    }

    static void uses(String raw) {
        String t = raw.trim();
        if (JeiGate.loaded()) {
            JeiGate.show(t, true);
            return;
        }
        Searcher s = IndexManager.searcher;
        if (s == null) { Chat.warn("Item index isn't ready yet."); return; }
        ItemEntry e = s.get(t);
        if (e == null) e = s.findByName(t);
        if (e == null) {
            var hits = s.search(t, 1).hits;
            if (!hits.isEmpty()) e = hits.get(0);
        }
        if (e != null) Chat.itemUsesCard(e);
        else Chat.warn("Unknown item: " + t);
    }

    static void jei(String raw) {
        String t = raw.trim();
        boolean uses = t.endsWith(" uses");
        if (uses) t = t.substring(0, t.length() - 5).trim();
        if (JeiGate.loaded()) {
            JeiGate.show(t, uses);
            return;
        }
        Searcher s = IndexManager.searcher;
        if (s == null) { Chat.warn("Item index isn't ready yet."); return; }
        ItemEntry e = s.get(t);
        if (e == null) e = s.findByName(t);
        if (e == null) {
            var hits = s.search(t, 1).hits;
            if (!hits.isEmpty()) e = hits.get(0);
        }
        if (e != null) Chat.itemCard(e);
        else Chat.warn("Unknown item: " + t);
    }

    // ---------- questions ----------

    static void ask(String q) {
        try {
            q = q.trim();
            boolean detailed = false;
            String prefix = Config.cur.chatPrefix;
            if (!prefix.isEmpty() && q.startsWith(prefix)) {
                detailed = true;
                q = q.substring(prefix.length()).trim();
            } else if (q.startsWith("!!")) {
                detailed = true;
                q = q.substring(2).trim();
            } else if (q.regionMatches(true, 0, "detail:", 0, 7)) {
                detailed = true;
                q = q.substring(7).trim();
            }

            Matcher g = GOAL.matcher(q);
            if (g.matches()) { addGoal(g.group(1)); return; }

            boolean stuck = false;
            Matcher sm = STUCK.matcher(q);
            if (sm.find()) {
                stuck = true;
                q = q.substring(sm.end()).trim();
                if (q.isEmpty()) q = "I'm stuck. What should I do next?";
            }
            if (q.isEmpty()) { help(); return; }

            Chat.echoQuestion((detailed ? "[detailed] " : "") + (stuck ? "[stuck] " : "") + q);
            Searcher s = IndexManager.searcher;
            if (s == null) {
                if (IndexManager.state == IndexManager.State.DUMPING) {
                    Chat.warn("Still scanning the game's items. Ask again in a few seconds.");
                } else {
                    Chat.warn("The item index isn't built yet. Starting it now; ask again when you see 'Scan complete'.");
                    IndexManager.start(false);
                }
                return;
            }
            String ctx = null;
            if (stuck) {
                try { ctx = PlayerContext.snapshot(); } catch (Throwable t) { Log.error("Could not read player state", t); }
                if (ctx == null) Chat.warn("Couldn't read your inventory, answering without it.");
            }
            final String question = q;
            final LlmClient.Options opts = new LlmClient.Options(detailed, ctx);
            Chat.line("Thinking...", ChatFormatting.DARK_GRAY);
            ASK_POOL.submit(() -> run(question, opts));
        } catch (Throwable t) {
            Log.error("ask() failed", t);
            Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, t.toString(), t));
        }
    }

    private static void run(String q, LlmClient.Options opts) {
        try {
            Searcher s = IndexManager.searcher;
            if (s == null) throw new ItemSageException(ItemSageException.Kind.INDEX_NOT_READY, "");
            Config c = Config.cur;
            if (c.llmEnabled) {
                Chat.Stream out = new Chat.Stream(s);
                try {
                    LlmClient.Answer a = LlmClient.ask(q, s, out, opts);
                    out.finish();
                    if (out.printed == 0) { out.delta(a.text()); out.finish(); }
                    return;
                } catch (ItemSageException e) {
                    out.finish();
                    Log.warn("LLM failed: " + e.getMessage());
                    Chat.error(e);
                    Chat.info("Showing plain search results instead:");
                }
            }
            Chat.results(s.search(q, c.topK));
        } catch (ItemSageException e) {
            Chat.error(e);
        } catch (Throwable t) {
            Log.error("Question failed: " + q, t);
            Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, t.toString(), t));
        }
    }

    static void find(String text) {
        Searcher s = IndexManager.searcher;
        if (s == null) { Chat.warn("The item index isn't built yet."); return; }
        ASK_POOL.submit(() -> {
            try { Chat.results(s.search(text, Config.cur.topK + 4)); }
            catch (Throwable t) { Log.error("find failed", t); Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, t.toString(), t)); }
        });
    }

    static void status() {
        Config c = Config.cur;
        Chat.blank();
        Chat.info("--- AI Chatty status ---");
        Chat.line("Index: " + IndexManager.status(), IndexManager.degraded == null ? ChatFormatting.GREEN : ChatFormatting.YELLOW);
        Searcher s = IndexManager.searcher;
        if (s != null) Chat.line("  " + s.entries.size() + " items, " + s.recipeCount + " recipes read", ChatFormatting.GRAY);
        Chat.line("AI: " + (c.llmEnabled ? c.model : "disabled (plain search)") + ", key " + c.maskedKey()
                + ", web search " + (LlmClient.webMode < 2 ? c.webSearchMode : "off (unsupported by model)")
                + ", memory " + LlmClient.memorySize() + " msgs, goals " + Goals.all().size(), ChatFormatting.GRAY);
        Chat.line("Chat prefix: " + (c.chatPrefix.isEmpty() ? "(none - all chat messages go to AI Chatty)" : c.chatPrefix), ChatFormatting.GRAY);
        Chat.line("JEI: " + (JeiGate.loaded() ? "found (clicking item IDs opens recipes)" : "not installed"), ChatFormatting.GRAY);
        for (String p : c.problems) Chat.warn("Config: " + p);
        Chat.blank();
        // network checks must not run on the game thread
        ASK_POOL.submit(() -> {
            try {
                OllamaClient.ping();
                Chat.line("Ollama: OK (" + c.embedModel + " installed)", ChatFormatting.GREEN);
            } catch (ItemSageException e) {
                Chat.error(e);
            } catch (Throwable t) {
                Log.error("status check failed", t);
            }
        });
    }
}
