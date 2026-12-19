# Kilacraft-AI Server Owner Guide

> **Last Updated**: 2026-08-16
> **Description**: The first plugin to give every server an AI agent that "knows you better the more you use it" — players chat in natural language, the AI understands intent, executes tasks, and gets smarter with every conversation. Feature overview and quick start for new server owners.

***

## 1. What It Can Do

**Core Capabilities**

| | Feature | Description |
|:---:|:---|:---|
| 🤖 | AI Engine | Natural-language chat · multi-step task auto-execution · answer quality self-check & correction · 5 output carriers · streaming output |
| 🔍 | Bukkit API | 71 read-only interfaces: player inventory/status/info, world info, server info |
| 🌐 | Web Access | Web search (10 providers) · page fetch (zero config) · real-time info beyond training data |
| 💰 | Economy System | GlobalMarketPlus integration · balance/price queries · AI lists/buys/transfers/auctions on the player's behalf |
| 🎮 | CMI Integration | Teleports (home/warp/TPA) · enhanced player info (playtime/AFK/vanish/online list) |
| 🔧 | Command Execution | AI executes server commands as the player · inherits permissions · command knowledge base |
| 🎨 | Sound & Particles | AI triggers sounds/particles to celebrate · only the caller perceives them |

**Smart Intelligence**

| | Feature | Description |
|:---:|:---|:---|
| 🧠 | Player Profile | Eight-dimension behavior analysis · incremental updates · an AI that knows your players better with every chat |
| 🕸️ | Social Relations | Private chat/TPA/skill interactions auto-tracked · friends' milestones mentioned in each other's greetings |
| 👋 | Login Greeting | Personalized login greetings · offline event aggregation · new-version reminders |
| 🎭 | Personality & NPCs | Multi-personality system · MythicMobs NPCs with independent personalities |
| 🛰️ | Real-time Awareness | AI auto-senses player location/health/gear/world/weather |
| 🔔 | Proactive Alerts | Player Custom Watch (11 event types) · friend online/offline subscriptions |
| 💡 | Conversation Suggestions | Clickable follow-up questions appended after AI replies — dig deeper with every question |
| 🏥 | Server Admin | Spark + AI performance diagnostics · player behavior analysis · audit logs |

**Infrastructure**

| | Feature | Description |
|:---:|:---|:---|
| 💾 | Data Persistence | Conversations/profiles/social/events/audit all persisted · H2 zero-config / MySQL hot-switch |
| 🔌 | SPI Extension | Third-party plugins register custom skills · global Skill registry supervision |
| 🛡️ | Security Isolation | Player data isolation · cross-player operation interception · SSRF protection · LLM budget circuit breaker |

**Plus one ace up the sleeve: the Visual Conversation Panel (client Mod)** — it upgrades the vanilla chat box into a full DeepSeek-style conversation interface, where the AI's thinking, execution, and web-access process are visible the whole way. See Section 4.

***

## 2. Version Compatibility

