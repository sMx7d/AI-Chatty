package com.itemsage;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Polished GUI screen for managing persistent player goals (with edit, filter tabs, and HUD toggle). */
final class GoalsScreen extends Screen {
    private static final int ROW_H = 26;
    private static final int BG_PANEL = 0xDD101722;
    private static final int BORDER_PANEL = 0xFF2B3A4E;
    private static final int ACCENT = 0xFF38BDF8;
    private static final int ROW_ACTIVE = 0xAA192334;
    private static final int ROW_DONE = 0xAA14261E;
    private static final int ROW_HOVER = 0xCC223149;

    private record IndexedGoal(int realIndex, Goals.Entry entry) {}

    private final Screen parent;
    private EditBox input;
    private String draft = "";
    private int editingIndex = -1;
    private int filterMode = 0; // 0 = All, 1 = Active, 2 = Done
    private int scrollOffset = 0;

    private int panelX, panelY, panelW, panelH;
    private int listTop, listBottom, visibleRows;
    private List<Goals.Entry> allSnapshot = List.of();
    private List<IndexedGoal> filtered = List.of();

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

        panelW = Math.min(376, width - 20);
        panelH = Math.min(308, height - 20);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int pad = 12;
        int innerW = panelW - pad * 2;
        int inputY = panelY + 38;
        int addW = 58;

        input = new EditBox(font, panelX + pad, inputY, innerW - addW - 6, 20, Component.literal("New goal"));
        input.setMaxLength(200);
        input.setValue(draft);
        input.setHint(Component.literal(editingIndex >= 0 ? "Edit goal text and press Enter" : "Add a goal (e.g. Build an Iron Farm)"));
        addRenderableWidget(input);

        String actionLabel = editingIndex >= 0 ? "Save" : "+ Add";
        addRenderableWidget(Button.builder(Component.literal(actionLabel), b -> submitInput())
                .bounds(panelX + pad + innerW - addW, inputY, addW, 20).build());

        // Filter tabs row
        int tabY = inputY + 25;
        int tabW = 60;
        String[] tabNames = {"All", "Active", "Done"};
        for (int t = 0; t < 3; t++) {
            final int mode = t;
            Component lbl = Component.literal(tabNames[t]).withStyle(filterMode == mode ? ChatFormatting.AQUA : ChatFormatting.GRAY);
            addRenderableWidget(Button.builder(lbl, b -> {
                filterMode = mode;
                scrollOffset = 0;
                init();
            }).bounds(panelX + pad + t * (tabW + 4), tabY, tabW, 18).build());
        }
        if (editingIndex >= 0) {
            addRenderableWidget(Button.builder(Component.literal("Cancel Edit"), b -> {
                editingIndex = -1;
                draft = "";
                if (input != null) input.setValue("");
                init();
            }).bounds(panelX + pad + innerW - 76, tabY, 76, 18).build());
        }

        listTop = tabY + 24;
        listBottom = panelY + panelH - 36;
        visibleRows = Math.max(1, (listBottom - listTop) / ROW_H);

        allSnapshot = Goals.entries();
        List<IndexedGoal> f = new ArrayList<>();
        for (int i = 0; i < allSnapshot.size(); i++) {
            Goals.Entry e = allSnapshot.get(i);
            if (filterMode == 1 && e.done()) continue;
            if (filterMode == 2 && !e.done()) continue;
            f.add(new IndexedGoal(i, e));
        }
        filtered = f;

        int maxScroll = Math.max(0, filtered.size() - visibleRows);
        scrollOffset = Math.max(0, Math.min(scrollOffset, maxScroll));

