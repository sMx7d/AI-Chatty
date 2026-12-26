package com.itemsage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;

import java.util.LinkedHashMap;
import java.util.Map;

/** Polished, sectioned in-game configuration screen with live API connection test & custom AI prompt. */
final class ConfigScreen extends Screen {
    private static final int ROW_H = 24;
    private static final int SEC_H = 18;
    private static final int BG_PANEL = 0xDD101722;
    private static final int BORDER_PANEL = 0xFF2B3A4E;
    private static final int ACCENT = 0xFF38BDF8;

    private final Screen parent;

    private boolean llmEnabled;
    private String apiMode;
    private String webSearchMode;
    private boolean autoBuild;
    private boolean showKey;

    private String valApiKey;
    private String valBaseUrl;
    private String valModel;
    private String valMaxTokens;
    private String valReasoning;
    private String valCustomPrompt;
    private String valOllamaUrl;
    private String valEmbedModel;
    private String valChatPrefix;

    private EditBox apiKeyBox;
    private EditBox baseUrlBox;
    private EditBox modelBox;
    private EditBox maxTokensBox;
    private EditBox reasoningBox;
    private EditBox customPromptBox;
    private EditBox ollamaUrlBox;
    private EditBox embedModelBox;
    private EditBox chatPrefixBox;

    private volatile String testStatus = "";
    private volatile int testStatusColor = 0x94A3B8;

    private int panelX, panelY, panelW, panelH;
    private int contentTop, contentBottom;
    private int scrollY = 0;
    private int totalContentH = 0;

    ConfigScreen(Screen parent) {
        super(Component.literal("AI Chatty \u2014 Settings"));
        this.parent = parent;
        Config c = Config.cur;
        this.llmEnabled = c.llmEnabled;
        this.apiMode = ("responses".equals(c.apiMode) || "chat".equals(c.apiMode)) ? c.apiMode : "auto";
        this.webSearchMode = ("on".equals(c.webSearchMode) || "off".equals(c.webSearchMode)) ? c.webSearchMode : "auto";
        this.autoBuild = c.autoBuild;
        this.valApiKey = c.apiKey;
        this.valBaseUrl = c.baseUrl;
        this.valModel = c.model;
        this.valMaxTokens = Integer.toString(c.maxOutputTokens);
        this.valReasoning = c.reasoningEffort;
        this.valCustomPrompt = c.customPrompt;
        this.valOllamaUrl = c.ollamaUrl;
        this.valEmbedModel = c.embedModel;
        this.valChatPrefix = c.chatPrefix;
    }

    private void syncDrafts() {
        if (apiKeyBox != null) valApiKey = apiKeyBox.getValue();
        if (baseUrlBox != null) valBaseUrl = baseUrlBox.getValue();
        if (modelBox != null) valModel = modelBox.getValue();
        if (maxTokensBox != null) valMaxTokens = maxTokensBox.getValue();
        if (reasoningBox != null) valReasoning = reasoningBox.getValue();
        if (customPromptBox != null) valCustomPrompt = customPromptBox.getValue();
        if (ollamaUrlBox != null) valOllamaUrl = ollamaUrlBox.getValue();
        if (embedModelBox != null) valEmbedModel = embedModelBox.getValue();
        if (chatPrefixBox != null) valChatPrefix = chatPrefixBox.getValue();
    }