[![MC](https://img.shields.io/badge/MC-1.16.5--1.21+-green.svg)](https://github.com/axy-yxa/Kilacraft-AI) [![Java](https://img.shields.io/badge/Java-17+-orange.svg)](https://adoptium.net/)

**Minimum Requirements: Minecraft 1.16.5 + Java 17**

| Minecraft Version | Java Requirement | Supported Servers |
| :---: | :---: | :---: |
| **1.16.5** | Java 17+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist |
| **1.17 - 1.19** | Java 17+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist |
| **1.20 - 1.21.x** | Java 21+ | Paper / Spigot / Purpur / Leaf / Folia / Lophine / Mohist |
| **26.x** | Java 25+ | Paper / Purpur / Leaf / Folia / Lophine / Mohist |

> One JAR compatible with all versions, with full support for Folia regionalized thread scheduling. Client Mod version support: see Section 4.

### Optional Dependencies

| Plugin | Version | Features |
|:------------------:|:------:|:---------------------:|
| **CMI** | 9.8.6.4+ | Teleports, homes, warps, enhanced player info, TPA |
| **GlobalMarketPlus** | 1.3.8.0+ | Market queries, balance, prices, listings, trading operations |
| **MythicMobs** | 5.12.0+ | NPC placeholders (let NPCs speak the AI's replies) |
| **Vault** | Latest | Multi-currency support |
| **Spark** | Latest | Server performance sampling (built into Paper 1.21+ etc.) |

> All optional: features auto-disable when the corresponding plugin is missing — core chat is never affected.

***

## 3. One-Minute Setup

**1. Install**: Download `Kilacraft-AI.jar`, put it into the `plugins/` directory, and start the server.

**2. Configure API**: Edit `plugins/Kilacraft-AI/llm.yml` and fill in your LLM API info:

```yaml
llm:
  api_url: "https://api.deepseek.com/v1/chat/completions"
  api_key: "your-api-key"
  model: "deepseek-v4-flash"
```

Supports all OpenAI-compatible providers (DeepSeek, Zhipu AI, Moonshot, OpenAI, Groq, SiliconFlow, Gemini, OpenRouter, etc.). Just change `api_url` and `model` to switch.

**3. Test**:

```
/kila hello
```

See an AI reply and you're all set. Five minutes after installation, this is what players experience:

```
Player: Check the diamond price for me — can I afford to buy 10?
  AI: Diamonds are $80 each and your balance is $12,580 → 10 diamonds cost $800, plenty of balance! (Order placed)

Player: What's new in today's plugin updates?
  AI: (after a web search) 2 plugins were updated today: ...

Player: Remind me when I have 64 iron ingots
  AI: Sure, I'll keep an eye on your iron ingots.
  🔔 Your iron ingots have reached 64!

Player: Tell me when Steve comes online
  AI: Sure.
  🔔 Steve is online!
```

***

## 4. Visual Conversation Panel (Client Mod)

> The visual ace of the whole system. With it installed, players no longer see walls of chat spam — they see a true AI conversation interface.

**What it is**: an **optional client-side Mod** (Fabric) that upgrades AI replies from the chat box into a conversation panel similar to the DeepSeek web UI. **Players without the Mod get the exact same experience as before** — the Mod is a bonus, not a requirement; players choose freely.

**What's inside the panel**:

| Feature | Description |
|---|---|
| 💬 Bubble conversation flow | Player messages (right) / AI replies (left) as bubbles, streamed character-by-character, Markdown-rendered |
| 🧠 Visible thinking | The AI's reasoning process is shown collapsed, expandable to review "how it thought" |
| ⚙️ Visible execution | Skill execution, web search, and verdict steps shown in segments — at a glance you see exactly what the AI is doing |
| 🌐 Web search toggle | Players control whether this round uses web access, per round |
| 🧭 Deep thinking toggle | Players control whether to think deeply (requires the owner to enable it first, see Section 6) |
| ⌨️ Command palette | Type `/` to open the plugin command palette: permission-filtered, localized descriptions, auto-completion |
| 📤 Conversation sharing | Select conversations to generate a book in one click and share with friends |
| 📜 History loading | Opening the panel auto-loads conversation history; scroll up for older records |
| 🎨 Dark theme | Professional dark UI: dark-gray background / white text / blue accents |

**What it looks like installed** (a sample dialogue script; will be replaced with panel screenshots at official release):

```
Player types in the panel: Find me 3 new mods that fit a survival server
  [🧠 Thinking] The AI is understanding the request and planning the search...
  [🌐 Web Search] Searching "best Minecraft survival server mods"...
  [⚖ Verdict] Do the results meet the request: satisfied ✓
  AI bubble: Found 3 popular survival-oriented mods, with brief intros and download links:
  1. ...
  [💡 Suggestions] More to ask: Do these mods have any dependencies? / Check their Modrinth ratings for me
```

### Version Support

| Minecraft Version | Mod Support |
|:--------------:|:------:|
| 1.21.11 | ✅ (development-verified) |
| Other versions | TBD |

> The complete version support matrix will be filled in here at the Mod's official release.

### Installation Notes

- Client: install **Fabric**, put the Mod file together with **Fabric API** into the `mods/` folder
- Server: **zero installation** — the bridge is built into the plugin; players with the Mod auto-handshake on join
- Download channels will be announced at the Mod's official release (Modrinth / GitHub Releases)

***

## 5. Player Features

### AI Smart Chat

Pick any of three ways to interact: `/kila <message>` (command), `/kila chat` (continuous chat mode), `@ai <message>` (public-chat keyword trigger). Aliases: `/kilacraft`, `/ai`, `/zm`.

AI replies support character-by-character streaming (enable `stream.enabled` in `output.yml`, off by default), with 5 output carriers configured independently per scenario: SIDEBAR (recommended for long text), CHAT, BOSS_BAR, ACTION_BAR, TITLE. A prompt sound can also play automatically when the AI starts replying (on by default, heard only by the triggering player).

**Answer quality self-check**: after finishing a task the AI reviews the result quality — off-topic answers or failed queries trigger automatic correction and retry (different parameters, different plan) instead of handing the player a bad result; transfer/purchase operations carry duplicate protection and are never executed twice; tasks interrupted by a mid-session disconnect are remembered, and the AI picks up where it left off in the next conversation.

### Knowledge Base Enhancement

Let the AI learn your server's rules, gameplay, and FAQ. Just drop Markdown or TXT files into `plugins/Kilacraft-AI/knowledge/`:

```markdown
## How do I claim land?
Use the /claim command to claim your territory. It costs at least 10 coins.
```

Run `/kila knowledge reload` to load. When players ask questions, the AI automatically retrieves and cites relevant content. Custom dictionaries are supported — adding server-specific terms significantly boosts accuracy. Keyword retrieval (BM25) is the default, with optional semantic retrieval (Embedding) dual-path fusion.

### Web Search

Let AI break through training-data cutoff limits and query Minecraft version updates, mod recommendations, today's gold price/exchange rates, sports scores, wiki articles, and more in real time. Built-in **10 search-engine providers**, auto-routed by server language (`provider: auto`), or manually specified:

- 6 domestic (China): DeepSeek Web Search, Zhipu AI, Baidu Qianfan, Volcengine Doubao, Qiniu Baidu, Aliyun Bailian IQS
- 4 international: Tavily, Brave, Exa, You.com

Most providers offer free tiers, so you can start at zero cost; you can configure multiple providers as mutual backups. Server owners just fill in one API Key in `web.yml`. DeepSeek Web Search shares the same API Key as the chat model (`web.search.deepseek.api_key`) and is billed per successful request (CNY 5 per 1,000; failed, empty or timed-out requests are not charged); its returned summaries are written for the model, making it a natural pick when DeepSeek is your chat provider. Supports time-range filtering (today / last week / last month) and automatic multi-step search (complex questions are split into up to 5 sub-searches). Requires `kilacraft.websearch` permission (default: all players, but only takes effect once the server owner configures an API Key).

**DeepSeek native web search**: when the chat model is DeepSeek and the endpoint supports server-side tools (`deepseek-flash` on the official API), conversations the player starts carry DeepSeek's own web search and **the model decides whether to search**. Nothing to configure and on by default; it is independent of the web search skill above and needs no search API Key in `web.yml`.

- **Cost**: only a turn where the model actually searches costs extra tokens (roughly 4,000–12,000 in testing); small talk adds nothing.
- **Sources**: replies that relied on the web end with a "Sources" list. In chat the titles are clickable and show the address on hover. The sources also enter the conversation history, so the AI can repeat them when asked.
- **Searching hint**: a short "Searching the web..." line is shown when the search starts. The wording lives in `messages.searching_message` in `config.yml`; leave it empty to hide the hint.
- **Unsupported models**: skipped automatically and chat is unaffected. The plugin probes once at startup and on `/kila reload`; `/kila doctor` shows the verdict under "Native Web Search".
- **Privacy**: with this on, the model turns part of the player's question into search terms and sends them to a search engine. Use another chat model if that is not acceptable.

### Web Fetch

Give the AI a specific URL and it fetches the page body, reads it, then answers your question — "help me read what this tutorial is about", "what's the crafting recipe on this mod's wiki". **Zero config, no API Key needed**; built-in SSRF protection (private-network blocking + anti DNS-rebinding + enforced HTTPS, hard response-body size limit). Permission `kilacraft.webfetch` is available to all players by default. Complements search: search finds pages by keyword, fetch reads the body of a specific URL.

A single message can carry up to **3 links** for the AI to read together: they are fetched in parallel, extra links are ignored, and a link that cannot be opened is listed with its reason without affecting the other pages. Pages that were read are **cached for 5 minutes** in memory, so following up on the same page does not fetch it again. Links that appear in AI replies can be clicked in chat.

### Conversation Suggestions

After each AI reply, clickable "you might also want to ask" questions are appended — click to send, letting players dig deeper and incidentally discover more of the AI's abilities. 2 by default (configurable 1-5); players can turn them off with `/kila suggestion off` (on by default, no permission required).

### Player Custom Watch

Set an "auto-watch" with one natural-language sentence — the AI proactively reminds you when a condition is met or an event occurs. Supports **condition watches** ("remind me when my iron ingots hit 64", "remind me when my health drops below 30%") and **11 event watches** (furnace finished smelting, crop matured, boss killed, entity spawned nearby, player death, teleport, level up, world change, block break, fishing, chat keyword). **After triggering, watches only notify the AI and never auto-execute operations** (safety design). Limits: 3 condition watches / 5 event watches per player / 200 per server; short disconnects (within 5 minutes) auto-recover on reconnect. Permission `kilacraft.watch` is available to all players by default.

### Cross-Player Online/Offline Subscription

Subscribe to friends' online/offline notifications — "tell me when Steve comes online", "tell me for both Alex's online and offline", supports multiple players at once (up to 5 per player). Subscriptions live in memory only and are auto-cleared when the subscriber goes offline; built-in anti-reordering (an offline notification auto-cancels any unsent online notification). Permission `kilacraft.player_watch` is available to all players by default.

### Command Execution

Use natural language to have the AI run server commands — "take me to spawn", "claim my daily reward", "clear the chat" — the AI translates them into the corresponding commands and executes them **as the player**, constrained by the server's permission system: the AI can never do more than the player could do themselves. With the built-in command knowledge base (`commands/commands.md`), owners can add third-party plugin commands (like Essentials' home/tpa) so the AI recognizes more commands, dynamically filtered by each player's actual permissions. Permission `kilacraft.command.execute` is available to all players by default (can be revoked with a permission plugin).

***

## 6. Personality & Memory

### Player Profile & Social Relations

**Player Profile**: the AI automatically analyzes conversation history and builds an eight-dimension behavioral profile for each player (play style, personality traits, interest preferences, etc.), dynamically injected into subsequent conversations — **the AI gets to know your players better and better**. Incremental accumulation keeps long-term traits from being overwritten by short-term fluctuations.

**Social Relations**: interactions between players (private chats, TPA, skill interactions) are automatically tracked into a social relationship graph; long-inactive relationships naturally decay. Friends' milestone events are mentioned in each other's login greetings.

### Login Greeting

On login the AI automatically sends a personalized greeting — built from offline-period events (deaths, achievements, market trades), friend dynamics, and play highlights, so every greeting is unique. First logins welcome new players and introduce AI features; admins also receive new-version reminders at login. Greetings have a cooldown (30 minutes by default); quick reconnects within the cooldown window don't trigger.

### Personality System & NPC Dialogue

Define AI personalities with different styles in `personalities.yml`, and pair with MythicMobs to give NPCs independent personalities:

```yaml
common_prompt: "You are an NPC on a Minecraft server, answering players' questions."

Fox: |
  You are a clever fox NPC who speaks playfully and cutely.
  Likes to end sentences with "~", often uses emojis.
```

NPC integration has two options: the callback command (`kilacraft plugins <personality> <message> <UUID> <callback>`, console only) and the MythicMobs placeholder (`<caster.ai.answer{type=personality}>`, auto-registered on JDK 21+). Each player × personality combination has independent conversation history.

### Deep Thinking

When enabled, the AI reasons deeply before answering (the thinking process is visible, collapsed, in the Mod panel) — suited for crafting-recipe deduction, build planning, complex analysis, and other hard problems. Activation requires three gates: the owner enables `deep_thinking_enabled` in `llm.yml` (off by default) → the player has the client Mod installed → the player turns on the deep-thinking toggle in the panel. Medium thinking intensity is used by default; players get no intensity control (keeping the simple mental model of "on = think hard, off = answer fast"). Players without the Mod are unaffected.

***

## 7. Server Admin

### Server Health Monitoring

Spark-based real-time performance monitoring + AI diagnostics: the background checks TPS/MSPT/CPU every 10 seconds, anomalies automatically trigger deep AI diagnosis (down to plugin- and method-level hotspots), a Markdown diagnostic report is saved permanently in `plugins/Kilacraft-AI/reports/`, and alerts are pushed in-game and to Discord/DingTalk. Built-in debouncing reduces false alarms; `/kila profile start [seconds]` allows manual sampling to hunt down intermittent lag. When no diagnostic model is configured it automatically falls back to the base chat model — works out of the box. Permission `kilacraft.admin.health` (default OP).

### Player Behavior Analysis

Query your server's player ecosystem in natural language: online trends, activity rankings, new player influx, profile coverage, social graph insights, and a specific player's social relations. Permission `kilacraft.admin.player` (default OP).

### Audit Log Query

Query AI skill usage in natural language: execution records, usage statistics, failure logs — who executed each skill, with what action, what parameters, what result, and how long it took, fully traceable end to end. Permission `kilacraft.admin.audit` (default OP).

### AI Data Query

- **Usage Stats** `/kila usage [player|all] [1d/3d/7d/30d]`: conversation turns, skill invocations & success rate, top skills, active players. Defaults to your own last 7 days
- **Session Management** `/kila session <list|new|switch|show>`: multi-session conversations — list history sessions, start a new session, switch sessions, view a session's messages (`show` supports `[-f]` for full untruncated view). The Mod panel drawer offers a visual equivalent (sessions grouped by today/yesterday/7 days/30 days/month)
- **Player Profile** `/kila memory [player]`: login stats + eight-dimension profile
- **Cache Hit Rate** `/kila cache [reset]`: view the LLM prompt-cache hit rate in real time (a direct driver of API cost), shown as an in-game bar chart

Self-view is open to everyone by default (`kilacraft.query.self`); viewing others / server-wide requires the corresponding OP permissions. Offline players can be queried too (resolved by name).

### LLM Budget Governance

A runaway-prevention backstop across all AI entry points: per-player hourly call counts are tracked, and exceeding the threshold (default 200 calls/hour/player, adjustable in `llm.yml`) triggers a 1-hour circuit break. **Binary circuit breaking** — active player requests never break; passive calls (greetings/suggestions/proactive alerts/plugin callbacks) are rejected over the limit. Normal use never notices it; it only kicks in under abnormal conditions (mob-farm signal storms, misconfigured loops, runaway third-party plugins) to protect player experience and the owner's wallet. Set to 0 or negative to fully disable.

***

## 8. Data & Security

### Data Persistence

H2 embedded database (default, zero-config) or MySQL (recommended for multi-server data sharing); hot-switch with `/kila reload`, auto-fallback on failure. Nothing is lost on restart:

| Data | Description |
|------|------|
| Conversation History | All player-AI conversations (including execution traces — replay what the AI did), batch-flushed every 30 seconds |
| Player Profile | Eight-dimension behavioral analysis results + historical snapshots |
| Social Relations | Interaction strength and type between players |
| Server Events | Milestones: deaths, achievements, trades, etc. |
| Skill Audit | All Skill execution records |
| Profile Snapshots | Profile historical versions |

Data retention days are configurable in `database.yml`, with expired data cleaned up automatically; multi-server (group server) data isolation is supported.

### Security Mechanisms

- **Player Data Isolation**: built-in non-cooperative security filter — scans all values in skill parameters; anything pointing at another player's data is replaced with the player themselves unless whitelisted. Even if a third-party skill tries to operate on other players, the filter intercepts it automatically
- **No Duplicate Execution**: across multi-round auto-correction, irreversible operations like transfers/purchases carry signatures to prevent duplicate execution
- **WebFetch SSRF Protection**: page fetching has built-in private-network blocking + anti DNS-rebinding + enforced HTTPS
- **LLM Budget Circuit Breaker**: see Section 7 — keeps API costs from running away
- **Skill Global Registry**: real-time usage statistics and security review status of third-party skills, publicly viewable; reviewed skills are marked "Verified"

### Open SPI Interface

Third-party plugin developers can register their features as AI skills through the Skill SPI (an API JAR of just a few KB), letting players call them in natural language. Built-in error isolation keeps third-party skill exceptions from affecting the core pipeline. Developers are welcome to build the ecosystem together.

***

## 9. FAQ

**Q: Is the API expensive?**

With DeepSeek as an example, a single conversation costs about ¥0.001-0.002. Prompt-cache hits further reduce repeated overhead (`/kila cache` shows the hit rate in real time); setting a cooldown (5 seconds by default) and the budget circuit breaker (200 calls/hour/player by default) effectively control costs.

**Q: Which LLMs are supported?**

All OpenAI-format models work for normal chat (thinking models automatically have thinking disabled to keep output stable). Deep thinking requires the owner's master switch plus players using the client Mod. The admin AI diagnostics support a separately configured reasoning model (`admin.yml`, deepseek-v4-pro and similar recommended) for deeper performance analysis.

**Q: Will it lag the server?**

No. All API requests run asynchronously, memory usage is about 8-50 MB, HTTP connection pooling is reused, streaming responses cut time-to-first-byte; all scheduling is compatible with Folia's regionalized threading model.

**Q: What can players turn off?**

Conversation suggestions via `/kila suggestion off`; watches can be cancelled anytime ("stop watching my iron ingots"); Mod players can freely toggle web search and deep thinking in the panel.

**Q: Will watches spam the chat?**

No. Watches only notify when triggered (limits: 3 condition / 5 event per player / 200 per server), they notify without operating after triggering, and per-event cooldowns debounce repeats.

**Q: Does it support group servers (multi-server setups)?**

Yes. In MySQL mode, sub-server data (conversations/events/audit) is isolated by `server_id`, while player profiles and social relations are shared across servers; scheduled tasks use distributed watermark locks, so multiple sub-servers don't conflict.

**Q: Does it support English servers?**

Fully. `settings.language: en` switches everything in one step — all prompts, copy, the knowledge base, and command docs have English versions.

**Q: What should I watch out for when upgrading from an old version?**

Back up the `plugins/Kilacraft-AI/` directory, replace the JAR, restart — the database migrates automatically. The old AFK task system has been removed; its capabilities are replaced by Player Custom Watch and online/offline subscriptions (stronger, natural-language versions).

**Q: How do I update?**

Back up the config directory → replace the JAR → restart. Config files are only generated on first run and are never overwritten by upgrades — all your customizations are preserved.

***

## 10. Community & Resources

[![GitHub Tag](https://img.shields.io/github/v/tag/axy-yxa/Kilacraft-AI?label=Release&color=blue)](https://github.com/axy-yxa/Kilacraft-AI/tags) [![License](https://img.shields.io/badge/License-MIT-yellow.svg)](https://github.com/axy-yxa/Kilacraft-AI/blob/main/LICENSE)

<table>
<tr>
<td width="50%">

**Source Code**

[![GitHub](https://img.shields.io/badge/GitHub-axy--yxa/Kilacraft--AI-181717?logo=github)](https://github.com/axy-yxa/Kilacraft-AI)
[![Gitee](https://img.shields.io/badge/Gitee-zm__mmm/kilacraft--ai-C71D23?logo=gitee)](https://gitee.com/zm_mmm/kilacraft-ai)

</td>
<td width="50%">

**Community**

[![Discord](https://img.shields.io/badge/Discord-Join_Server-5865F2?logo=discord)](https://discord.gg/nNmhcZHDxr)
[![QQ Group](https://img.shields.io/badge/QQ_Group-1094391147-12B7F5?logo=tencentqq)](https://qm.qq.com/q/1094391147)

</td>
</tr>
<tr>
<td>

**Documentation**

[![Chinese Wiki](https://img.shields.io/badge/Chinese_Wiki-View_Docs-0B8FDC)](https://gitee.com/zm_mmm/kilacraft-ai/wikis/%E6%96%87%E6%A1%A3%E7%B4%A2%E5%BC%95)
[![English Wiki](https://img.shields.io/badge/English_Wiki-View_Docs-0B8FDC)](https://github.com/axy-yxa/Kilacraft-AI/wiki)
[![Skill Registry](https://img.shields.io/badge/Skill_Registry-View_Stats-4CAF50)](https://axy-yxa.github.io/Kilacraft-AI/skill-registry.html)

</td>
<td>

**Feedback & Contributions**

[![Issues](https://img.shields.io/badge/Submit_Issue-GitHub-orange)](https://github.com/axy-yxa/Kilacraft-AI/issues)
[![PR](https://img.shields.io/badge/Submit_PR-Welcome-brightgreen)](https://github.com/axy-yxa/Kilacraft-AI/pulls)

</td>
</tr>
</table>

MIT License — If you find this useful, a ⭐ Star would be appreciated!
