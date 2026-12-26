package com.itemsage;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.RecipeBookMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * One-click crafting for crafting-table recipes: checks your inventory, asks the server to fill the
 * crafting grid (same mechanism as the vanilla recipe book), then moves the result to your inventory.
 * Main thread only.
 */
final class CraftHelper {
    /** Set when a recipe needs a crafting table; the button on the crafting screen uses it. */
    static volatile String targetRecipeId;
    static volatile String targetName;

    private static int pendingTicks = -1;
    private static int pendingContainer, pendingSlot;
    private static String pendingName = "";

    private CraftHelper() {}

    static void clear() {
        targetRecipeId = null;
        targetName = null;
        pendingTicks = -1;
    }

    private record Plan(RecipeHolder<?> holder, Map<String, Integer> missing) {}

    static void craft(String itemId) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.gameMode == null) {
            Chat.error(new ItemSageException(ItemSageException.Kind.NO_WORLD, ""));
            return;
        }
        Searcher s = IndexManager.searcher;
        String q = itemId.trim();
        ItemEntry e = s == null ? null : s.get(q);
        if (e == null && s != null && !q.isEmpty()) {
            var hits = s.search(q, 1).hits;
            if (!hits.isEmpty()) e = hits.get(0);
        }
        if (e == null) {
            Chat.warn("I don't know an item matching '" + q + "'.");
            return;
        }
        if (e.craftIds.isEmpty()) {
            Chat.warn(e.name + " isn't made at a crafting table."
                    + (e.madeFrom.isEmpty() ? "" : " Recipe: " + e.madeFrom.get(0)));
            return;
        }
        Plan best = null;
        for (String rid : e.craftIds) {
            ResourceLocation rl = ResourceLocation.tryParse(rid);
            if (rl == null) continue;
            Optional<RecipeHolder<?>> h = mc.level.getRecipeManager().byKey(rl);
            if (h.isEmpty()) continue;
            Plan p = plan(mc.player, h.get());
            if (best == null || (p.missing().isEmpty() && !best.missing().isEmpty())) best = p;
            if (p.missing().isEmpty()) break;
        }
        if (best == null) {
            Chat.warn("The recipe for " + e.name + " isn't available in this world.");
            return;
        }
        if (!best.missing().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Integer> m : best.missing().entrySet()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(m.getValue()).append("x ").append(m.getKey());
            }
            Chat.missing("You're missing for " + e.name + ": " + sb, e);
            if (!e.madeFrom.isEmpty()) Chat.info("Recipe: " + e.madeFrom.get(0));
            LlmClient.remember("I tried to craft " + e.name + " (" + e.id + ")",
                    "Missing ingredients for " + e.name + ": " + sb + (e.madeFrom.isEmpty() ? "" : ". Recipe: " + e.madeFrom.get(0)));
            return;
        }
        AbstractContainerMenu cm = mc.player.containerMenu;
        if (cm instanceof RecipeBookMenu<?, ?> rbm && best.holder().value().canCraftInDimensions(rbm.getGridWidth(), rbm.getGridHeight())) {
            place(rbm, best.holder(), e.name);
        } else {
            targetRecipeId = best.holder().id().toString();
            targetName = e.name;
            Chat.ok("You have everything for " + e.name + ", but it needs a crafting table. Open one and click the "
                    + "\"AI Chatty\" button at the top-left of its screen.");
            LlmClient.remember("I prepared to craft " + e.name + " (" + e.id + ")",
                    "Ready to craft " + e.name + " at a crafting table using the AI Chatty craft button.");
        }
    }

    /** Called by the button on the crafting table screen. */
    static void fromScreen(AbstractContainerMenu menu) {
        Minecraft mc = Minecraft.getInstance();
        String rid = targetRecipeId;
        if (mc.level == null || mc.gameMode == null || mc.player == null || rid == null) return;
        ResourceLocation rl = ResourceLocation.tryParse(rid);
        Optional<RecipeHolder<?>> h = rl == null ? Optional.empty() : mc.level.getRecipeManager().byKey(rl);
        if (h.isEmpty()) {
            Chat.warn("That recipe is no longer available.");
            clear();
            return;
        }
        Plan p = plan(mc.player, h.get());
        if (!p.missing().isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, Integer> m : p.missing().entrySet()) {
                if (sb.length() > 0) sb.append(", ");
                sb.append(m.getValue()).append("x ").append(m.getKey());
            }
            Chat.warn("Missing ingredients for " + (targetName == null ? "item" : targetName) + ": " + sb);
            return;
        }
        if (menu instanceof RecipeBookMenu<?, ?> rbm) place(rbm, h.get(), targetName == null ? "item" : targetName);
    }

    private static void place(RecipeBookMenu<?, ?> rbm, RecipeHolder<?> holder, String name) {
        Minecraft mc = Minecraft.getInstance();
        try {
            mc.gameMode.handlePlaceRecipe(rbm.containerId, holder, false);
            pendingContainer = rbm.containerId;
            pendingSlot = rbm.getResultSlotIndex();
            pendingName = name;
            pendingTicks = 0;
            Chat.info("Crafting " + name + "...");
        } catch (Throwable t) {
            Log.error("Craft failed", t);
            Chat.error(new ItemSageException(ItemSageException.Kind.INTERNAL, "crafting failed: " + t, t));
        }
    }

    /** Waits for the server to fill the grid, then shift-clicks the result into your inventory. */
    static void onTick() {
        if (pendingTicks < 0) return;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.gameMode == null || mc.player.containerMenu.containerId != pendingContainer) {
            pendingTicks = -1;
            return;
        }
        AbstractContainerMenu m = mc.player.containerMenu;
        if (m.getSlot(pendingSlot).hasItem()) {
            mc.gameMode.handleInventoryMouseClick(m.containerId, pendingSlot, 0, ClickType.QUICK_MOVE, mc.player);
            Chat.ok("Crafted " + pendingName + "!");
            pendingTicks = -1;
            targetRecipeId = null;
            targetName = null;
        } else if (++pendingTicks > 30) {
            pendingTicks = -1;
            Chat.warn("The crafting grid didn't produce " + pendingName + ". The recipe may not be unlocked in your "
                    + "recipe book yet (craft it by hand once, or pick up its ingredients), or your inventory changed.");
        }
    }

    private static Plan plan(Player p, RecipeHolder<?> h) {
        Inventory inv = p.getInventory();
        int n = Math.min(36, inv.getContainerSize());
        int[] left = new int[n];
        for (int i = 0; i < n; i++) left[i] = inv.getItem(i).getCount();
        Map<String, Integer> missing = new LinkedHashMap<>();
        List<Ingredient> ings = new ArrayList<>(h.value().getIngredients());
        for (Ingredient ing : ings) {
            if (ing.isEmpty()) continue;
            boolean ok = false;
            for (int i = 0; i < n; i++) {
                if (left[i] > 0 && ing.test(inv.getItem(i))) { left[i]--; ok = true; break; }
            }
            if (!ok) {
                ItemStack[] opts = ing.getItems();
                String label = opts.length == 0 ? "?" : opts[0].getHoverName().getString() + (opts.length > 1 ? " (or similar)" : "");
                missing.merge(label, 1, Integer::sum);
            }
        }
        return new Plan(h, missing);
    }
}
