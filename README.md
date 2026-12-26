# AI Chatty
**Stop alt-tabbing to wikis. Turn any modpack into a guided adventure.**

**AI Chatty** is a fast, modpack-aware AI companion built into **Minecraft 1.21.1 (NeoForge)**. It sees your real mods, recipes, quests, keybinds, and inventory—giving you instant, zero-guesswork answers right inside your chat and HUD.

---

## AI & Modpack Intelligence
- **Modpack-Aware Chat** — Ask anything in any language via `/ask` or `!`, grounded in your actual installed mods, recipes, and inventory (with optional `web:` search).
- **Stuck Diagnosis (`stuck:`)** — Scans your gear, dimension, biome, quests, goals, and unlocked recipes to show your exact next move.
- **Instant Mod Guides** — Run `/aichatty mod <name>` for a crisp beginner guide to any mod in your pack (with tab autocomplete).
- **Quest & Keybind Lookup** — Reads your **FTB Quests**, advancements, and every vanilla/modded keybinding in your Controls menu.

## Crafting & Inventory Tools
- **Clickable Item Recipes** — Every item name or ID the AI mentions is clickable: opens its recipe in **JEI** or shows its recipe card in chat.
- **One-Click Crafting** — Click **`[Craft]`** in chat (or `/aichatty craft`) and use the **`AI Chatty: Craft`** button in your Crafting Table to craft straight from your inventory.
- **Separate Shopping Lists** — Click **`[+List]`** to pin each item as its own clean, unmerged HUD card that tracks materials live and alerts you when ready.
- **Instant Identify (`Alt+G`)** — Hold an item, aim at a block, or hover any inventory/JEI slot to instantly learn what it is and how to use it.
- **Copy Any Item ID (`Alt+C`)** — Copy the exact registry ID of any hovered inventory/JEI slot, held item, or targeted block with a live toast popup.

## Goals & HUD
- **Permanent Goals Board (`Alt+O`)** — Add, check off, and delete goals saved permanently in `aichatty/goals.json`. Active goals automatically tailor every AI answer.
- **HUD Visibility Toggle** — Show or hide the top-right **Goals HUD** anytime from the Goals GUI or `/aichatty goal hud`.
- **Clean In-Game Overlays** — Separate framed cards for shopping lists (top-left), active goals (top-right), and action popups (top-center).

## Performance, Search & Control
- **Hybrid Local Search** — Combines BM25 + fuzzy matching with optional **Ollama** embeddings for accurate, zero-hallucination item lookup.
- **On-Demand Indexing** — Auto-index is **off by default** and shows a clickable **`[Scan & Index Now]`** reminder on join; cancel anytime with `/aichatty stop`.
- **In-Game Settings GUI** — Organized config menu at `Mods → AI Chatty → Config` (AI Provider, Local Search, and Chat sections).
- **Cost Guard & Privacy** — Local explanation cache, live `/aichatty cost` tracker, and automatic API key redaction in logs.

---

## Quick Controls
| Action | Key / Command |
| :--- | :--- |
| Ask AI | `!question` or `/ask <question>` |
| Identify Item / Block | `Alt+G` |
| Copy Item ID | `Alt+C` |
| Goals Board GUI | `Alt+O` or `/aichatty goal gui` |
| Scan / Stop Indexing | `/aichatty index` · `/aichatty stop` |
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
