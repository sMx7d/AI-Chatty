package com.itemsage;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** "What is this?" (key), hover summaries in inventories, and mod beginner guides. */
final class Explain {
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();

    private static final String BASE = "You are AI Chatty inside a modded Minecraft 1.21.1 (NeoForge) game. "
            + "Use ONLY the supplied data plus well-known facts about the mod; if you are unsure, say so instead of guessing. "
            + "NEVER include any URLs, web links, markdown links, or website citations. ";

    static final String SYS_LONG = BASE + "Explain the given item to a player in 4 to 7 short, clearly spaced lines (put a blank line between paragraphs/sections). "
            + "Plain light markdown: start with **what it is** (and the mod), then what it does, then how it is crafted and what it is used for (use the supplied recipe data). "
            + "No tables, no emojis, no preamble.";

    static final String SYS_SHORT = BASE + "Reply with exactly ONE line of at most 110 characters saying what this item is and what it is for. "
            + "No markdown, no quotes, no preamble.";

    static final String SYS_MOD = BASE + "Write a clear, well-spaced beginner guide for the given mod, based on its item list and your knowledge of it. "
            + "Format (light markdown, under 24 lines, ALWAYS put a blank line before every ## heading and between sections, no tables, no emojis, no links): "
            + "a one-line summary of what the mod adds; "
            + "'## Key items' with up to 6 bullets, each **Name** `id` and a few words (use ONLY IDs from the list); "
            + "'## Build first' with 2 to 4 numbered steps for getting started and early crafting; "
            + "'## Progression' with 3 to 5 short bullets from early to late game.";

    private Explain() {}

    // ---------- finding the thing the player means ----------

    static ItemStack target(Minecraft mc) {
        if (mc.player == null) return ItemStack.EMPTY;
        ItemStack h = mc.player.getMainHandItem();
        if (!h.isEmpty()) return h;
        h = mc.player.getOffhandItem();
        if (!h.isEmpty()) return h;
        if (mc.level != null && mc.hitResult instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            return new ItemStack(mc.level.getBlockState(bhr.getBlockPos()).getBlock());
        }
        return ItemStack.EMPTY;
    }

    private static ItemEntry entryFor(ItemStack st) {
        Searcher s = IndexManager.searcher;
        if (s == null) {
            Chat.warn("The item index isn't built yet (" + IndexManager.status() + ").");
            return null;
        }
        ItemEntry e = s.get(BuiltInRegistries.ITEM.getKey(st.getItem()).toString());
        if (e == null) Chat.warn("I don't have '" + BuiltInRegistries.ITEM.getKey(st.getItem()) + "' in the index. Try /aichatty index.");
        return e;
    }

    private static boolean aiReady() {
        Config c = Config.cur;
        return c.llmEnabled && !c.apiKey.isBlank();
    }

    // ---------- key in the world: held item or targeted block ----------

