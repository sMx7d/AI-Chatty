package com.itemsage;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** All messages to the player go through here. Safe to call from any thread, never throws. */
final class Chat {
    private Chat() {}

    /** Runs a message-building action; a failure here is logged, never thrown at the caller. */
    private static void safe(Runnable r) {
        try { r.run(); } catch (Throwable t) { Log.error("Chat output failed", t); }
    }

    static void send(Component c) {
        try {
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> {
                try { mc.gui.getChat().addMessage(c); } catch (Throwable t) { Log.error("Chat send failed", t); }
            });
        } catch (Throwable t) {
            Log.error("Chat send failed", t);
        }
    }

    private static MutableComponent prefix() {
        return Component.literal("[AI Chatty] ").withStyle(ChatFormatting.AQUA);
    }

    static void blank() { safe(() -> send(Component.literal(" "))); }

    static void info(String s) { safe(() -> send(prefix().append(Component.literal(s).withStyle(ChatFormatting.GRAY)))); }

    static void ok(String s) { safe(() -> send(prefix().append(Component.literal(s).withStyle(ChatFormatting.GREEN)))); }

    static void warn(String s) { safe(() -> send(prefix().append(Component.literal(s).withStyle(ChatFormatting.YELLOW)))); }

    static void indexReminder() {
        safe(() -> {
            MutableComponent btn = Component.literal(" [Scan & Index Now]").withStyle(Style.EMPTY
                    .withColor(ChatFormatting.GREEN).withBold(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aichatty index"))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                            Component.literal("Click to scan items and recipes (/aichatty index)"))));
            send(prefix()
                    .append(Component.literal("Item index is not loaded yet. Run /aichatty index when ready, or click:").withStyle(ChatFormatting.GRAY))
                    .append(btn));
        });
    }

    static void line(String s, ChatFormatting f) { safe(() -> send(Component.literal(s).withStyle(f))); }

    static void echoQuestion(String q) {
        safe(() -> send(Component.literal("You: " + q).withStyle(ChatFormatting.ITALIC, ChatFormatting.GRAY)));
    }

    static void error(ItemSageException e) {
        safe(() -> {
            send(prefix().append(Component.literal("Problem: " + e.kind.title).withStyle(ChatFormatting.RED)));
            if (!e.detail.isBlank()) {
                send(Component.literal("  " + ItemEntry.cut(e.detail, 220)).withStyle(ChatFormatting.YELLOW));
            }
            send(Component.literal("  " + e.kind.hint).withStyle(ChatFormatting.GRAY));
        });
    }

    /** Click opens the item's crafting recipe (in JEI if installed, or in chat); shift-click puts the ID in your chat box. */
    static MutableComponent idComponent(String id) {
        return itemLink(id, id);
    }

    static MutableComponent itemLink(String displayText, String id) {
        boolean jei = JeiGate.loaded();
        Style st = Style.EMPTY.withColor(ChatFormatting.AQUA).withUnderlined(true).withInsertion(id)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aichatty jei " + id))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(
                        id + "\nClick: show crafting recipe" + (jei ? " (JEI)" : "") + "\nShift+click: put the ID in your chat box")));
        return Component.literal(displayText).withStyle(st);
    }

    private static MutableComponent listButton(String id) {
        Style st = Style.EMPTY.withColor(ChatFormatting.YELLOW).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aichatty list add " + id))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal("Pin the ingredients to your HUD shopping list")));
        return Component.literal(" [+List]").withStyle(st);
    }

    private static MutableComponent usesButton(String id) {
        Style st = Style.EMPTY.withColor(ChatFormatting.LIGHT_PURPLE).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aichatty uses " + id))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal("Show what you can craft using this item")));
        return Component.literal(" [Uses]").withStyle(st);
    }

    /** [Craft], [+List], and [Uses] buttons for an item, as one component. */
    private static MutableComponent buttons(ItemEntry e) {
        MutableComponent b = Component.literal("");
        if (!e.craftIds.isEmpty()) b.append(craftButton(e.id));
        if (!e.recipeIds.isEmpty()) b.append(listButton(e.id));
        if (e.usedInCount > 0) b.append(usesButton(e.id));
        return b;
    }

    /** Shows what recipes use an item right in chat (fallback when JEI is not installed). */
    static void itemUsesCard(ItemEntry e) {
        safe(() -> {
            blank();
            send(Component.literal(e.name + " — Used In (" + e.usedInCount + " recipes): ").withStyle(ChatFormatting.LIGHT_PURPLE, ChatFormatting.BOLD)
                    .append(idComponent(e.id)));
            if (e.usedIn.isEmpty()) {
                line("  Not used in any known recipes.", ChatFormatting.GRAY);
            } else {
                for (String u : e.usedIn) line("  \u2022 " + u, ChatFormatting.WHITE);
                if (e.usedInCount > e.usedIn.size()) {
                    line("  ...and " + (e.usedInCount - e.usedIn.size()) + " more recipes.", ChatFormatting.GRAY);
                }
            }
            blank();
        });
    }

    static void modChoice(String name, String modId) {
        safe(() -> send(Component.literal("  - " + name + " (" + modId + ")").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aichatty mod " + modId))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal("Click to write a guide for this mod"))))));
    }

    /** Facts we already know locally about an item (no AI). */
    static void itemCard(ItemEntry e) {
        safe(() -> {
            blank();
            send(prefix().append(Component.literal(e.name).withStyle(ChatFormatting.GREEN, ChatFormatting.BOLD))
                    .append(Component.literal("  " + e.mod + "  ").withStyle(ChatFormatting.GRAY)).append(idComponent(e.id)).append(buttons(e)));
            if (!e.tags.isEmpty()) {
                send(Component.literal("  Tags: " + String.join(", ", e.tags.subList(0, Math.min(4, e.tags.size())))).withStyle(ChatFormatting.DARK_GRAY));
            }
            if (!e.madeFrom.isEmpty()) send(Component.literal("  Made from: " + e.madeFrom.get(0)).withStyle(ChatFormatting.GRAY));
        });
    }

    /** "You're missing ..." message with a pin-to-HUD button. */
    static void missing(String text, ItemEntry e) {
        safe(() -> send(prefix().append(Component.literal(text).withStyle(ChatFormatting.YELLOW)).append(listButton(e.id))));
    }

    private static MutableComponent craftButton(String id) {
        Style st = Style.EMPTY.withColor(ChatFormatting.GREEN).withBold(true)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aichatty craft " + id))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                        Component.literal("Click to craft it (uses ingredients from your inventory)")));
        return Component.literal(" [Craft]").withStyle(st);
    }

    /** Plain search results (used when the AI is off or failed). */
    static void results(Searcher.Result r) {
        safe(() -> {
            blank();
            if (r.hits.isEmpty()) {
                warn("No matching items found. Try different words.");
            } else {
                info("Best matches:");
                int n = 1;
                for (ItemEntry e : r.hits) {
                    MutableComponent l = Component.literal(" " + n++ + ". ").withStyle(ChatFormatting.DARK_GRAY)
                            .append(Component.literal(e.name).withStyle(ChatFormatting.GREEN))
                            .append(Component.literal(" (" + e.mod + ") ").withStyle(ChatFormatting.GRAY))
                            .append(idComponent(e.id));
                    l.append(buttons(e));
                    send(l);
                }
            }
            if (r.warning != null) warn(r.warning);
            blank();
        });
    }

    /**
     * Receives the AI answer piece by piece and prints every finished line right away,
     * rendered as markdown, with blank-line spacing and [Craft] / [+List] buttons next to items.
     */
    static final class Stream {
        private final Searcher s;
        private final StringBuilder buf = new StringBuilder();
        private final Set<String> buttons = new LinkedHashSet<>();
        private boolean inCode;
        private boolean lastWasBlank = true;
        volatile int printed;

        Stream(Searcher s) { this.s = s; }

        void delta(String d) {
            buf.append(d);
            int nl;
            while ((nl = buf.indexOf("\n")) >= 0) {
                String line = buf.substring(0, nl);
                buf.delete(0, nl + 1);
                emit(line);
            }
        }

        void finish() {
            if (buf.length() > 0) {
                String rest = buf.toString();
                buf.setLength(0);
                emit(rest);
            }
            if (printed > 0 && !lastWasBlank) {
                blank();
                lastWasBlank = true;
            }
        }

        private void emit(String line) {
            safe(() -> {
                String tl = line.strip();
                if (tl.startsWith("```")) { inCode = !inCode; return; }
                if (tl.isEmpty()) {
                    if (printed > 0 && !lastWasBlank) {
                        blank();
                        lastWasBlank = true;
                    }
                    return;
                }
                MutableComponent c;
                List<String> ids = new ArrayList<>();
                boolean header = !inCode && Markdown.isHeader(line);
                if (inCode) c = Component.literal("  " + Markdown.stripLinks(line)).withStyle(ChatFormatting.GRAY);
                else c = Markdown.render(line, s, ids);
                if (c == null) return;
                if (printed == 0) {
                    blank();
                } else if (header && !lastWasBlank) {
                    blank();
                }
                if (s != null) {
                    for (String id : ids) {
                        if (buttons.size() >= 4) break;
                        ItemEntry e = s.get(id);
                        if (e != null && !e.recipeIds.isEmpty() && buttons.add(id)) c.append(buttons(e));
                    }
                }
                printed++;
                lastWasBlank = false;
                send(c);
            });
        }
    }
}
