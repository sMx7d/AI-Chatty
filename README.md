# AI Chatty
**Stop alt-tabbing to wikis. Turn any modpack into a guided adventure.**

**AI Chatty** is a fast, modpack-aware AI companion built into **Minecraft 1.21.1 (NeoForge)**. It sees your real mods, recipes, quests, keybinds, inventory, and open containers—giving you instant, zero-guesswork answers right inside your chat and HUD.

---

## AI & Modpack Intelligence
- **Modpack-Aware Chat** — Ask anything in any language via `/ask` or `!`, grounded in your actual installed mods, recipes, inventory, and open chest/machine (with optional `web:` search).
- **Multi-Provider API Support** — Works with both **OpenAI Responses API** (`/responses`) and **OpenAI-compatible Chat Completions** (`/chat/completions` — OpenRouter, Groq, DeepSeek, LM Studio, etc.) with automatic fallback (`llm.api_mode=auto|responses|chat`).
- **Stuck Diagnosis (`stuck:`)** — Scans your gear, open container, dimension, biome, quests, goals, and unlocked recipes to show your exact next move.
- **Instant Mod Guides** — Run `/aichatty mod <name>` for a crisp beginner guide to any mod in your pack (with smart tab autocomplete).
- **Quest & Keybind Lookup** — Reads your **FTB Quests**, advancements, and every vanilla/modded keybinding in your Controls menu.
- **AI Chat History GUI (`Alt+H`)** — Scrollable, searchable history window for all your past questions and full AI answers, with a quick-ask bar inside.

## Crafting & Inventory Tools
- **Clickable Item Recipes & `[Uses]`** — Every item name or ID the AI mentions is clickable (supports plurals and single-word items like `Furnace` or `Piston`). Opens recipes in **JEI** or shows recipe/`[Uses]` cards directly in chat.
- **One-Click Crafting** — Click **`[Craft]`** in chat (or `/aichatty craft`) and use the **`AI Chatty: Craft`** button in your Crafting Table. Automatically checks ingredients and clears the button once crafted.
- **Shopping Lists GUI (`Alt+L`) & Raw Breakdown** — Pin each item with **`[+List]`** as its own separate, persistent HUD card (`aichatty/shopping_lists.json`). Adjust craft counts (`-`/`+`), delete individual lists, toggle **Direct / Raw** recursive material breakdown, or hide the HUD.
- **Instant Identify (`Alt+G`)** — Hold an item, aim at a block, or hover any inventory/JEI slot to instantly learn what it is and how to use it.
- **Copy Any Item ID (`Alt+C`)** — Copy the exact registry ID of any hovered inventory/JEI slot, held item, or targeted block with a live toast popup.

## Goals & HUD
- **Permanent Goals Board (`Alt+O`)** — Add, edit, check off, filter (`All / Active / Done`), and delete goals saved permanently in `aichatty/goals.json`. Active goals automatically tailor every AI answer.
- **HUD Visibility Toggles** — Show or hide the **Goals HUD** (top-right, auto-shifts below potion effect icons) and **Shopping Lists HUD** (top-left) anytime.

## Performance, Search & Control
- **Hybrid Local Search + Fast Item Cache** — Combines BM25 + fuzzy matching with optional **Ollama** embeddings, plus a modpack-fingerprinted `items_cache.json` for instant reloads.
- **On-Demand Indexing & Request Cancel** — Auto-index is **off by default** with a clickable **`[Scan & Index Now]`** reminder on join; cancel scanning/indexing with `/aichatty stop` or cancel a hung AI request with `/aichatty cancel`.
- **In-Game Settings GUI** — Organized menu at `Mods → AI Chatty → Config` featuring a live **`Test API`** button, `API Mode`, `Max Tokens`, `Reasoning`, and **`Custom Prompt`** settings.
- **Cost Guard & Privacy** — Local explanation cache, live `/aichatty cost` tracker, and enhanced API key redaction (`Bearer`, `sk-`, `gsk-`, `xai-`, `or-`, `AIza`) in logs.

---

## Quick Controls
| Action | Key / Command |
| :--- | :--- |
| Ask AI / Cancel Request | `!question` or `/ask <question>` · `/aichatty cancel` |
| Identify Item / Block | `Alt+G` |
| Copy Item ID | `Alt+C` |
| Goals Board GUI | `Alt+O` or `/aichatty goal gui` |
| Shopping Lists GUI | `Alt+L` or `/aichatty list gui` |
| AI Chat History GUI | `Alt+H` or `/aichatty history` |
| Scan / Stop Indexing | `/aichatty index` · `/aichatty stop` |
| Item Uses | `/aichatty uses <item>` |
| Mod Guide | `/aichatty mod <name>` |
| API Cost Report | `/aichatty cost` |

## Requirements
- **Minecraft:** `1.21.1`
- **Loader:** **NeoForge** `21.1+`
- **Environment:** Client-only
- **Java:** `21`
- **Optional Integrations:** [JEI](https://www.curseforge.com/minecraft/mc-mods/jei), [FTB Quests](https://www.curseforge.com/minecraft/mc-mods/ftb-quests-forge)

## License
[MIT License](LICENSE) — Copyright (c) 2026 Sloomy
