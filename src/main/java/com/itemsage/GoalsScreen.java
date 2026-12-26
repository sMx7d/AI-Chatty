package com.itemsage;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Polished GUI screen for managing persistent player goals and toggling the HUD Goals panel. */
final class GoalsScreen extends Screen {
    private static final int ROW_H = 26;
    private static final int BG_PANEL = 0xDD101722;
    private static final int BORDER_PANEL = 0xFF2B3A4E;
    private static final int ACCENT = 0xFF38BDF8;
    private static final int ROW_ACTIVE = 0xAA192334;
    private static final int ROW_DONE = 0xAA14261E;
    private static final int ROW_HOVER = 0xCC223149;

    private final Screen parent;
    private EditBox input;
    private String draft = "";
    private int scrollOffset = 0;

    private int panelX, panelY, panelW, panelH;
    private int listTop, listBottom, visibleRows;
    private List<Goals.Entry> snapshot = List.of();

    GoalsScreen(Screen parent) {
        super(Component.literal("AI Chatty \u2014 Goals"));
        this.parent = parent;
    }

    static void open() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.setScreen(new GoalsScreen(mc.screen)));
    }

    @Override
    protected void init() {
        if (input != null) draft = input.getValue();
        clearWidgets();

        panelW = Math.min(368, width - 20);
        panelH = Math.min(290, height - 20);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int pad = 12;
        int innerW = panelW - pad * 2;
        int inputY = panelY + 38;
        int addW = 54;

        input = new EditBox(font, panelX + pad, inputY, innerW - addW - 6, 20, Component.literal("New goal"));
        input.setMaxLength(200);
        input.setValue(draft);
        input.setHint(Component.literal("Add a goal (e.g. Build an Iron Farm)"));
        addRenderableWidget(input);

        addRenderableWidget(Button.builder(Component.literal("+ Add"), b -> addFromInput())
                .bounds(panelX + pad + innerW - addW, inputY, addW, 20).build());

        listTop = inputY + 28;
        listBottom = panelY + panelH - 36;
        visibleRows = Math.max(1, (listBottom - listTop) / ROW_H);

        snapshot = Goals.entries();
        int maxScroll = Math.max(0, snapshot.size() - visibleRows);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));

        int end = Math.min(snapshot.size(), scrollOffset + visibleRows);
        for (int i = scrollOffset; i < end; i++) {
            final int idx = i;
            Goals.Entry entry = snapshot.get(i);
            int rowY = listTop + (i - scrollOffset) * ROW_H;

            Component checkLabel = Component.literal(entry.done() ? "\u2713" : " ")
                    .withStyle(entry.done() ? ChatFormatting.GREEN : ChatFormatting.GRAY);
            addRenderableWidget(Button.builder(checkLabel, b -> {
                Goals.toggleDone(idx);
                init();
            }).bounds(panelX + pad + 3, rowY + 2, 20, 20).build());

            Component delLabel = Component.literal("\u2715").withStyle(ChatFormatting.RED);
            addRenderableWidget(Button.builder(delLabel, b -> {
                Goals.remove(idx);
                init();
            }).bounds(panelX + pad + innerW - 23, rowY + 2, 20, 20).build());
        }

        // Bottom bar: 3 neatly spaced buttons
        int footerY = panelY + panelH - 28;
        int gap = 6;
        int btnW = (innerW - gap * 2) / 3;

        boolean hudOn = Goals.isHudVisible();
        Component hudText = Component.literal("HUD: ")
                .append(Component.literal(hudOn ? "Visible" : "Hidden")
                        .withStyle(hudOn ? ChatFormatting.GREEN : ChatFormatting.GRAY));
        addRenderableWidget(Button.builder(hudText, b -> {
            Goals.toggleHudVisible();
            init();
        }).bounds(panelX + pad, footerY, btnW, 20).build());

        boolean hasDone = snapshot.stream().anyMatch(Goals.Entry::done);
        Component clearText = Component.literal(hasDone ? "Clear Checked" : "Clear All");
        Button clearBtn = Button.builder(clearText, b -> {
            if (hasDone) Goals.clearDone();
            else Goals.clear();
            init();
        }).bounds(panelX + pad + btnW + gap, footerY, btnW, 20).build();
        clearBtn.active = !snapshot.isEmpty();
        addRenderableWidget(clearBtn);

        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(panelX + pad + (btnW + gap) * 2, footerY, innerW - (btnW + gap) * 2, 20).build());

        setInitialFocus(input);
    }

    private void addFromInput() {
        if (input == null) return;
        String text = input.getValue().trim();
        if (!text.isEmpty() && Goals.add(text)) {
            draft = "";
            input.setValue("");
            snapshot = Goals.entries();
            scrollOffset = Math.max(0, snapshot.size() - visibleRows);
            init();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int maxScroll = Math.max(0, snapshot.size() - visibleRows);
        if (maxScroll > 0 && mouseX >= panelX && mouseX <= panelX + panelW
                && mouseY >= listTop && mouseY <= listBottom) {
            int next = scrollOffset - (int) Math.signum(scrollY);
            next = Math.max(0, Math.min(maxScroll, next));
            if (next != scrollOffset) {
                scrollOffset = next;
                init();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (input != null && input.isFocused() && (keyCode == 257 || keyCode == 335)) {
            addFromInput();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);

        // Panel card & border
        g.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, BORDER_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, BG_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + 2, ACCENT);

        int pad = 12;
        int innerW = panelW - pad * 2;

        // Header
        g.drawString(font, title, panelX + pad, panelY + 10, 0xFFFFFF, true);
        long activeCount = snapshot.stream().filter(e -> !e.done()).count();
        long doneCount = snapshot.size() - activeCount;
        String badge = activeCount + " active" + (doneCount > 0 ? " \u00b7 " + doneCount + " done" : "");
        g.drawString(font, badge, panelX + panelW - pad - font.width(badge), panelY + 10, 0x94A3B8, false);
        g.drawString(font, "Saved permanently until checked or deleted", panelX + pad, panelY + 22, 0x8BA0B8, false);

        // Subtle divider above list & footer
        g.fill(panelX + pad, listTop - 4, panelX + panelW - pad, listTop - 3, 0x4438BDF8);
        g.fill(panelX + pad, panelY + panelH - 34, panelX + panelW - pad, panelY + panelH - 33, 0x3338BDF8);

        // Row backgrounds + goal text
        String hoveredFullText = null;
        if (snapshot.isEmpty()) {
            g.drawCenteredString(font, "No goals yet — add your first goal above!", panelX + panelW / 2,
                    listTop + Math.max(8, (listBottom - listTop) / 2 - 6), 0x94A3B8);
        } else {
            int end = Math.min(snapshot.size(), scrollOffset + visibleRows);
            int textX = panelX + pad + 28;
            int maxTextW = innerW - 58;
            for (int i = scrollOffset; i < end; i++) {
                Goals.Entry entry = snapshot.get(i);
                int rowY = listTop + (i - scrollOffset) * ROW_H;
                boolean hover = mouseX >= panelX + pad && mouseX <= panelX + pad + innerW
                        && mouseY >= rowY && mouseY < rowY + ROW_H - 2;
                int bg = hover ? ROW_HOVER : (entry.done() ? ROW_DONE : ROW_ACTIVE);
                g.fill(panelX + pad, rowY, panelX + pad + innerW, rowY + ROW_H - 2, bg);

                String raw = (i + 1) + ". " + entry.text();
                String shown = font.width(raw) > maxTextW
                        ? font.plainSubstrByWidth(raw, Math.max(20, maxTextW - font.width("..."))) + "..."
                        : raw;
                Component line = entry.done()
                        ? Component.literal(shown).withStyle(ChatFormatting.STRIKETHROUGH)
                        : Component.literal(shown);
                g.drawString(font, line, textX, rowY + 8, entry.done() ? 0x6EE7B7 : 0xF8FAFC, false);

                if (hover && !shown.equals(raw)) {
                    hoveredFullText = entry.text();
                }
            }

            // Scroll indicator if list overflows
            if (snapshot.size() > visibleRows) {
                int barX = panelX + panelW - 6;
                int trackH = listBottom - listTop - 4;
                int thumbH = Math.max(16, trackH * visibleRows / snapshot.size());
                int maxScroll = snapshot.size() - visibleRows;
                int thumbY = listTop + (trackH - thumbH) * scrollOffset / Math.max(1, maxScroll);
                g.fill(barX, listTop, barX + 2, listBottom - 4, 0x33FFFFFF);
                g.fill(barX, thumbY, barX + 2, thumbY + thumbH, ACCENT);
            }
        }

        // Render widgets (buttons & EditBox) on top of row backgrounds
        for (var r : this.renderables) {
            r.render(g, mouseX, mouseY, partialTick);
        }

        if (hoveredFullText != null) {
            g.renderTooltip(font, Component.literal(hoveredFullText), mouseX, mouseY);
        }
    }

    @Override
    public void onClose() {
        if (minecraft != null) minecraft.setScreen(parent);
    }
}
