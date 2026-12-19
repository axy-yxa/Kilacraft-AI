<div align="center">

[English](README.md) · [中文](README.zh.md)

# Kilacraft-AI

**The first plugin that gives every server an AI agent that understands you better the more you use it**

[![GitHub Tag](https://img.shields.io/github/v/tag/axy-yxa/Kilacraft-AI?label=Release&color=blue)](https://github.com/axy-yxa/Kilacraft-AI/tags)
[![License](https://img.shields.io/badge/License-MIT-green)](LICENSE)
[![Discord](https://img.shields.io/badge/Discord-Join-5865F2?logo=discord&logoColor=white)](https://discord.gg/nNmhcZHDxr)
[![GitHub](https://img.shields.io/badge/GitHub-Kilacraft--AI-blue?logo=github)](https://github.com/axy-yxa/Kilacraft-AI)

</div>

---

## ✨ v3.0.0 Highlights

- **Self-checking answer quality**: after executing a task the AI checks its results — wrong answers trigger automatic retries with new parameters/plans, operations never run twice, interrupted tasks resume in the next chat
- **Visual conversation panel (client mod)**: an optional DeepSeek-style chat UI where the AI's reasoning, skill executions and verdicts are fully visible → [Kilacraft-UI repository](https://gitee.com/zm_mmm/kilacraft-ui)
- **Execution trace persistence**: every reply's reasoning chain, skill executions and verdict conclusions are stored — replay "what the AI actually did" anytime

> Full version history: [Changelog](./doc/en/Changelog.md).

---

## Features

**Core**

| | Feature | Description |
|:---:|:---|:---|
| 🤖 | AI Engine | LLM intent recognition · Multi-step task planning & execution · Self-checking answer quality · 5 output carriers · Streaming output · Public broadcast |
| 🖥️ | Visual Panel | Client mod (separate repo) · Chat bubbles · Reasoning/execution visualization · Command palette · Conversation sharing as books |
| 🔍 | Bukkit API | 71 read-only APIs (5 skills) · Multi-step data passing · Fine-grained permissions |
| 🌐 | Web Access | Web search (10 providers) · Web fetch (SSRF triple protection) · Real-time info beyond training data |
| 💰 | Economy | GlobalMarketPlus integration · Natural language balance/price queries · AI-powered trading (sell/buy/transfer/auction) |
| 🎮 | CMI Integration | Teleport (home/warp/TPA) · Enhanced player info (playtime/AFK/vanish/online list) |
| 📊 | Vanilla Stats | 82 statistics query · Internal enum registry · Distance/time auto-conversion |
| 🔧 | Command Execution | Execute commands as player · Inherits permissions · Command knowledge base + per-player permission filtering |
| 🎨 | Sound & Particles | AI-triggered sounds/particles · Only caller perceives · YAML-driven config |

**Intelligence**

| | Feature | Description |
|:---:|:---|:---|
| 🧠 | Player Profile | 8-dimension behavioral analysis · Incremental updates · Historical snapshots · Dynamic prompt injection |
| 🕸️ | Social Relations | Private message/TPA/skill interaction tracking · Diminishing incremental strength · Friend milestone cross-promotion |
| 👋 | Smart Greetings | Personalized login greetings · Three-category aggregation (own events/friend dynamics/session highlights) · New version reminder |
| 🎭 | Personalization | Multi-personality system · RAG knowledge enhancement (HanLP + BM25 + Embedding) · Custom dictionary |
| 🛰️ | Live State Awareness | AI senses your position/health/equipment/world/weather automatically — no need to repeat yourself |
| 🔔 | Player Watch | Condition watch + 11 event types · Cross-player online/offline subscription · Notification only, no auto-actions |
| 💡 | Chat Suggestions | Clickable follow-up questions after replies · Generated from multi-turn history + available skills |
| 🏥 | Server Admin | Spark + AI diagnostics · Player behavior analysis · Audit logs · Discord/DingTalk alerts |

**Infrastructure**

| | Feature | Description |
|:---:|:---|:---|
| 💾 | Data Persistence | Conversations/profiles/social/events/audit persisted · Execution trace replay · H2 zero-config / MySQL hot-swap |
| 🔌 | SPI Extension | Third-party Skill registration · Plugin command mode · Global Skill registry |
| 🛡️ | Security | Non-cooperative value scanning · Cross-player ops blocked · Skill permission pre-filter · WebFetch SSRF triple protection |
| 📈 | Usage Governance | `/kila usage` stats · `/kila cache` cache-hit rate · LLM budget circuit breaker |

## Quick Start

**1.** Download [Kilacraft-AI-3.0.0.jar](https://github.com/axy-yxa/Kilacraft-AI/releases) and place it in `plugins/`

**2.** Edit `plugins/Kilacraft-AI/llm.yml` with your API key:

```yaml
llm:
  api_url: "https://api.deepseek.com/v1/chat/completions"
  api_key: "your-api-key"
  model: "deepseek-v4-flash"
```

**3.** Restart the server, then test with `/ai Hello`

> Supports all OpenAI-compatible APIs — DeepSeek / Zhipu AI / Moonshot / SiliconFlow (China) · OpenAI / Groq / Gemini / OpenRouter / OrcaRouter (International). Just change `api_url` and `model`.

## Examples

```
Player: How much is diamond?
  AI: Diamond current price: $100.00/item (15 in stock)

Player: Check today's plugin updates and recommend some fun mods
  AI: (after web search) Here's what came out today...

Player: Notify me when Steve comes online
  AI: Sure, I'll let you know when Steve comes online.
  🔔 Steve is online!

Player: Remind me when my iron ingots reach 64
  AI: Sure, I'll keep an eye on your iron ingots.
  🔔 You now have 64 iron ingots!
```

## Compatibility

| Minecraft | Java | Server | Status |
|---|---|---|---|
| 1.16.5 | 17+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |
| 1.17 - 1.19 | 17+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |
| 1.20 - 1.21.x | 21+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |
| 26.x | 25+ | Paper / Purpur / Leaf / Folia / Lophine / Mohist | ✅ |

> **Client mod** (optional): currently supports 1.21.11 (development-verified); the official support matrix ships with the mod release — see the [Kilacraft-UI repository](https://gitee.com/zm_mmm/kilacraft-ui). Players without the mod get the exact native experience.
> Optional dependencies: MythicMobs 5.12+ (NPC placeholders) · GlobalMarketPlus 1.3.8+ (economy) · CMI (teleport/query) · Spark (performance analysis, Paper 1.21+ etc. have it built-in) · Vault (multi-currency)
> Features auto-disable when plugins are missing — core chat remains unaffected.

## Skills

| Category | Capabilities | Dependency |
|:---:|:---|:---:|
| **Bukkit API** | 71 read-only interfaces, split into 5 skills: player info/status/inventory, world info, server info | None |
| **Vanilla Stats** | 82 vanilla cumulative stat queries, internal enum registry, auto unit conversion | None |
| **Global Market** | Search/list/collect/buy-order/delist/transfer/auction/bulk-sell/bulk-buy (9 operations) | GlobalMarketPlus |
| **CMI Integration** | 5 queries (home/warp/player info/kits/online list) + 3 teleports | CMI |
| **Web Search** | Real-time search (10 providers, auto-routed by server language, up to 5 sub-searches) | Provider API Key |
| **Web Fetch** | Fetch a URL's content and answer questions, zero config, SSRF triple protection | None |
| **Player Watch** | Condition watch + 11 event types, natural language creation, notification only | None |
| **Online Subscription** | Subscribe to friends' online/offline notifications (5 per player) | None |
| **Utility** | Timed delay, proactive notification, server-wide broadcast | None |
| **Command Execution** | Execute commands as player, inherits permissions, command knowledge base (default: all players) | None |
| **Sound & Particles** | AI-triggered sounds/particles, only caller perceives | None |
| **Server Admin** | Health monitoring, player analysis, audit logs | Spark (optional) |

## Commands

| Command | Permission | Description |
|---|---|---|
| `/kila <message>` | None | Chat with AI (`/kilacraft`, `/ai`, `/zm` all work) |
| `/kila chat` | None | Toggle continuous chat mode |
| `/kila clear [player]` | `kilacraft.clear.self` / `kilacraft.clear.other` | Clear chat history |
| `/kila reload` | `kilacraft.reload` | Reload config and language files |
| `/kila knowledge reload` | `kilacraft.knowledge` | Reload knowledge base |
| `/kila personalities reload` | `kilacraft.personalities` | Reload personality config |
| `/kila suggestion [on\|off\|status]` | None | Toggle/view chat suggestions (default on) |
| `/kila share [rounds]` | `kilacraft.share` | Share recent conversation as a written book (default: last round) |
| `/kila tasks` | `kilacraft.tasks` | View scheduled task status (default OP) |
| `/kila usage [player\|all] [1d/3d/7d/30d]` | `kilacraft.query.self` / `kilacraft.usage.other` | AI usage stats (turns / skill calls / top skills) |
| `/kila history [player] [page] [-f]` | `kilacraft.query.self` / `kilacraft.history.other` | Conversation history (-f: full, no truncation) |
| `/kila memory [player]` | `kilacraft.query.self` / `kilacraft.memory.other` | Player profile & 8-dimension analysis |
| `/kila skills [page]` | None | List available skills |
| `/kila run <skill> <prompt>` | Per-skill | Force-execute a skill, skipping intent recognition (player only) |
| `/kila doctor` | `kilacraft.admin.info` | 17-item config self-diagnostic |
| `/kila cache [reset]` | `kilacraft.admin.cache` | View LLM cache-hit rate stats (default OP) |
| `/kila about` | `kilacraft.admin.info` | Version & update check |
| `/kila profile start [seconds]` | `kilacraft.admin.health` | Start manual profiling (30-120s) |
| `/kila profile status` | `kilacraft.admin.health` | View profiling status |
| `/kila profile stop` | `kilacraft.admin.health` | Abort profiling and discard data |
| `/kila notify test` | `kilacraft.admin.health` | Test external notification channels |
| `/kila plugins <personality> <message> <UUID> [callback]` | Console | Third-party plugin integration |

## Documentation

| Document | Description |
|---|---|
| [Document Index](./doc/en/Document%20Index.md) | Quick entry to all documentation |
| [Server Owner Guide](./doc/en/Server%20Owner%20Guide.md) | Feature overview & quick start |
| [Admin Features Guide](./doc/en/Admin%20Features%20Guide.md) | Health monitoring / Player analysis / Audit logs |
| [Changelog](./doc/en/Changelog.md) | Version history |
| [Built-in Skills and Events Capability List](./doc/en/Built-in%20Skills%20and%20Events%20Capability%20List.md) | 20 skills + 11 event types + 71 API field references |
| [Database and Persistence Guide](./doc/en/Database%20and%20Persistence%20Configuration%20Guide.md) | H2/MySQL and data persistence |
| [Lifecycle and Hooks Technical Documentation](./doc/en/Lifecycle%20and%20Hooks%20Technical%20Documentation.md) | Request lifecycle & three-layer hooks (third-party developers) |
| [Personality Guide](./doc/en/Personality%20System%20Guide.md) | AI persona management |
| [Knowledge Base Guide](./doc/en/Knowledge%20Base%20Guide.md) | RAG knowledge base config |
| [Skill SPI Doc](./doc/en/Skill%20SPI%20Integration%20Guide.md) | Third-party Skill development |
| [Skill Global Registry](https://axy-yxa.github.io/Kilacraft-AI/skill-registry.html) | Real-time Skill usage stats & security review |

## Developers

- **Client mod repository**: [Kilacraft-UI](https://gitee.com/zm_mmm/kilacraft-ui) — the Fabric client mod (visual conversation panel), communicating with the server via the Plugin Channel protocol
- **Building** requires JDK 17+ (MythicMobs is integrated via compile-time stubs), output JAR runs on Java 17+
- Third-party plugins can register custom Skills via **Skill SPI** → [Integration Guide](./doc/en/Skill%20SPI%20Integration%20Guide.md)
- The repo ships [AGENTS.md](./AGENTS.md) development conventions — ready to use when developing with AI coding tools
- Contributions welcome via [Issues](https://github.com/axy-yxa/Kilacraft-AI/issues) / Pull Requests

## Submit Skill for Review

Want your Skill to be whitelisted in the global registry? After review, users will see 🟢 Verified badge on the [Skill Global Registry](https://axy-yxa.github.io/Kilacraft-AI/skill-registry.html).

**How to submit**: Create a new [Issue](https://github.com/axy-yxa/Kilacraft-AI/issues) with title `[Skill Review] Your Skill Name`

**Required information:**
1. **Skill name** (must match registration)
2. **Source code or JAR** (required for security review)
3. **Description** (brief explanation of what the Skill does)
4. **Permissions** (Bukkit permissions needed or plugin dependencies)
5. **Documentation** (optional, if you have usage docs or Wiki)

**Review criteria:**
- ✅ Does not manipulate other players' data (unless explicitly stated and justified)
- ✅ Does not execute dangerous commands (op-level commands, file I/O, etc.)
- ✅ No malicious network requests or data exfiltration
- ✅ Proper resource cleanup (no memory leaks)

Once approved, I'll add your Skill to the whitelist and mark it as 🟢 Verified on the registry page.

---

<div align="center">

This project is fully open-source and free. Sponsorship is purely voluntary. Your support keeps me motivated ❤️

**🎁 Sponsor perks:** 💬 Exclusive Discord channel · 🎫 Priority support · 🚀 Early access to new versions

<a href="https://ko-fi.com/zmmmm"><img src="Ko-fi.jpg" width="350" alt="Support on Ko-fi" /></a>

<a href="https://ko-fi.com/zmmmm"><img src="ko-fi-button.png" alt="Support on Ko-fi" height="40" /></a>

*Please keep your payment screenshot after sponsoring, then contact me on Discord to activate your perks*

</div>

---

<div align="center">

MIT License · Made by [Zm_Mmm](https://github.com/axy-yxa) · <a href="https://discord.gg/nNmhcZHDxr"><img src="https://img.shields.io/badge/Discord-Join-5865F2?logo=discord&logoColor=white" height="20" valign="middle" alt="Discord" /></a>

Custom development / Server-specific optimization · [Discord](https://discord.gg/nNmhcZHDxr)

</div>
