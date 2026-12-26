package com.itemsage;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns one line of light markdown into a styled Minecraft chat line. */
final class Markdown {
    private static final Pattern HEADER = Pattern.compile("^\\s*#{1,6}\\s+(.*)$");
    private static final Pattern BULLET = Pattern.compile("^(\\s*)[-*+]\\s+(.*)$");
    private static final Pattern NUMBER = Pattern.compile("^(\\s*)(\\d+)[.)]\\s+(.*)$");
    private static final Pattern QUOTE = Pattern.compile("^\\s*>\\s?(.*)$");
    private static final Pattern RULE = Pattern.compile("^\\s*([-*_]\\s*){3,}$");
    private static final Pattern TABLE_SEP = Pattern.compile("^\\s*\\|?[\\s:|-]+\\|?\\s*$");
    private static final Pattern INLINE = Pattern.compile(
            "\\*\\*(.+?)\\*\\*|`([^`]+)`|(?<![\\w*])\\*([^*\\s][^*]*?)\\*(?![\\w*])");
    private static final Pattern PAREN_MD_LINK = Pattern.compile("\\(\\s*\\[[^\\]]*\\]\\(\\s*(?:https?://|www\\.)[^)]+\\)\\s*\\)");
    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]*)\\]\\(\\s*(?:https?://|www\\.)[^)]+\\)");
    private static final Pattern RAW_URL = Pattern.compile("(?i)(?:https?://|www\\.)\\S+");
    private static final Pattern DOMAIN_ONLY = Pattern.compile("(?i)^(?:https?://)?(?:www\\.)?[a-z0-9-]+(?:\\.[a-z0-9-]+)+(?:/\\S*)?$");
    static final Pattern ID = Pattern.compile("(?<![a-z0-9_.:/-])[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Set<String> COMMON_WORDS = Set.of(
            "air", "water", "lava", "fire", "light", "ice", "snow", "sand", "dirt", "stone", "wood", "glass",
            "book", "paper", "map", "clock", "door", "bed", "bowl", "chest", "cake", "bread", "apple", "egg",
            "milk", "bone", "coal", "clay", "gold", "iron", "copper", "lead", "sign", "boat", "rail", "bow",
            "arrow", "stick", "string", "oil", "seed", "wheat", "sugar", "wool", "leather", "feather", "flint");

    private Markdown() {}

    static boolean isHeader(String raw) {
        return raw != null && HEADER.matcher(raw.stripTrailing()).matches();
    }

    /** Strips all web URLs, markdown links, and inline citation parentheses. */
    static String stripLinks(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String s = PAREN_MD_LINK.matcher(raw).replaceAll("");
        Matcher m = MD_LINK.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String label = m.group(1).trim();
            String repl = (label.isEmpty() || DOMAIN_ONLY.matcher(label).matches()) ? "" : Matcher.quoteReplacement(label);
            m.appendReplacement(sb, repl);
        }
        m.appendTail(sb);
        s = RAW_URL.matcher(sb.toString()).replaceAll("");
        s = s.replaceAll("\\(\\s*[,;:\\s-]*\\)", "");
        s = s.replaceAll("\\[\\s*\\]", "");
        s = s.replaceAll("[ \\t]{2,}", " ");
        s = s.replaceAll(" +([.,;:!?])", "$1");
        return s;
    }

    /** Returns null for lines that should not be shown (rules, table separators, link-only lines). Fills ids with item IDs found. */
    static MutableComponent render(String raw, Searcher s, List<String> ids) {
        String t = stripLinks(raw).stripTrailing();
        if (t.isBlank()) return null;
        if (RULE.matcher(t).matches()) return null;
        MutableComponent out = Component.literal("");
        Style white = Style.EMPTY.withColor(ChatFormatting.WHITE);

        Matcher m = HEADER.matcher(t);
        if (m.matches()) {
            inline(out, m.group(1), Style.EMPTY.withColor(ChatFormatting.GOLD).withBold(true), s, ids);
            return out;
        }
        m = BULLET.matcher(t);
        if (m.matches()) {
            out.append(Component.literal(m.group(1) + " \u2022 ").withStyle(Style.EMPTY.withColor(ChatFormatting.DARK_GRAY)));
            inline(out, m.group(2), white, s, ids);
            return out;
        }
        m = NUMBER.matcher(t);
        if (m.matches()) {
            out.append(Component.literal(m.group(1) + " " + m.group(2) + ". ").withStyle(Style.EMPTY.withColor(ChatFormatting.GOLD)));
            inline(out, m.group(3), white, s, ids);
            return out;
        }
        m = QUOTE.matcher(t);
        if (m.matches()) {
            inline(out, m.group(1), Style.EMPTY.withColor(ChatFormatting.GRAY).withItalic(true), s, ids);
            return out;
        }
        if (t.startsWith("|")) {
            if (TABLE_SEP.matcher(t).matches()) return null;
            t = t.replaceAll("^\\|\\s*|\\s*\\|\\s*$", "").replaceAll("\\s*\\|\\s*", "   ");
        }
        inline(out, t, white, s, ids);
        return out;
    }

    private static void inline(MutableComponent out, String text, Style base, Searcher s, List<String> ids) {
        Matcher m = INLINE.matcher(text);
        int last = 0;
        while (m.find()) {
            plain(out, text.substring(last, m.start()), base, s, ids);
            if (m.group(1) != null) {
                String bold = m.group(1);
                ItemEntry byName = s == null ? null : s.findByName(bold.trim());
                if (byName != null) {
                    out.append(Chat.itemLink(bold, byName.id));
                    ids.add(byName.id);
                } else {
                    plain(out, bold, base.withBold(true).withColor(ChatFormatting.GREEN), s, ids);
                }
            } else if (m.group(2) != null) {
                String code = m.group(2).trim();
                ItemEntry byId = s == null ? null : s.get(code);
                ItemEntry byName = (byId == null && s != null) ? s.findByName(code) : null;
                if (byId != null) {
                    out.append(Chat.idComponent(code));
                    ids.add(code);
                } else if (byName != null) {
                    out.append(Chat.itemLink(code, byName.id));
                    ids.add(byName.id);
                } else {
                    out.append(Component.literal(code).withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)));
                }
            } else {
                plain(out, m.group(3), base.withItalic(true), s, ids);
            }
            last = m.end();
        }
        plain(out, text.substring(last), base, s, ids);
    }

    /** Plain text: any known item ID inside becomes a click-to-copy link. */
    private static void plain(MutableComponent out, String text, Style style, Searcher s, List<String> ids) {
        if (text.isEmpty()) return;
        Matcher m = ID.matcher(text);
        int last = 0;
        while (m.find()) {
            String id = m.group();
            int end = m.end();
            while (id.endsWith(".") || id.endsWith("/")) { id = id.substring(0, id.length() - 1); end--; }
            if (s == null || s.get(id) == null) continue;
            appendWithItemNames(out, text.substring(last, m.start()), style, s, ids);
            out.append(Chat.idComponent(id));
            ids.add(id);
            last = end;
        }
        appendWithItemNames(out, text.substring(last), style, s, ids);
    }

    /** Matches item names (1-4 words, including plurals) in plain text and makes them clickable. */
    private static void appendWithItemNames(MutableComponent out, String text, Style style, Searcher s, List<String> ids) {
        if (text.isEmpty()) return;
        if (s == null) {
            out.append(Component.literal(text).withStyle(style));
            return;
        }
        int len = text.length();
        int i = 0;
        int last = 0;
        while (i < len) {
            if (!Character.isLetterOrDigit(text.charAt(i))) { i++; continue; }
            int[] wordStarts = new int[4];
            int[] wordEnds = new int[4];
            int words = 0;
            int pos = i;
            while (pos < len && words < 4) {
                while (pos < len && text.charAt(pos) == ' ') pos++;
                if (pos >= len || !Character.isLetterOrDigit(text.charAt(pos))) break;
                int ws = pos;
                while (pos < len && (Character.isLetterOrDigit(text.charAt(pos)) || text.charAt(pos) == '\'' || text.charAt(pos) == '-')) pos++;
                wordStarts[words] = ws;
                wordEnds[words] = pos;
                words++;
                if (pos < len && text.charAt(pos) != ' ') break;
            }
            if (words == 0) { i++; continue; }
            String firstWord = text.substring(wordStarts[0], wordEnds[0]);
            ItemEntry matched = null;
            int matchedEnd = -1;
            if (s.hasFirstWord(firstWord)) {
                for (int w = words; w >= 2; w--) {
                    String candidate = text.substring(i, wordEnds[w - 1]);
                    ItemEntry e = s.findByName(candidate);
                    if (e != null) {
                        matched = e;
                        matchedEnd = wordEnds[w - 1];
                        break;
                    }
                }
                // Also match capitalized single-word item names (e.g. Furnace, Piston, Hopper) while skipping common English words
                if (matched == null && Character.isUpperCase(firstWord.charAt(0)) && firstWord.length() >= 4
                        && !COMMON_WORDS.contains(firstWord.toLowerCase(Locale.ROOT))) {
                    ItemEntry e = s.findByName(firstWord);
                    if (e != null && (!e.craftIds.isEmpty() || !e.recipeIds.isEmpty())) {
                        matched = e;
                        matchedEnd = wordEnds[0];
                    }
                }
            }
            if (matched != null) {
                if (i > last) out.append(Component.literal(text.substring(last, i)).withStyle(style));
                out.append(Chat.itemLink(text.substring(i, matchedEnd), matched.id));
                ids.add(matched.id);
                last = matchedEnd;
                i = matchedEnd;
            } else {
                i = wordEnds[0];
            }
        }
        if (last < len) out.append(Component.literal(text.substring(last)).withStyle(style));
    }
}
