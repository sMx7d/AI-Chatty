package com.itemsage;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Snapshot of the player's situation for "I'm stuck" mode. Main thread only. */
final class PlayerContext {
    private PlayerContext() {}

    static String snapshot() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        ClientLevel lvl = mc.level;
        if (p == null || lvl == null) return null;
        Searcher s = IndexManager.searcher;
        JsonObject o = new JsonObject();
        o.addProperty("dimension", lvl.dimension().location().toString());
        try {
            o.addProperty("biome", lvl.getBiome(p.blockPosition()).unwrapKey().map(k -> k.location().toString()).orElse("unknown"));
        } catch (Throwable t) {
            // biome is optional
        }
        o.addProperty("xp_level", p.experienceLevel);

        ItemStack hand = p.getMainHandItem();
        if (!hand.isEmpty()) o.addProperty("holding", label(hand, s));

        Inventory inv = p.getInventory();
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> names = new HashMap<>();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            ItemStack st = inv.getItem(i);
            if (st.isEmpty()) continue;
            String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
            counts.merge(id, st.getCount(), Integer::sum);
            names.putIfAbsent(id, label(st, s));
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        JsonArray invArr = new JsonArray();
        for (int i = 0; i < Math.min(60, sorted.size()); i++) {
            invArr.add(names.get(sorted.get(i).getKey()) + " x" + sorted.get(i).getValue());
        }
        o.add("inventory", invArr);

        // Include currently open chest/machine container if any
        if (mc.screen instanceof AbstractContainerScreen<?> acs) {
            try {
                JsonObject cont = new JsonObject();
                cont.addProperty("title", acs.getTitle().getString());
                Map<String, Integer> cCounts = new LinkedHashMap<>();
                Map<String, String> cNames = new HashMap<>();
                for (Slot slot : acs.getMenu().slots) {
                    if (slot.container == inv || !slot.hasItem()) continue;
                    ItemStack st = slot.getItem();
                    String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
                    cCounts.merge(id, st.getCount(), Integer::sum);
                    cNames.putIfAbsent(id, label(st, s));
                }
                JsonArray cArr = new JsonArray();
                int added = 0;
                for (Map.Entry<String, Integer> en : cCounts.entrySet()) {
                    if (added++ >= 40) break;
                    cArr.add(cNames.get(en.getKey()) + " x" + en.getValue());
                }
                cont.add("items", cArr);
                o.add("open_container", cont);
            } catch (Throwable t) {
                Log.warn("Could not read open container: " + t);
            }
        }

        try {
            Map<String, Integer> ns = new HashMap<>();
            for (RecipeCollection rc : p.getRecipeBook().getCollections()) {
                for (RecipeHolder<?> h : rc.getRecipes()) ns.merge(h.id().getNamespace(), 1, Integer::sum);
            }
            List<Map.Entry<String, Integer>> nl = new ArrayList<>(ns.entrySet());
            nl.sort((a, b) -> b.getValue() - a.getValue());
            JsonObject unlocked = new JsonObject();
            for (int i = 0; i < Math.min(15, nl.size()); i++) unlocked.addProperty(nl.get(i).getKey(), nl.get(i).getValue());
            o.add("recipes_unlocked_per_mod_top15", unlocked);
        } catch (Throwable t) {
            Log.warn("Could not read recipe book: " + t);
        }

        List<String> goals = Goals.all();
        if (!goals.isEmpty()) {
            JsonArray gArr = new JsonArray();
            for (String g : goals) gArr.add(g);
            o.add("goals", gArr);
        }
        String shop = Hud.shoppingListNote();
        if (!shop.isEmpty()) o.addProperty("shopping_list", shop);

        try {
            o.add("quests_summary", GameData.quickQuestSummary());
        } catch (Throwable t) {
            Log.warn("Could not read quests summary: " + t);
        }
        return o.toString();
    }

    private static String label(ItemStack st, Searcher s) {
        String id = BuiltInRegistries.ITEM.getKey(st.getItem()).toString();
        ItemEntry e = s == null ? null : s.get(id);
        return (e != null ? e.name : st.getHoverName().getString()) + " (" + id + ")";
    }
}
