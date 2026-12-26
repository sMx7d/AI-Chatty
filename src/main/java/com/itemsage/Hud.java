package com.itemsage;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.RecipeHolder;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-game HUD overlays:
 * - Separate per-item shopping lists (top-left)
 * - Persistent active Goals panel (top-right, toggled from Goals GUI)
 * - Hover / copy toast banner (top-center on screens)
 */
final class Hud {
    private static final int CARD_BG = 0xB80E141E;
    private static final int CARD_BORDER = 0x88334155;
    private static final int ACCENT_GOLD = 0xFFF59E0B;
    private static final int ACCENT_AQUA = 0xFF38BDF8;

    static final class Need {
        final String label;
        final Ingredient ing;
        final int need;
        volatile int have;

        Need(String label, Ingredient ing, int need) { this.label = label; this.ing = ing; this.need = need; }
    }

    static final class ShoppingList {
        final String itemName;
        final List<Need> needs = new CopyOnWriteArrayList<>();
        volatile boolean allDone;

        ShoppingList(String itemName) { this.itemName = itemName; }
    }

    static final List<ShoppingList> LISTS = new CopyOnWriteArrayList<>();
    private static int tick;

    static volatile String toast;
    static volatile long toastUntil;

    private Hud() {}

    // ---------- shopping list (main thread) ----------

