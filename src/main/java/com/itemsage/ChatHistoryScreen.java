package com.itemsage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Scrollable, searchable AI Chat History screen with quick-ask box at the bottom (Alt+H). */
final class ChatHistoryScreen extends Screen {
    private static final int BG_PANEL = 0xDD101722;
    private static final int BORDER_PANEL = 0xFF2B3A4E;
    private static final int ACCENT = 0xFF38BDF8;

    private record Line(FormattedCharSequence seq, int color) {}

    private final Screen parent;
    private EditBox searchBox;
    private EditBox askBox;
    private String searchDraft = "";
    private String askDraft = "";
    private int scrollLine = 0;

    private int panelX, panelY, panelW, panelH;
    private int viewTop, viewBottom, visibleLines;
    private List<Line> renderedLines = List.of();

    ChatHistoryScreen(Screen parent) {
        super(Component.literal("AI Chatty \u2014 Chat History"));
        this.parent = parent;
    }

    static void open() {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> mc.setScreen(new ChatHistoryScreen(mc.screen)));
    }

    @Override
    protected void init() {
        if (searchBox != null) searchDraft = searchBox.getValue();
        if (askBox != null) askDraft = askBox.getValue();
        clearWidgets();

        panelW = Math.min(410, width - 20);
        panelH = Math.min(320, height - 20);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        int pad = 12;
        int innerW = panelW - pad * 2;

        searchBox = new EditBox(font, panelX + pad, panelY + 34, innerW - 64, 18, Component.literal("Search history"));
        searchBox.setMaxLength(100);
        searchBox.setValue(searchDraft);
        searchBox.setHint(Component.literal("Filter past questions & answers..."));
        searchBox.setResponder(v -> {
            searchDraft = v;
            rebuildLines();
        });
        addRenderableWidget(searchBox);

        addRenderableWidget(Button.builder(Component.literal("Clear"), b -> {
            LlmClient.clearHistory();
            rebuildLines();
        }).bounds(panelX + pad + innerW - 58, panelY + 34, 58, 18).build());

        viewTop = panelY + 58;
        viewBottom = panelY + panelH - 58;
        visibleLines = Math.max(1, (viewBottom - viewTop) / (font.lineHeight + 2));

        // Quick Ask bar at bottom
        int askY = panelY + panelH - 50;
        askBox = new EditBox(font, panelX + pad, askY, innerW - 64, 20, Component.literal("Ask AI Chatty"));
        askBox.setMaxLength(300);
        askBox.setValue(askDraft);
        askBox.setHint(Component.literal("Ask a new question right here..."));
        addRenderableWidget(askBox);

        addRenderableWidget(Button.builder(Component.literal("Ask"), b -> submitAsk())
                .bounds(panelX + pad + innerW - 58, askY, 58, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(panelX + panelW / 2 - 48, panelY + panelH - 25, 96, 18).build());

        rebuildLines();
        setInitialFocus(askBox);
    }

    private void rebuildLines() {
        List<LlmClient.HistoryEntry> hist = LlmClient.history();
        String q = searchDraft == null ? "" : searchDraft.trim().toLowerCase(Locale.ROOT);
        int maxW = Math.max(100, panelW - 36);
        List<Line> out = new ArrayList<>();

        for (int i = hist.size() - 1; i >= 0; i--) {
            LlmClient.HistoryEntry h = hist.get(i);
            if (!q.isEmpty() && !h.question().toLowerCase(Locale.ROOT).contains(q)
                    && !h.answer().toLowerCase(Locale.ROOT).contains(q)) continue;

            for (FormattedCharSequence s : font.split(Component.literal("You: " + h.question()), maxW)) {
                out.add(new Line(s, 0x38BDF8));
            }
            for (String para : h.answer().split("\\R")) {
                String t = para.trim();
                if (t.isEmpty()) continue;
                int col = t.startsWith("#") ? 0xFBBF24 : 0xE2E8F0;
                for (FormattedCharSequence s : font.split(Component.literal(t.replace("**", "")), maxW)) {
                    out.add(new Line(s, col));
                }
            }
            out.add(new Line(FormattedCharSequence.EMPTY, 0x000000));
        }
        renderedLines = out;
        int maxScroll = Math.max(0, renderedLines.size() - visibleLines);
        scrollLine = Math.max(0, Math.min(scrollLine, maxScroll));
    }

    private void submitAsk() {
        if (askBox == null) return;
        String q = askBox.getValue().trim();
        if (q.isEmpty()) return;
        askDraft = "";
        askBox.setValue("");
        onClose();
        AskHandler.ask(q);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int maxScroll = Math.max(0, renderedLines.size() - visibleLines);
        if (maxScroll > 0 && mouseX >= panelX && mouseX <= panelX + panelW
                && mouseY >= viewTop && mouseY <= viewBottom) {
            int next = Math.max(0, Math.min(maxScroll, scrollLine - (int) Math.signum(scrollY) * 2));
            if (next != scrollLine) {
                scrollLine = next;
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (askBox != null && askBox.isFocused() && (keyCode == 257 || keyCode == 335)) {
            submitAsk();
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
        g.drawString(font, title, panelX + pad, panelY + 10, 0xFFFFFF, true);
        String badge = LlmClient.history().size() + " saved";
        g.drawString(font, badge, panelX + panelW - pad - font.width(badge), panelY + 10, 0x94A3B8, false);
        g.drawString(font, "Newest answers on top \u2014 scroll to read full responses", panelX + pad, panelY + 21, 0x8BA0B8, false);

        g.fill(panelX + pad, viewTop - 3, panelX + panelW - pad, viewTop - 2, 0x4438BDF8);
        g.fill(panelX + pad, viewBottom + 2, panelX + panelW - pad, viewBottom + 3, 0x3338BDF8);

        if (renderedLines.isEmpty()) {
            g.drawCenteredString(font, "No chat history yet. Ask AI Chatty a question below!",
                    panelX + panelW / 2, viewTop + Math.max(8, (viewBottom - viewTop) / 2 - 6), 0x94A3B8);
        } else {
            int lineH = font.lineHeight + 2;
            int end = Math.min(renderedLines.size(), scrollLine + visibleLines);
            int y = viewTop + 2;
            for (int i = scrollLine; i < end; i++) {
                Line l = renderedLines.get(i);
                if (l.seq() != FormattedCharSequence.EMPTY) {
                    g.drawString(font, l.seq(), panelX + pad + 2, y, l.color(), false);
                }
                y += lineH;
            }
            if (renderedLines.size() > visibleLines) {
                int barX = panelX + panelW - 6;
                int trackH = viewBottom - viewTop - 2;
                int thumbH = Math.max(16, trackH * visibleLines / renderedLines.size());
                int maxScroll = renderedLines.size() - visibleLines;
                int thumbY = viewTop + (trackH - thumbH) * scrollLine / Math.max(1, maxScroll);
                g.fill(barX, viewTop, barX + 2, viewBottom - 2, 0x33FFFFFF);
                g.fill(barX, thumbY, barX + 2, thumbY + thumbH, ACCENT);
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
