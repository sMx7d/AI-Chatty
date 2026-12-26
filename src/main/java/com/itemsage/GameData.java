package com.itemsage;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.network.chat.Component;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Live game introspection for AI tools:
 * - Keybindings / controls (vanilla + all mods)
 * - Quests (FTB Quests via safe reflection when installed) & Advancements (vanilla + mods)
 */
final class GameData {
    private GameData() {}

    /** Runs a read-only supplier safely on the Minecraft client thread with a timeout. */
    static <T> T onMainThread(Supplier<T> task, T fallback) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return fallback;
            if (mc.isSameThread()) return task.get();
            CompletableFuture<T> fut = new CompletableFuture<>();
            mc.execute(() -> {
                try { fut.complete(task.get()); }
                catch (Throwable t) { fut.completeExceptionally(t); }
            });
            return fut.get(3, TimeUnit.SECONDS);
        } catch (Throwable t) {
            Log.warn("GameData main-thread read failed: " + t);
            return fallback;
        }
    }

    // ---------- Keybindings ----------

    static JsonObject searchKeybinds(String query, int limit) {
        int lim = Math.max(1, Math.min(40, limit));
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        return onMainThread(() -> readKeybinds(q, lim), errJson("Could not read keybindings."));
    }

    private static JsonObject readKeybinds(String q, int limit) {
        Minecraft mc = Minecraft.getInstance();
        JsonObject out = new JsonObject();
        if (mc.options == null || mc.options.keyMappings == null) {
            out.addProperty("error", "Game options not loaded.");
            return out;
        }
        String[] words = q.isEmpty() ? new String[0] : q.split("\\s+");
        record Hit(int score, String action, String category, String key, String rawId) {}
        List<Hit> hits = new ArrayList<>();

        for (KeyMapping km : mc.options.keyMappings) {
            String rawId = km.getName();
            String action = I18n.get(rawId);
            String category = I18n.get(km.getCategory());
            String key = km.isUnbound() ? "Unbound" : km.getTranslatedKeyMessage().getString();
            String hay = (action + " " + category + " " + key + " " + rawId).toLowerCase(Locale.ROOT);

            int score = 0;
            if (words.length == 0) {
                // When no query, prioritize modded / non-vanilla categories and bound keys
                boolean vanillaCat = km.getCategory().startsWith("key.categories.");
                score = (vanillaCat ? 1 : 10) + (km.isUnbound() ? 0 : 2);
            } else {
                if (action.toLowerCase(Locale.ROOT).equals(q) || key.toLowerCase(Locale.ROOT).equals(q)) score += 100;
                else if (action.toLowerCase(Locale.ROOT).contains(q)) score += 50;
                else if (category.toLowerCase(Locale.ROOT).contains(q)) score += 35;
                else if (key.toLowerCase(Locale.ROOT).contains(q)) score += 30;
                int matched = 0;
                for (String w : words) {
                    if (!w.isEmpty() && hay.contains(w)) matched++;
                }
                if (matched == 0 && score == 0) continue;
                score += matched * 15;
                if (!km.isUnbound()) score += 2;
            }
            hits.add(new Hit(score, action, category, key, rawId));
        }

        hits.sort(Comparator.comparingInt((Hit h) -> h.score).reversed().thenComparing(h -> h.action));
        JsonArray arr = new JsonArray();
        for (int i = 0; i < Math.min(limit, hits.size()); i++) {
            Hit h = hits.get(i);
            JsonObject o = new JsonObject();
            o.addProperty("action", h.action);
            o.addProperty("category", h.category);
            o.addProperty("key", h.key);
            arr.add(o);
        }
        out.addProperty("total_matches", hits.size());
        out.add("keybinds", arr);
        return out;
    }

    // ---------- Quests (FTB Quests + Advancements) ----------

    static JsonObject searchQuests(String query, String filter, int limit) {
        int lim = Math.max(1, Math.min(25, limit));
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        String f = filter == null || filter.isBlank() ? "all" : filter.trim().toLowerCase(Locale.ROOT);
        return onMainThread(() -> readQuestsAndAdvancements(q, f, lim), errJson("Could not read quests."));
    }

    /** Compact summary for PlayerContext (must be called on main thread). */
    static JsonObject quickQuestSummary() {
        return readQuestsAndAdvancements("", "active", 10);
    }

    private static JsonObject readQuestsAndAdvancements(String q, String filter, int limit) {
        JsonObject root = new JsonObject();
        JsonObject ftb = readFtbQuests(q, filter, limit);
        if (ftb != null) root.add("ftb_quests", ftb);
        JsonObject adv = readAdvancements(q, filter, Math.min(limit, ftb != null ? 8 : limit));
        if (adv != null) root.add("advancements", adv);
        if (ftb == null && adv == null) {
            root.addProperty("note", "No quests or advancements available (join a world first).");
        }
        return root;
    }

    // --- FTB Quests via reflection (optional mod, zero compile dependency) ---

    private static JsonObject readFtbQuests(String q, String filter, int limit) {
        try {
            Class<?> cqfClass = Class.forName("dev.ftb.mods.ftbquests.client.ClientQuestFile");
            Object file = getStaticFieldOrMethod(cqfClass, "INSTANCE", "getInstance");
            if (file == null) return null;

            Object teamData = getFieldOrMethod(file, "selfTeamData", "getSelfTeamData");
            Collection<?> chapters = asCollection(invokeAny(file, "getAllChapters"));
            if (chapters == null) return null;

            String[] words = q.isEmpty() ? new String[0] : q.split("\\s+");
            JsonArray chapterArr = new JsonArray();
            record QHit(int score, JsonObject json) {}
            List<QHit> hits = new ArrayList<>();

            for (Object ch : chapters) {
                if (ch == null) continue;
                String chTitle = textOf(invokeAny(ch, "getTitle"));
                Collection<?> quests = asCollection(invokeAny(ch, "getQuests"));
                if (quests == null) continue;

                int total = 0, done = 0, avail = 0;
                for (Object quest : quests) {
                    if (quest == null) continue;
                    total++;
                    String status = ftbQuestStatus(teamData, quest);
                    if ("completed".equals(status)) done++;
                    else if ("available".equals(status) || "in_progress".equals(status)) avail++;

                    if ("chapters".equals(filter)) continue;
                    if ("active".equals(filter) && !("available".equals(status) || "in_progress".equals(status))) continue;
                    if ("completed".equals(filter) && !"completed".equals(status)) continue;

                    String title = textOf(invokeAny(quest, "getTitle"));
                    String subtitle = textOf(invokeAny(quest, "getSubtitle", "getRawSubtitle"));
                    List<String> descLines = stringList(invokeAny(quest, "getRawDescription"));
                    String desc = ItemEntry.cut(String.join(" ", descLines), 200);

                    List<String> taskNames = new ArrayList<>();
                    Collection<?> tasks = asCollection(invokeAny(quest, "getTasksAsList", "getTasks"));
                    if (tasks != null) {
                        for (Object t : tasks) {
                            if (t == null) continue;
                            String tn = textOf(invokeAny(t, "getTitle"));
                            if (!tn.isEmpty()) {
                                boolean tDone = teamData != null && boolInvoke(teamData, "isCompleted", t);
                                taskNames.add((tDone ? "[x] " : "[ ] ") + tn);
                            }
                        }
                    }

                    List<String> rewardNames = new ArrayList<>();
                    Collection<?> rewards = asCollection(invokeAny(quest, "getRewards"));
                    if (rewards != null) {
                        for (Object r : rewards) {
                            if (r == null) continue;
                            String rn = textOf(invokeAny(r, "getTitle"));
                            if (!rn.isEmpty()) rewardNames.add(rn);
                        }
                    }

                    String hay = (chTitle + " " + title + " " + subtitle + " " + desc + " " + String.join(" ", taskNames)).toLowerCase(Locale.ROOT);
                    int score = scoreMatch(q, words, title, chTitle, hay, status);
                    if (words.length > 0 && score <= 0) continue;

                    JsonObject qo = new JsonObject();
                    qo.addProperty("chapter", chTitle);
                    qo.addProperty("title", title);
                    qo.addProperty("status", status);
                    if (!subtitle.isEmpty()) qo.addProperty("subtitle", ItemEntry.cut(subtitle, 100));
                    if (!desc.isEmpty()) qo.addProperty("description", desc);
                    if (!taskNames.isEmpty()) {
                        JsonArray ta = new JsonArray();
                        for (int i = 0; i < Math.min(6, taskNames.size()); i++) ta.add(taskNames.get(i));
                        qo.add("tasks", ta);
                    }
                    if (!rewardNames.isEmpty()) {
                        JsonArray ra = new JsonArray();
                        for (int i = 0; i < Math.min(4, rewardNames.size()); i++) ra.add(rewardNames.get(i));
                        qo.add("rewards", ra);
                    }
                    hits.add(new QHit(score, qo));
                }

                JsonObject co = new JsonObject();
                co.addProperty("name", chTitle);
                co.addProperty("completed", done);
                co.addProperty("available", avail);
                co.addProperty("total", total);
                chapterArr.add(co);
            }

            JsonObject out = new JsonObject();
            out.addProperty("installed", true);
            out.add("chapters", chapterArr);
            if (!"chapters".equals(filter)) {
                hits.sort(Comparator.comparingInt((QHit h) -> h.score).reversed());
                JsonArray qArr = new JsonArray();
                for (int i = 0; i < Math.min(limit, hits.size()); i++) qArr.add(hits.get(i).json);
                out.addProperty("matching_quests", hits.size());
                out.add("quests", qArr);
            }
            return out;
        } catch (ClassNotFoundException e) {
            return null; // FTB Quests not installed
        } catch (Throwable t) {
            Log.warn("FTB Quests read failed: " + t);
            return null;
        }
    }

    private static String ftbQuestStatus(Object teamData, Object quest) {
        if (teamData == null) return "unknown";
        if (boolInvoke(teamData, "isCompleted", quest)) return "completed";
        if (boolInvoke(teamData, "isStarted", quest)) return "in_progress";
        if (boolInvoke(teamData, "canStartTasks", quest)) return "available";
        return "locked";
    }

    // --- Vanilla & Mod Advancements ---

    private static JsonObject readAdvancements(String q, String filter, int limit) {
        Minecraft mc = Minecraft.getInstance();
        ClientPacketListener conn = mc.getConnection();
        if (conn == null) return null;
        ClientAdvancements ca = conn.getAdvancements();
        if (ca == null) return null;

        Map<?, ?> progressMap = findProgressMap(ca);
        String[] words = q.isEmpty() ? new String[0] : q.split("\\s+");

        record AHit(int score, JsonObject json) {}
        List<AHit> hits = new ArrayList<>();
        int total = 0, completed = 0;

        for (AdvancementNode node : ca.getTree().nodes()) {
            AdvancementHolder holder = node.holder();
            Optional<DisplayInfo> dispOpt = holder.value().display();
            if (dispOpt.isEmpty()) continue;
            DisplayInfo disp = dispOpt.get();
            total++;

            String status = "not_started";
            String progText = "";
            if (progressMap != null) {
                Object raw = progressMap.get(holder);
                if (raw instanceof AdvancementProgress ap) {
                    if (ap.isDone()) { status = "completed"; completed++; }
                    else if (ap.hasProgress()) status = "in_progress";
                    Component pt = ap.getProgressText();
                    if (pt != null) progText = pt.getString();
                }
            }

            if ("chapters".equals(filter)) continue;
            if ("active".equals(filter) && "completed".equals(status)) continue;
            if ("completed".equals(filter) && !"completed".equals(status)) continue;

            String id = holder.id().toString();
            String title = disp.getTitle().getString();
            String desc = disp.getDescription().getString();
            String hay = (id + " " + title + " " + desc).toLowerCase(Locale.ROOT);
            int score = scoreMatch(q, words, title, id, hay, status);
            if (words.length > 0 && score <= 0) continue;

            JsonObject ao = new JsonObject();
            ao.addProperty("id", id);
            ao.addProperty("title", title);
            ao.addProperty("description", ItemEntry.cut(desc, 160));
            ao.addProperty("status", status);
            if (!progText.isEmpty()) ao.addProperty("progress", progText);
            hits.add(new AHit(score, ao));
        }

        hits.sort(Comparator.comparingInt((AHit h) -> h.score).reversed());
        JsonObject out = new JsonObject();
        out.addProperty("total", total);
        out.addProperty("completed", completed);
        if (!"chapters".equals(filter)) {
            JsonArray arr = new JsonArray();
            for (int i = 0; i < Math.min(limit, hits.size()); i++) arr.add(hits.get(i).json);
            out.add("items", arr);
        }
        return out;
    }

    private static Map<?, ?> findProgressMap(ClientAdvancements ca) {
        try {
            for (Field f : ClientAdvancements.class.getDeclaredFields()) {
                if (Map.class.isAssignableFrom(f.getType())) {
                    f.setAccessible(true);
                    Object v = f.get(ca);
                    if (v instanceof Map<?, ?> m) return m;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    // ---------- scoring & reflection helpers ----------

    private static int scoreMatch(String q, String[] words, String title, String group, String hay, String status) {
        int bonus = switch (status) {
            case "in_progress" -> 6;
            case "available" -> 4;
            case "not_started" -> 2;
            case "completed" -> 1;
            default -> 0;
        };
        if (words.length == 0) return bonus;
        int score = 0;
        String tl = title.toLowerCase(Locale.ROOT);
        String gl = group.toLowerCase(Locale.ROOT);
        if (tl.equals(q)) score += 100;
        else if (tl.contains(q)) score += 50;
        else if (gl.contains(q)) score += 30;
        int matched = 0;
        for (String w : words) {
            if (!w.isEmpty() && hay.contains(w)) matched++;
        }
        if (matched == 0 && score == 0) return 0;
        return score + matched * 15 + bonus;
    }

    private static Object getStaticFieldOrMethod(Class<?> cls, String fieldName, String methodName) {
        try {
            Field f = cls.getField(fieldName);
            return f.get(null);
        } catch (Throwable ignored) {}
        try {
            Method m = cls.getMethod(methodName);
            return m.invoke(null);
        } catch (Throwable ignored) {}
        return null;
    }

    private static Object getFieldOrMethod(Object obj, String fieldName, String methodName) {
        try {
            Field f = obj.getClass().getField(fieldName);
            return f.get(obj);
        } catch (Throwable ignored) {}
        return invokeAny(obj, methodName);
    }

    private static Object invokeAny(Object obj, String... names) {
        if (obj == null) return null;
        for (String n : names) {
            try {
                Method m = obj.getClass().getMethod(n);
                return m.invoke(obj);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private static boolean boolInvoke(Object target, String methodName, Object arg) {
        if (target == null || arg == null) return false;
        try {
            for (Method m : target.getClass().getMethods()) {
                if (m.getName().equals(methodName) && m.getParameterCount() == 1
                        && m.getParameterTypes()[0].isAssignableFrom(arg.getClass())) {
                    Object res = m.invoke(target, arg);
                    return Boolean.TRUE.equals(res);
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private static Collection<?> asCollection(Object o) {
        return o instanceof Collection<?> c ? c : null;
    }

    private static String textOf(Object o) {
        if (o == null) return "";
        if (o instanceof Component c) return c.getString().trim();
        return o.toString().trim();
    }

    private static List<String> stringList(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof Collection<?> c) {
            for (Object e : c) {
                String s = textOf(e);
                if (!s.isEmpty()) out.add(s);
            }
        }
        return out;
    }

    private static JsonObject errJson(String msg) {
        JsonObject o = new JsonObject();
        o.addProperty("error", msg);
        return o;
    }
}