    @Override
    protected void init() {
        syncDrafts();
        clearWidgets();

        panelW = Math.min(400, width - 20);
        panelH = Math.min(340, height - 16);
        panelX = (width - panelW) / 2;
        panelY = (height - panelH) / 2;

        contentTop = panelY + 38;
        contentBottom = panelY + panelH - 44;
        totalContentH = SEC_H * 3 + ROW_H * 13 + 16;
        int maxScroll = Math.max(0, totalContentH - (contentBottom - contentTop));
        scrollY = Math.max(0, Math.min(scrollY, maxScroll));

        int pad = 14;
        int labelW = 94;
        int fieldX = panelX + pad + labelW + 8;
        int fieldW = panelW - pad * 2 - labelW - 8;

        int y = contentTop + 2 - scrollY;

        // Section 1: AI Provider
        y += SEC_H;
        CycleButton<Boolean> llmBtn = CycleButton.onOffBuilder(llmEnabled)
                .create(fieldX, y, fieldW, 20, Component.literal("AI Answers"), (btn, val) -> llmEnabled = val);
        addScrolled(llmBtn, y);
        y += ROW_H;

        int keyW = fieldW - 46;
        apiKeyBox = new EditBox(font, fieldX, y, keyW, 20, Component.literal("API Key"));
        apiKeyBox.setMaxLength(512);
        apiKeyBox.setValue(valApiKey);
        apiKeyBox.setFormatter((text, pos) -> showKey
                ? FormattedCharSequence.forward(text, Style.EMPTY)
                : FormattedCharSequence.forward("*".repeat(text.length()), Style.EMPTY));
        addScrolled(apiKeyBox, y);

        Button showKeyBtn = Button.builder(Component.literal(showKey ? "Hide" : "Show"), btn -> {
            showKey = !showKey;
            btn.setMessage(Component.literal(showKey ? "Hide" : "Show"));
        }).bounds(fieldX + keyW + 4, y, 42, 20).build();
        addScrolled(showKeyBtn, y);
        y += ROW_H;

        baseUrlBox = addBox(fieldX, y, fieldW, 256, "Base URL", valBaseUrl);
        y += ROW_H;

        modelBox = addBox(fieldX, y, fieldW, 128, "Model", valModel);
        y += ROW_H;

        CycleButton<String> apiModeBtn = CycleButton.<String>builder(Component::literal)
                .withValues("auto", "responses", "chat")
                .withInitialValue(apiMode)
                .create(fieldX, y, fieldW, 20, Component.literal("API Mode"), (btn, val) -> apiMode = val);
        addScrolled(apiModeBtn, y);
        y += ROW_H;

        CycleButton<String> webBtn = CycleButton.<String>builder(Component::literal)
                .withValues("auto", "on", "off")
                .withInitialValue(webSearchMode)
                .create(fieldX, y, fieldW, 20, Component.literal("Web Search"), (btn, val) -> webSearchMode = val);
        addScrolled(webBtn, y);
        y += ROW_H;

        maxTokensBox = addBox(fieldX, y, fieldW, 8, "Max Tokens", valMaxTokens);
        y += ROW_H;

        reasoningBox = addBox(fieldX, y, fieldW, 32, "Reasoning", valReasoning);
        reasoningBox.setHint(Component.literal("empty, low, medium, high"));
        y += ROW_H;

        customPromptBox = addBox(fieldX, y, fieldW, 300, "Custom Prompt", valCustomPrompt);
        customPromptBox.setHint(Component.literal("e.g. Always reply in Arabic"));
        y += ROW_H + 6;

        // Section 2: Local Search (Ollama)
        y += SEC_H;
        CycleButton<Boolean> autoIdxBtn = CycleButton.onOffBuilder(autoBuild)
                .create(fieldX, y, fieldW, 20, Component.literal("Auto-Index"), (btn, val) -> autoBuild = val);
        addScrolled(autoIdxBtn, y);
        y += ROW_H;

        ollamaUrlBox = addBox(fieldX, y, fieldW, 256, "Ollama URL", valOllamaUrl);
        y += ROW_H;

        embedModelBox = addBox(fieldX, y, fieldW, 128, "Embed Model", valEmbedModel);
        y += ROW_H + 6;

        // Section 3: Chat
        y += SEC_H;
        chatPrefixBox = addBox(fieldX, y, fieldW, 8, "Chat Prefix", valChatPrefix);
        chatPrefixBox.setHint(Component.literal("(empty = all chat messages)"));

        // Footer buttons (Test API, Save, Cancel)
        int footerY = panelY + panelH - 28;
        int innerW = panelW - pad * 2;
        int gap = 6;
        int btnW = (innerW - gap * 2) / 3;

        addRenderableWidget(Button.builder(Component.literal("Test API"), btn -> runApiTest())
                .bounds(panelX + pad, footerY, btnW, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Save"), btn -> saveAndClose())
                .bounds(panelX + pad + btnW + gap, footerY, btnW, 20).build());
        addRenderableWidget(Button.builder(CommonComponents.GUI_CANCEL, btn -> onClose())
                .bounds(panelX + pad + (btnW + gap) * 2, footerY, innerW - (btnW + gap) * 2, 20).build());
    }

    private void runApiTest() {
        syncDrafts();
        testStatus = "Testing API connection...";
        testStatusColor = 0xFDE047;
        final String u = valBaseUrl, k = valApiKey, m = valModel, mode = apiMode;
        AskHandler.submitQuick(() -> {
            String err = LlmClient.testConnection(u, k, m, mode);
            Minecraft.getInstance().execute(() -> {
                if (err == null) {
                    testStatus = "Connection OK! API & model responded.";
                    testStatusColor = 0x55FF88;
                } else {
                    testStatus = "Failed: " + ItemEntry.cut(err, 58);
                    testStatusColor = 0xFF7B7B;
                }
            });
        });
    }

    private <T extends net.minecraft.client.gui.components.AbstractWidget> void addScrolled(T w, int rowY) {
        boolean vis = rowY >= contentTop && (rowY + 20) <= contentBottom;
        w.visible = vis;
        w.active = vis;
        addRenderableWidget(w);
    }

    private EditBox addBox(int x, int y, int w, int maxLen, String label, String value) {
        EditBox box = new EditBox(font, x, y, w, 20, Component.literal(label));
        box.setMaxLength(maxLen);
        box.setValue(value);
        addScrolled(box, y);
        return box;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollDelta) {
        int maxScroll = Math.max(0, totalContentH - (contentBottom - contentTop));
        if (maxScroll > 0 && mouseX >= panelX && mouseX <= panelX + panelW
                && mouseY >= contentTop && mouseY <= contentBottom) {
            int next = Math.max(0, Math.min(maxScroll, scrollY - (int) (scrollDelta * 22)));
            if (next != scrollY) {
                scrollY = next;
                init();
                return true;
            }
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollDelta);
    }

    private void saveAndClose() {
        syncDrafts();
        Map<String, String> updates = new LinkedHashMap<>();
        String baseUrl = valBaseUrl.trim();
        String model = valModel.trim();
        String ollamaUrl = valOllamaUrl.trim();
        String embedModel = valEmbedModel.trim();
        updates.put("llm.enabled", Boolean.toString(llmEnabled));
        updates.put("llm.api_key", valApiKey.trim());
        updates.put("llm.base_url", baseUrl.isEmpty() ? "https://api.openai.com/v1" : baseUrl);
        updates.put("llm.model", model.isEmpty() ? "gpt-6-luna" : model);
        updates.put("llm.api_mode", apiMode);
        updates.put("llm.web_search", webSearchMode);
        updates.put("llm.max_output_tokens", valMaxTokens.trim().isEmpty() ? "1200" : valMaxTokens.trim());
        updates.put("llm.reasoning_effort", valReasoning.trim());
        updates.put("llm.custom_prompt", valCustomPrompt.trim());
        updates.put("index.auto_build", Boolean.toString(autoBuild));
        updates.put("ollama.url", ollamaUrl.isEmpty() ? "http://localhost:11434" : ollamaUrl);
        updates.put("ollama.embed_model", embedModel.isEmpty() ? "nomic-embed-text" : embedModel);
        updates.put("chat.prefix", valChatPrefix.trim());
        Config.save(updates);
        LlmClient.resetMode();
        onClose();
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);

        g.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, BORDER_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + panelH, BG_PANEL);
        g.fill(panelX, panelY, panelX + panelW, panelY + 2, ACCENT);