    static String addFor(ItemEntry e, int crafts) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return "Join a world first.";
        List<String> ids = !e.craftIds.isEmpty() ? e.craftIds : e.recipeIds;
        if (ids.isEmpty()) return e.name + " has no recipe I can read.";
        ResourceLocation rl = ResourceLocation.tryParse(ids.get(0));
        Optional<RecipeHolder<?>> h = rl == null ? Optional.empty() : mc.level.getRecipeManager().byKey(rl);
        if (h.isEmpty()) return "That recipe isn't available in this world.";

        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Ingredient> ingByLabel = new LinkedHashMap<>();
        for (Ingredient ing : h.get().value().getIngredients()) {
            if (ing.isEmpty()) continue;
            ItemStack[] o = ing.getItems();
            if (o.length == 0) continue;
            String label = o[0].getHoverName().getString() + (o.length > 1 ? " (or similar)" : "");
            counts.merge(label, 1, Integer::sum);
            ingByLabel.putIfAbsent(label, ing);
        }
        if (counts.isEmpty()) return e.name + " has no ingredients to list.";
        ShoppingList list = new ShoppingList(e.name + (crafts > 1 ? " x" + crafts : ""));
        for (Map.Entry<String, Integer> en : counts.entrySet()) {
            list.needs.add(new Need(en.getKey(), ingByLabel.get(en.getKey()), en.getValue() * crafts));
        }
        LISTS.add(list);
        while (LISTS.size() > 5) LISTS.remove(0);
        recount();
        return "Pinned a separate shopping list for " + crafts + "x " + e.name + " to your HUD (top-left).";
    }

    static void clearList() {
        LISTS.clear();
    }

    /** Summary of the current HUD shopping lists for AI context. */
    static String shoppingListNote() {
        if (LISTS.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("The player's current HUD shopping lists: ");
        int li = 0;
        for (ShoppingList list : LISTS) {
            if (li++ > 0) sb.append(" | ");
            sb.append(list.itemName).append(": ");
            int i = 0;
            for (Need n : list.needs) {
                if (i++ > 0) sb.append(", ");
                sb.append(n.label).append(" ").append(n.have).append("/").append(n.need);
            }
        }
        return sb.toString();
    }

    static void recount() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Inventory inv = mc.player.getInventory();
        int n = Math.min(36, inv.getContainerSize());
        for (ShoppingList list : LISTS) {
            for (Need need : list.needs) {
                int have = 0;
                for (int i = 0; i < n; i++) {
                    ItemStack st = inv.getItem(i);
                    if (!st.isEmpty() && need.ing.test(st)) have += st.getCount();
                }
                need.have = have;
            }
        }
    }

    static void onTick() {
        if (LISTS.isEmpty() || ++tick % 20 != 0) return;
        recount();
        for (ShoppingList list : LISTS) {
            boolean all = !list.needs.isEmpty();
            for (Need need : list.needs) {
                if (need.have < need.need) { all = false; break; }
            }
            if (all && !list.allDone) {
                list.allDone = true;
                Chat.ok("Shopping list complete for " + list.itemName + ": you have everything. Use [Craft] to make it!");
            } else if (!all) {
                list.allDone = false;
            }
        }
    }

    // ---------- drawing ----------

    /** In-game HUD layer: renders shopping lists (top-left) and optional Goals card (top-right). */
    static void render(GuiGraphics g, DeltaTracker dt) {
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc.options.hideGui) return;
            Font f = mc.font;
            renderShoppingLists(g, f);
            renderGoalsCard(g, f, mc.getWindow().getGuiScaledWidth());
        } catch (Throwable t) {
            Log.error("HUD render failed", t);
        }
    }

    private static void renderShoppingLists(GuiGraphics g, Font f) {
        if (LISTS.isEmpty()) return;
        int x = 8, y = 8;
        int pad = 6;
        int lineH = f.lineHeight + 2;
        int maxLabelW = 138;
        int shownTotal = 0;

        for (ShoppingList list : LISTS) {
            if (shownTotal >= 14) break;
            String title = clip(f, list.itemName, maxLabelW + 34);
            List<String> lefts = new ArrayList<>();
            List<String> rights = new ArrayList<>();
            List<Integer> colors = new ArrayList<>();

            int maxLeft = 0, maxRight = 0;
            for (Need n : list.needs) {
                if (shownTotal >= 14) {
                    lefts.add("...");
                    rights.add("");
                    colors.add(0x94A3B8);
                    break;
                }
                boolean ok = n.have >= n.need;
                String left = (ok ? "[\u2713] " : "[ ] ") + clip(f, n.label, maxLabelW);
                String right = Math.min(n.have, 9999) + "/" + n.need;
                lefts.add(left);
                rights.add(right);
                colors.add(ok ? 0x55FF88 : (n.have == 0 ? 0xFF7B7B : 0xFDE047));
                maxLeft = Math.max(maxLeft, f.width(left));
                maxRight = Math.max(maxRight, f.width(right));
                shownTotal++;
            }

            int contentW = Math.max(f.width(title), maxLeft + (maxRight > 0 ? 10 + maxRight : 0));
            int cardW = contentW + pad * 2 + 2;
            int cardH = pad + lineH + 3 + lefts.size() * lineH + pad - 2;

            drawCard(g, x, y, cardW, cardH, ACCENT_GOLD);
            g.drawString(f, title, x + pad + 2, y + pad, 0xFBBF24, true);
            g.fill(x + pad + 2, y + pad + lineH - 1, x + cardW - pad, y + pad + lineH, 0x44F59E0B);

            int ry = y + pad + lineH + 2;
            for (int i = 0; i < lefts.size(); i++) {
                g.drawString(f, lefts.get(i), x + pad + 2, ry, colors.get(i), true);
                if (!rights.get(i).isEmpty()) {
                    g.drawString(f, rights.get(i), x + cardW - pad - f.width(rights.get(i)), ry, colors.get(i), true);
                }
                ry += lineH;
            }
            y += cardH + 5;
        }
    }

    private static void renderGoalsCard(GuiGraphics g, Font f, int screenWidth) {
        if (!Goals.isHudVisible()) return;
        List<String> active = Goals.all();
        if (active.isEmpty()) return;

        int pad = 6;
        int lineH = f.lineHeight + 2;
        int maxTextW = 176;
        int maxShown = Math.min(8, active.size());
        String header = "Goals";
        String countStr = String.valueOf(active.size());

        List<String> rows = new ArrayList<>(maxShown + 1);
        int contentW = f.width(header) + 12 + f.width(countStr);
        for (int i = 0; i < maxShown; i++) {
            String row = "\u2022 " + clip(f, active.get(i), maxTextW);
            rows.add(row);
            contentW = Math.max(contentW, f.width(row));
        }
        if (active.size() > maxShown) {
            String more = "+" + (active.size() - maxShown) + " more (Alt+O)";
            rows.add(more);
            contentW = Math.max(contentW, f.width(more));
        }

        int cardW = contentW + pad * 2 + 2;
        int cardH = pad + lineH + 3 + rows.size() * lineH + pad - 2;
        int x = Math.max(8, screenWidth - cardW - 8);
        int y = 8;

        drawCard(g, x, y, cardW, cardH, ACCENT_AQUA);
        g.drawString(f, header, x + pad + 2, y + pad, 0x38BDF8, true);
        g.drawString(f, countStr, x + cardW - pad - f.width(countStr), y + pad, 0x94A3B8, false);
        g.fill(x + pad + 2, y + pad + lineH - 1, x + cardW - pad, y + pad + lineH, 0x4438BDF8);

        int ry = y + pad + lineH + 2;
        for (int i = 0; i < rows.size(); i++) {
            int col = (i == maxShown) ? 0x94A3B8 : 0xF1F5F9;
            g.drawString(f, rows.get(i), x + pad + 2, ry, col, true);
            ry += lineH;
        }
    }

    private static void drawCard(GuiGraphics g, int x, int y, int w, int h, int accentColor) {
        g.fill(x - 1, y - 1, x + w + 1, y + h + 1, CARD_BORDER);
        g.fill(x, y, x + w, y + h, CARD_BG);
        g.fill(x, y, x + 2, y + h, accentColor);
    }

    private static String clip(Font f, String s, int maxW) {
        if (f.width(s) <= maxW) return s;
        return f.plainSubstrByWidth(s, Math.max(16, maxW - f.width("..."))) + "...";
    }

    static void toast(String text, long ms) {
        toast = text;
        toastUntil = System.currentTimeMillis() + ms;
    }

    /** Popup drawn on top of inventory screens, where chat can't be seen. */
    static void renderToast(GuiGraphics g, int screenWidth) {
        try {
            String t = toast;
            if (t == null || System.currentTimeMillis() > toastUntil) return;
            Font f = Minecraft.getInstance().font;
            int maxW = Math.min(320, screenWidth - 24);
            List<FormattedCharSequence> lines = f.split(Component.literal(t), maxW);
            int w = 0;
            for (FormattedCharSequence l : lines) w = Math.max(w, f.width(l));
            int padX = 8, padY = 5;
            int cardW = w + padX * 2;
            int cardH = lines.size() * (f.lineHeight + 2) + padY * 2 - 2;
            int x = (screenWidth - cardW) / 2, y = 8;
            g.fill(x - 1, y - 1, x + cardW + 1, y + cardH + 1, 0xAA38BDF8);
            g.fill(x, y, x + cardW, y + cardH, 0xE20E141E);
            for (int i = 0; i < lines.size(); i++) {
                g.drawString(f, lines.get(i), x + padX, y + padY + i * (f.lineHeight + 2), 0xF8FAFC, true);
            }
        } catch (Throwable t) {
            Log.error("Toast render failed", t);
        }
    }
}