        int end = Math.min(filtered.size(), scrollOffset + visibleRows);
        for (int i = scrollOffset; i < end; i++) {
            IndexedGoal ig = filtered.get(i);
            final int realIdx = ig.realIndex();
            Goals.Entry entry = ig.entry();
            int rowY = listTop + (i - scrollOffset) * ROW_H;

            Component checkLabel = Component.literal(entry.done() ? "\u2713" : " ")
                    .withStyle(entry.done() ? ChatFormatting.GREEN : ChatFormatting.GRAY);
            addRenderableWidget(Button.builder(checkLabel, b -> {
                Goals.toggleDone(realIdx);
                init();
            }).bounds(panelX + pad + 3, rowY + 2, 20, 20).build());

            Component editLabel = Component.literal("\u270e").withStyle(ChatFormatting.YELLOW);
            addRenderableWidget(Button.builder(editLabel, b -> {
                editingIndex = realIdx;
                draft = entry.text();
                if (input != null) input.setValue(draft);
                init();
            }).bounds(panelX + pad + innerW - 46, rowY + 2, 20, 20).build());

            Component delLabel = Component.literal("\u2715").withStyle(ChatFormatting.RED);
            addRenderableWidget(Button.builder(delLabel, b -> {
                if (editingIndex == realIdx) { editingIndex = -1; draft = ""; }
                else if (editingIndex > realIdx) editingIndex--;
                Goals.remove(realIdx);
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

        boolean hasDone = allSnapshot.stream().anyMatch(Goals.Entry::done);
        Component clearText = Component.literal(hasDone ? "Clear Checked" : "Clear All");
        Button clearBtn = Button.builder(clearText, b -> {
            editingIndex = -1;
            if (hasDone) Goals.clearDone();
            else Goals.clear();
            init();
        }).bounds(panelX + pad + btnW + gap, footerY, btnW, 20).build();
        clearBtn.active = !allSnapshot.isEmpty();
        addRenderableWidget(clearBtn);

        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(panelX + pad + (btnW + gap) * 2, footerY, innerW - (btnW + gap) * 2, 20).build());

        setInitialFocus(input);
    }

    private void submitInput() {
        if (input == null) return;
        String text = input.getValue().trim();
        if (text.isEmpty()) return;
        if (editingIndex >= 0) {
            if (Goals.edit(editingIndex, text)) {
                editingIndex = -1;
                draft = "";
                input.setValue("");
                init();
            }
        } else if (Goals.add(text)) {
            draft = "";
            input.setValue("");
            if (filterMode == 2) filterMode = 0;
            scrollOffset = Math.max(0, Goals.entries().size() - visibleRows);
            init();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int maxScroll = Math.max(0, filtered.size() - visibleRows);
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
            submitInput();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);

        g.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, BORDER_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, BG_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + 2, ACCENT);

        int pad = 12;
        int innerW = panelW - pad * 2;

        g.drawString(font, title, panelX + pad, panelY + 10, 0xFFFFFF, true);
        long activeCount = allSnapshot.stream().filter(e -> !e.done()).count();
        long doneCount = allSnapshot.size() - activeCount;
        String badge = activeCount + " active" + (doneCount > 0 ? " \u00b7 " + doneCount + " done" : "");
        g.drawString(font, badge, panelX + panelW - pad - font.width(badge), panelY + 10, 0x94A3B8, false);
        g.drawString(font, "Saved permanently until checked or deleted", panelX + pad, panelY + 22, 0x8BA0B8, false);

        g.fill(panelX + pad, listTop - 4, panelX + panelW - pad, listTop - 3, 0x4438BDF8);
        g.fill(panelX + pad, panelY + panelH - 34, panelX + panelW - pad, panelY + panelH - 33, 0x3338BDF8);

        String hoveredFullText = null;
        if (filtered.isEmpty()) {
            String emptyMsg = allSnapshot.isEmpty()
                    ? "No goals yet \u2014 add your first goal above!"
                    : "No goals match this filter.";
            g.drawCenteredString(font, emptyMsg, panelX + panelW / 2,
                    listTop + Math.max(8, (listBottom - listTop) / 2 - 6), 0x94A3B8);
        } else {
            int end = Math.min(filtered.size(), scrollOffset + visibleRows);
            int textX = panelX + pad + 28;
            int maxTextW = innerW - 82;
            for (int i = scrollOffset; i < end; i++) {
                IndexedGoal ig = filtered.get(i);
                Goals.Entry entry = ig.entry();
                int rowY = listTop + (i - scrollOffset) * ROW_H;
                boolean hover = mouseX >= panelX + pad && mouseX <= panelX + pad + innerW
                        && mouseY >= rowY && mouseY < rowY + ROW_H - 2;
                int bg = hover ? ROW_HOVER : (entry.done() ? ROW_DONE : ROW_ACTIVE);
                g.fill(panelX + pad, rowY, panelX + pad + innerW, rowY + ROW_H - 2, bg);

                String raw = (ig.realIndex() + 1) + ". " + entry.text();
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

            if (filtered.size() > visibleRows) {
                int barX = panelX + panelW - 6;
                int trackH = listBottom - listTop - 4;
                int thumbH = Math.max(16, trackH * visibleRows / filtered.size());
                int maxScroll = filtered.size() - visibleRows;
                int thumbY = listTop + (trackH - thumbH) * scrollOffset / Math.max(1, maxScroll);
                g.fill(barX, listTop, barX + 2, listBottom - 4, 0x33FFFFFF);
                g.fill(barX, thumbY, barX + 2, thumbY + thumbH, ACCENT);
            }
        }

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