        int pad = 14;
        int labelRight = panelX + pad + 94;

        g.drawString(font, title, panelX + pad, panelY + 10, 0xFFFFFF, true);
        g.drawString(font, "config/aichatty.properties (scroll for more)", panelX + pad, panelY + 22, 0x8BA0B8, false);
        g.fill(panelX + pad, contentTop - 4, panelX + panelW - pad, contentTop - 3, 0x4438BDF8);
        g.fill(panelX + pad, contentBottom + 2, panelX + panelW - pad, contentBottom + 3, 0x3338BDF8);

        if (!testStatus.isEmpty()) {
            g.drawCenteredString(font, testStatus, panelX + panelW / 2, contentBottom + 5, testStatusColor);
        }

        int y = contentTop + 2 - scrollY;
        drawSection(g, "AI Provider", panelX + pad, y, panelW - pad * 2);
        y += SEC_H;
        drawLabel(g, "AI Answers", labelRight, y); y += ROW_H;
        drawLabel(g, "API Key", labelRight, y); y += ROW_H;
        drawLabel(g, "Base URL", labelRight, y); y += ROW_H;
        drawLabel(g, "Model", labelRight, y); y += ROW_H;
        drawLabel(g, "API Mode", labelRight, y); y += ROW_H;
        drawLabel(g, "Web Search", labelRight, y); y += ROW_H;
        drawLabel(g, "Max Tokens", labelRight, y); y += ROW_H;
        drawLabel(g, "Reasoning", labelRight, y); y += ROW_H;
        drawLabel(g, "Custom Prompt", labelRight, y); y += ROW_H + 6;

        drawSection(g, "Local Search (Ollama)", panelX + pad, y, panelW - pad * 2);
        y += SEC_H;
        drawLabel(g, "Auto-Index", labelRight, y); y += ROW_H;
        drawLabel(g, "Ollama URL", labelRight, y); y += ROW_H;
        drawLabel(g, "Embed Model", labelRight, y); y += ROW_H + 6;

        drawSection(g, "Chat", panelX + pad, y, panelW - pad * 2);
        y += SEC_H;
        drawLabel(g, "Chat Prefix", labelRight, y);

        int viewH = contentBottom - contentTop;
        if (totalContentH > viewH) {
            int barX = panelX + panelW - 6;
            int thumbH = Math.max(16, viewH * viewH / totalContentH);
            int maxScroll = totalContentH - viewH;
            int thumbY = contentTop + (viewH - thumbH) * scrollY / Math.max(1, maxScroll);
            g.fill(barX, contentTop, barX + 2, contentBottom, 0x33FFFFFF);
            g.fill(barX, thumbY, barX + 2, thumbY + thumbH, ACCENT);
        }

        for (var r : this.renderables) {
            r.render(g, mouseX, mouseY, partialTick);
        }
    }

    private void drawSection(GuiGraphics g, String text, int x, int y, int w) {
        if (y < contentTop - 2 || y + 12 > contentBottom) return;
        g.drawString(font, text, x, y + 3, ACCENT, true);
        int lineX = x + font.width(text) + 6;
        if (lineX < x + w) g.fill(lineX, y + 7, x + w, y + 8, 0x3338BDF8);
    }

    private void drawLabel(GuiGraphics g, String text, int rightX, int rowY) {
        if (rowY < contentTop || rowY + 20 > contentBottom) return;
        g.drawString(font, text, rightX - font.width(text), rowY + 6, 0xCBD5E1, false);
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
        }
    }
}