    static void whatIsThis() {
        Minecraft mc = Minecraft.getInstance();
        ItemStack st = target(mc);
        if (st.isEmpty()) {
            Chat.warn("Hold an item or look at a block, then press the key again.");
            return;
        }
        ItemEntry e = entryFor(st);
        if (e == null) return;
        Chat.itemCard(e);
        String memPrompt = "What is this item: " + e.name + " (`" + e.id + "`, mod: " + e.mod + ")?";
        Searcher s = IndexManager.searcher;
        if (!aiReady()) {
            LlmClient.remember(memPrompt, e.name + " (" + e.id + ", " + e.mod + "): " + localLine(e));
            Chat.info("(Add an API key in Mods -> AI Chatty -> Config for an AI explanation.)");
            Chat.blank();
            return;
        }
        AskHandler.submitQuick(() -> {
            Chat.Stream out = new Chat.Stream(s);
            try {
                String key = AiCache.key("long", e.id);
                String cached = AiCache.get(key);
                if (cached != null) {
                    out.delta(cached);
                    out.finish();
                    LlmClient.remember(memPrompt, cached);
                    return;
                }
                LlmClient.Answer a = LlmClient.oneShot(SYS_LONG, e.toJson(true).toString(), 500, false, out::delta);
                out.finish();
                AiCache.put(key, a.text());
                LlmClient.remember(memPrompt, a.text());
            } catch (ItemSageException ex) {
                out.finish();
                Log.warn("Explain failed: " + ex.getMessage());
                Chat.error(ex);
            } catch (Throwable t) {
                Log.error("Explain crashed", t);
                Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, t.toString(), t));
            }
        });
    }

    // ---------- key over a slot in an inventory screen ----------

    static void hover(ItemStack st) {
        Searcher s = IndexManager.searcher;
        if (s == null) {
            Hud.toast("Item index isn't ready yet (" + IndexManager.status() + ").", 4000);
            return;
        }
        String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
        ItemEntry e = s.get(id);
        if (e == null) {
            Hud.toast(st.getHoverName().getString() + " (" + id + ") — run /aichatty index", 5000);
            return;
        }
        String head = e.name + " (" + e.mod + ")";
        String memPrompt = "What is this hovered item: " + e.name + " (`" + e.id + "`, mod: " + e.mod + ")?";
        String key = AiCache.key("short", e.id);
        String cached = aiReady() ? AiCache.get(key) : null;
        if (cached != null) {
            Hud.toast(head + ": " + cached, 9000);
            LlmClient.remember(memPrompt, cached);
            return;
        }
        if (!aiReady()) {
            String local = localLine(e);
            Hud.toast(head + ": " + local, 9000);
            LlmClient.remember(memPrompt, local);
            return;
        }
        Hud.toast(head + "  (asking AI...)", 9000);
        if (!IN_FLIGHT.add(e.id)) return;
        AskHandler.submitQuick(() -> {
            try {
                String line = LlmClient.oneShot(SYS_SHORT, e.toJson(true).toString(), 120, false, d -> { }).text()
                        .replace('\n', ' ').trim();
                AiCache.put(key, line);
                LlmClient.remember(memPrompt, line);
                Hud.toast(head + ": " + line, 9000);
            } catch (ItemSageException ex) {
                Hud.toast(head + ": " + localLine(e) + "  [AI error: " + ex.kind.title + "]", 9000);
                Chat.error(ex);
            } catch (Throwable t) {
                Log.error("Hover summary crashed", t);
            } finally {
                IN_FLIGHT.remove(e.id);
            }
        });
    }

    /** What we can say with no AI at all. */
    static String localLine(ItemEntry e) {
        if (!e.tooltip.isEmpty()) return ItemEntry.cut(e.tooltip, 110);
        if (!e.madeFrom.isEmpty()) return "made from " + ItemEntry.cut(e.madeFrom.get(0), 90);
        return e.id;
    }

    // ---------- /itemsage mod <name> ----------

    /** Mod ids whose id or display name matches the text (exact matches first). */
    static List<String> findMods(Searcher s, String query) {
        String q = Searcher.norm(query);
        Map<String, String> modName = new LinkedHashMap<>();
        for (ItemEntry e : s.entries) modName.putIfAbsent(e.modId, e.mod);
        List<String> exact = new ArrayList<>(), partial = new ArrayList<>();
        for (Map.Entry<String, String> m : modName.entrySet()) {
            String id = Searcher.norm(m.getKey().replace('_', ' ')), nm = Searcher.norm(m.getValue());
            if (id.equals(q) || nm.equals(q)) exact.add(m.getKey());
            else if (!q.isEmpty() && (id.contains(q) || nm.contains(q))) partial.add(m.getKey());
        }
        exact.addAll(partial);
        return exact;
    }

    /** The most "central" items of a mod: the ones used in or made by the most recipes. */
    static List<ItemEntry> keyItems(Searcher s, String modId, int max) {
        List<ItemEntry> list = new ArrayList<>();
        for (ItemEntry e : s.entries) if (e.modId.equals(modId)) list.add(e);
        list.sort((a, b) -> (b.usedInCount + b.madeFromCount) - (a.usedInCount + a.madeFromCount));
        return new ArrayList<>(list.subList(0, Math.min(max, list.size())));
    }

    static void modOverview(String arg) {
        Searcher s = IndexManager.searcher;
        if (s == null) {
            Chat.warn("The item index isn't built yet (" + IndexManager.status() + ").");
            return;
        }
        String q = arg.trim();
        boolean refresh = q.toLowerCase(Locale.ROOT).endsWith(" refresh");
        if (refresh) q = q.substring(0, q.length() - 8).trim();
        if (q.isEmpty()) {
            Chat.warn("Usage: /aichatty mod <mod name or id>   (add 'refresh' to regenerate)");
            return;
        }
        if (!aiReady()) {
            Chat.error(new ItemSageException(ItemSageException.Kind.API_KEY_MISSING, ""));
            return;
        }
        List<String> found = findMods(s, q);
        if (found.isEmpty()) {
            Chat.warn("No mod matches '" + q + "'. Try part of its name or its mod id.");
            return;
        }
        if (found.size() > 1 && !Searcher.norm(q).equals(Searcher.norm(found.get(0).replace('_', ' ')))
                && !Searcher.norm(q).equals(Searcher.norm(modDisplay(s, found.get(0))))) {
            Chat.info("Several mods match. Click one:");
            for (int i = 0; i < Math.min(6, found.size()); i++) Chat.modChoice(modDisplay(s, found.get(i)), found.get(i));
            return;
        }
        final String modId = found.get(0);
        final String modName = modDisplay(s, modId);
        final boolean force = refresh;
        List<ItemEntry> mine = new ArrayList<>();
        for (ItemEntry e : s.entries) if (e.modId.equals(modId)) mine.add(e);
        final int total = mine.size();
        final List<ItemEntry> key = keyItems(s, modId, 30);
        final String memPrompt = "Give me a beginner mod guide for " + modName + " (" + modId + ").";
        Chat.info("Writing a guide for " + modName + " (" + total + " items)...");
        AskHandler.submitQuick(() -> {
            Chat.Stream out = new Chat.Stream(s);
            try {
                String ck = AiCache.key("mod", modId + ":" + total);
                String cached = force ? null : AiCache.get(ck);
                if (cached != null) {
                    out.delta(cached);
                    out.finish();
                    LlmClient.remember(memPrompt, cached);
                    return;
                }
                StringBuilder sb = new StringBuilder("Mod: ").append(modName).append(" (namespace ").append(modId).append("), ")
                        .append(total).append(" items in this modpack.\nMost central items (id | name | info | how crafted):\n");
                for (ItemEntry e : key) {
                    sb.append(e.id).append(" | ").append(e.name).append(" | ").append(ItemEntry.cut(e.tooltip, 70)).append(" | ")
                            .append(e.madeFrom.isEmpty() ? "-" : ItemEntry.cut(e.madeFrom.get(0), 70)).append('\n');
                }
                LlmClient.Answer a = LlmClient.oneShot(SYS_MOD, sb.toString(), 900, true, out::delta);
                out.finish();
                AiCache.put(ck, a.text());
                LlmClient.remember(memPrompt, a.text());
            } catch (ItemSageException ex) {
                out.finish();
                Log.warn("Mod guide failed: " + ex.getMessage());
                Chat.error(ex);
            } catch (Throwable t) {
                Log.error("Mod guide crashed", t);
                Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, t.toString(), t));
            }
        });
    }

    private static String modDisplay(Searcher s, String modId) {
        for (ItemEntry e : s.entries) if (e.modId.equals(modId)) return e.mod;
        return modId;
    }
}
