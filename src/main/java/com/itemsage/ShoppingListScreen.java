package com.itemsage;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Polished GUI for managing separate per-item shopping lists, craft counts, Raw/Direct breakdown, and HUD toggle. */
final class ShoppingListScreen extends Screen {
    private static final int ROW_H = 38;
    private static final int BG_PANEL = 0xDD101722;
    private static final int BORDER_PANEL = 0xFF2B3A4E;
    private static final int ACCENT_GOLD = 0xFFF59E0B;
    private static final int ROW_BG = 0xAA192334;
    private static final int ROW_DONE = 0xAA14261E;

    private final Screen parent;
    private int scrollOffset = 0;
    private int panelX, panelY, panelW, panelH;
    private int listTop, listBottom, visibleRows;
    private List<Hud.ShoppingList> snapshot = List.of();

    ShoppingListScreen(Screen parent) {
        super(Component.literal("AI Chatty \u2014 Shopping Lists"));
        this.parent = parent;
    }

    static void open() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.setScreen(new ShoppingListScreen(mc.screen)));
    }

    @Override
    protected void init() {
        clearWidgets();
        Hud.recount();

        panelW = Math.min(392, width - 20);
        panelH = Math.min(296, height - 20);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int pad = 12;
        int innerW = panelW - pad * 2;
        listTop = panelY + 42;
        listBottom = panelY + panelH - 36;
        visibleRows = Math.max(1, (listBottom - listTop) / ROW_H);

        snapshot = List.copyOf(Hud.LISTS);
        int maxScroll = Math.max(0, snapshot.size() - visibleRows);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));

        int end = Math.min(snapshot.size(), scrollOffset + visibleRows);
        for (int i = scrollOffset; i < end; i++) {
            final int idx = i;
            Hud.ShoppingList list = snapshot.get(i);
            int rowY = listTop + (i - scrollOffset) * ROW_H;
            int rightX = panelX + pad + innerW - 4;
            int by = rowY + 8;

            // Delete button
            addRenderableWidget(Button.builder(Component.literal("\u2715").withStyle(ChatFormatting.RED), b -> {
                Hud.removeList(idx);
                init();
            }).bounds(rightX - 20, by, 20, 20).build());

            // Craft button
            addRenderableWidget(Button.builder(Component.literal("Craft").withStyle(ChatFormatting.GREEN), b -> {
                onClose();
                CraftHelper.craft(list.itemId);
            }).bounds(rightX - 62, by, 38, 20).build());

            // Raw / Direct toggle
            Component modeLbl = Component.literal(list.rawMode ? "Raw" : "Direct")
                    .withStyle(list.rawMode ? ChatFormatting.AQUA : ChatFormatting.YELLOW);
            addRenderableWidget(Button.builder(modeLbl, b -> {
                Hud.toggleRawMode(idx);
                init();
            }).bounds(rightX - 110, by, 44, 20).build());

            // + / - craft count
            addRenderableWidget(Button.builder(Component.literal("+"), b -> {
                Hud.setCrafts(idx, list.crafts + 1);
                init();
            }).bounds(rightX - 130, by, 16, 20).build());

            addRenderableWidget(Button.builder(Component.literal("-"), b -> {
                Hud.setCrafts(idx, Math.max(1, list.crafts - 1));
                init();
            }).bounds(rightX - 148, by, 16, 20).build());
        }

        // Footer
        int footerY = panelY + panelH - 28;
        int gap = 6;
        int btnW = (innerW - gap * 2) / 3;

        boolean hudOn = Hud.isShoppingHudVisible();
        Component hudText = Component.literal("HUD: ")
                .append(Component.literal(hudOn ? "Visible" : "Hidden")
                        .withStyle(hudOn ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        addRenderableWidget(Button.builder(hudText, b -> {
            Hud.toggleShoppingHudVisible();
            init();
        }).bounds(panelX + pad, footerY, btnW, 20).build());

        Button clearBtn = Button.builder(Component.literal("Clear All"), b -> {
            Hud.clearList();
            init();
        }).bounds(panelX + pad + btnW + gap, footerY, btnW, 20).build();
        clearBtn.active = !snapshot.isEmpty();
        addRenderableWidget(clearBtn);

        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(panelX + pad + (btnW + gap) * 2, footerY, innerW - (btnW + gap) * 2, 20).build());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int maxScroll = Math.max(0, snapshot.size() - visibleRows);
        if (maxScroll > 0 && mouseX >= panelX && mouseX <= panelX + panelW
                && mouseY >= listTop && mouseY <= listBottom) {
            int next = Math.max(0, Math.min(maxScroll, scrollOffset - (int) Math.signum(scrollY)));
            if (next != scrollOffset) {
                scrollOffset = next;
                init();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);

        g.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, BORDER_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, BG_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + 2, ACCENT_GOLD);

        int pad = 12;
        int innerW = panelW - pad * 2;

        g.drawString(font, title, panelX + pad, panelY + 10, 0xFFFFFF, true);
        String badge = snapshot.size() + " pinned";
        g.drawString(font, badge, panelX + panelW - pad - font.width(badge), panelY + 10, 0x94A3B8, false);
        g.drawString(font, "Separate list per item \u2014 toggle Direct vs Raw materials", panelX + pad, panelY + 22, 0x8BA0B8, false);

        g.fill(panelX + pad, listTop - 4, panelX + panelW - pad, listTop - 3, 0x44F59E0B);
        g.fill(panelX + pad, panelY + panelH - 34, panelX + panelW - pad, panelY + panelH - 33, 0x33F59E0B);

        if (snapshot.isEmpty()) {
            g.drawCenteredString(font, "No shopping lists pinned. Click [+List] in chat or /aichatty list add <item>.",
                    panelX + panelW / 2, listTop + Math.max(8, (listBottom - listTop) / 2 - 6), 0x94A3B8);
        } else {
            int end = Math.min(snapshot.size(), scrollOffset + visibleRows);
            int maxTitleW = innerW - 162;
            for (int i = scrollOffset; i < end; i++) {
                Hud.ShoppingList list = snapshot.get(i);
                int rowY = listTop + (i - scrollOffset) * ROW_H;
                int ready = 0;
                for (Hud.Need n : list.needs) if (n.have >= n.need) ready++;
                boolean allDone = !list.needs.isEmpty() && ready == list.needs.size();

                g.fill(panelX + pad, rowY, panelX + pad + innerW, rowY + ROW_H - 3, allDone ? ROW_DONE : ROW_BG);
                g.fill(panelX + pad, rowY, panelX + pad + 2, rowY + ROW_H - 3, allDone ? 0xFF55FF88 : ACCENT_GOLD);

                String titleText = list.displayTitle();
                if (font.width(titleText) > maxTitleW) {
                    titleText = font.plainSubstrByWidth(titleText, Math.max(20, maxTitleW - font.width("..."))) + "...";
                }
                g.drawString(font, titleText, panelX + pad + 8, rowY + 6, 0xFBBF24, true);

                String sub = ready + "/" + list.needs.size() + " ingredients ready";
                g.drawString(font, sub, panelX + pad + 8, rowY + 19, allDone ? 0x55FF88 : 0x94A3B8, false);
            }
        }

        for (var r : this.renderables) {
            r.render(g, mouseX, mouseY, partialTick);
        }
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }
}
