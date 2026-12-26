package com.itemsage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeType;
import net.neoforged.fml.ModList;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads every item and recipe from the live game. Runs on the main thread in tiny
 * time slices (about 6 ms per tick) so the game never freezes.
 */
final class Dumper {
    private static final long SLICE_NANOS = 6_000_000L;

    private final Minecraft mc;
    private final ClientLevel level;
    private final List<Item> items = new ArrayList<>();
    private final Map<String, ItemEntry> byId = new LinkedHashMap<>();
    private final Map<String, String> modNames = new HashMap<>();
    private Iterator<RecipeHolder<?>> recipeIt;
    private int itemIdx = 0;
    private int phase = 0; // 0 = items, 1 = recipes
    int totalRecipes, recipesRead, recipesSkipped, itemFailures;

    Dumper(Minecraft mc) {
        this.mc = mc;
        this.level = mc.level;
        for (Item i : BuiltInRegistries.ITEM) {
            if (i != Items.AIR) items.add(i);
        }
        var all = level.getRecipeManager().getRecipes();
        totalRecipes = all.size();
        recipeIt = all.iterator();
    }

    int totalItems() { return items.size(); }

    /** Does a little work. Returns true when everything has been read. */
    boolean step() {
        long end = System.nanoTime() + SLICE_NANOS;
        while (System.nanoTime() < end) {
            if (phase == 0) {
                if (itemIdx >= items.size()) { phase = 1; continue; }
                addItem(items.get(itemIdx++));
            } else {
                if (!recipeIt.hasNext()) return true;
                addRecipe(recipeIt.next());
            }
        }
        return false;
    }

    String progress() {
        return phase == 0 ? "items " + itemIdx + "/" + items.size() : "recipes " + recipesRead + "/" + totalRecipes;
    }

    List<ItemEntry> entries() { return new ArrayList<>(byId.values()); }

    private void addItem(Item item) {
        ResourceLocation key = BuiltInRegistries.ITEM.getKey(item);
        ItemEntry e = new ItemEntry();
        e.id = key.toString();
        e.modId = key.getNamespace();
        e.mod = modName(e.modId);
        try {
            ItemStack s = new ItemStack(item);
            e.name = s.getHoverName().getString();
            e.tooltip = tooltip(s, e);
        } catch (Throwable t) {
            itemFailures++;
            if (e.name.isEmpty()) e.name = prettify(key.getPath());
            if (itemFailures <= 10) Log.warn("Could not read details of " + e.id + ": " + t);
        }
        try {
            BuiltInRegistries.ITEM.wrapAsHolder(item).tags()
                    .map(t -> t.location().toString()).sorted().limit(12).forEach(e.tags::add);
        } catch (Throwable t) {
            // tags are optional
        }
        byId.put(e.id, e);
    }

    private String tooltip(ItemStack s, ItemEntry e) {
        List<Component> lines = s.getTooltipLines(Item.TooltipContext.of(level), mc.player, TooltipFlag.NORMAL);
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i < lines.size(); i++) {
            String t = lines.get(i).getString().trim();
            if (t.isEmpty() || t.equals(e.mod) || t.equals(e.id)) continue;
            if (sb.length() > 0) sb.append(" | ");
            sb.append(t);
            if (sb.length() > 300) break;
        }
        return ItemEntry.cut(sb.toString(), 300);
    }

    private void addRecipe(RecipeHolder<?> holder) {
        recipesRead++;
        try {
            Recipe<?> r = holder.value();
            ItemStack out = r.getResultItem(level.registryAccess());
            if (out == null || out.isEmpty()) { recipesSkipped++; return; }
            String outId = idOf(out);
            ItemEntry outEntry = byId.get(outId);
            if (outEntry == null) { recipesSkipped++; return; }

            ResourceLocation typeKey = BuiltInRegistries.RECIPE_TYPE.getKey(r.getType());
            String type = typeKey == null ? "recipe" : (typeKey.getNamespace().equals("minecraft")
                    ? typeKey.getPath() : typeKey.toString());

            Map<String, Integer> counts = new LinkedHashMap<>();
            Set<String> usedItemIds = new LinkedHashSet<>();
            for (Ingredient ing : r.getIngredients()) {
                if (ing.isEmpty()) continue;
                ItemStack[] stacks = ing.getItems();
                if (stacks.length == 0) continue;
                String firstId = idOf(stacks[0]);
                ItemEntry fe = byId.get(firstId);
                String label = (fe != null ? fe.name : prettify(firstId)) + (stacks.length > 1 ? " (or similar)" : "");
                counts.merge(label, 1, Integer::sum);
                for (int i = 0; i < Math.min(6, stacks.length); i++) usedItemIds.add(idOf(stacks[i]));
            }
            if (counts.isEmpty()) { recipesSkipped++; return; }

            StringBuilder sb = new StringBuilder(type).append(": ");
            int shown = 0;
            for (Map.Entry<String, Integer> en : counts.entrySet()) {
                if (shown++ > 0) sb.append(" + ");
                if (en.getValue() > 1) sb.append(en.getValue()).append("x ");
                sb.append(en.getKey());
                if (shown >= 10) { sb.append(" + ..."); break; }
            }
            String desc = sb.toString();
            if (out.getCount() > 1) desc = out.getCount() + "x output, " + desc;

            if (r.getType() == RecipeType.CRAFTING && outEntry.craftIds.size() < 4) outEntry.craftIds.add(holder.id().toString());
            if (outEntry.recipeIds.size() < 3) outEntry.recipeIds.add(holder.id().toString());
            outEntry.madeFromCount++;
            if (outEntry.madeFrom.size() < 6 && !outEntry.madeFrom.contains(desc)) outEntry.madeFrom.add(desc);

            String usedDesc = outEntry.name + " (" + type + ")";
            for (String uid : usedItemIds) {
                if (uid.equals(outId)) continue;
                ItemEntry ue = byId.get(uid);
                if (ue == null) continue;
                ue.usedInCount++;
                if (ue.usedIn.size() < 8 && !ue.usedIn.contains(usedDesc)) ue.usedIn.add(usedDesc);
            }
        } catch (Throwable t) {
            recipesSkipped++;
            if (recipesSkipped <= 10) Log.warn("Skipped recipe " + holder.id() + ": " + t);
        }
    }

    private static String idOf(ItemStack s) {
        return BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
    }

    private String modName(String ns) {
        return modNames.computeIfAbsent(ns, k -> {
            try {
                return ModList.get().getModContainerById(k).map(c -> c.getModInfo().getDisplayName()).orElse(k);
            } catch (Throwable t) {
                return k;
            }
        });
    }

    static String prettify(String idOrPath) {
        String p = idOrPath.contains(":") ? idOrPath.substring(idOrPath.indexOf(':') + 1) : idOrPath;
        StringBuilder sb = new StringBuilder();
        for (String w : p.replace('/', ' ').replace('_', ' ').split(" ")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(w.substring(0, 1).toUpperCase(Locale.ROOT)).append(w.substring(1));
        }
        return sb.toString();
    }
}
