# Kilacraft-AI System Architecture Details

> **Last Updated**: 2026-08-16
> **Description**: This document introduces the overall architecture of Kilacraft-AI: interaction modes, the core pipeline, subsystem composition, and design philosophy. For the precise per-request sequence and hook contracts, see the Lifecycle and Hooks Technical Documentation; for subsystem details, see the corresponding dedicated guides.

---

## 📋 Table of Contents

- [Overview of Interaction Modes](#-overview-of-interaction-modes)
- [Core Pipeline](#-core-pipeline)
- [ReAct-Batch Verdict Loop and Its Relation to PAE](#-react-batch-verdict-loop-and-its-relation-to-pae)
- [Plugin Command Mode](#-plugin-command-mode)
- [Core Differences Comparison Table](#-core-differences-comparison-table)
- [Subsystem Map](#-subsystem-map)
- [Design Philosophy Summary](#-design-philosophy-summary)
- [How to Choose Which Mode to Use?](#-how-to-choose-which-mode-to-use)
- [Evolution Timeline](#-evolution-timeline)

---

## 🔄 Overview of Interaction Modes

| Mode | Trigger | Agent capability | Knowledge retrieval | Callback | Typical scenario |
|------|---------|----------|-----------|---------|----------|
| **ChatListener** | `@ai` keyword / continuous chat | ✅ Enabled | ✅ Smart injection | ❌ Not needed | Player-initiated interaction |
| **KilacraftCommand** | `/kila <message>` | ✅ Enabled | ✅ Smart injection | ❌ Not needed | Owner/admin queries |
| **Mod panel** (client mod) | Panel input box | ✅ Enabled | ✅ Smart injection | ❌ Not needed | Visual chat for players with the mod |
| **Plugin command** | `/kila plugins ...` (console only) | ❌ Disabled | ✅ Normal retrieval | ✅ Required | Third-party plugin integration |

The first three modes share the same Agent pipeline (differing only at the entry point); the Mod panel outputs through a dedicated protocol channel while the server-side processing chain is unchanged. The plugin command mode is a pure-text generation interface with a completely different architecture — see the comparison table below.

---

## 📊 Core Pipeline

The complete chain of a single AI request (for method-level anchors and the three-layer hook contracts, see the Lifecycle and Hooks Technical Documentation):

```
【0. Lifecycle layer】RequestLifecycleManager (throughout)
  ├─ tryBegin: per-player generation-number serial mutex (in-flight requests rejected, not queued)
  ├─ cancel / isCancelled short-circuit (STOP / disconnect / shutdown → whole chain converges)
  └─ LifecycleHookRegistry three-layer hooks (request / LLM-call / skill-execution level)
  ↓
【1. Entry layer】ChatListener / KilacraftCommand / Mod USER_INPUT
  ├─ Permission & cooldown checks (independent cooldowns per entry)
  └─ Async lazy-load of conversation history
  ↓
【1.5 Resume short-circuit】PendingResumeManager has an active slot (pending confirmation)
  ├─ classifyPendingResponse classifies the reply (keyword hit skips LLM / lightweight LLM classification)
  ├─ Hit → handlePendingAction (resume / provide value / cancel)
  └─ Miss → normal two-phase recognition
  ↓
【2. Intent recognition layer】SkillIntentRecognizer (two-phase)
  ├─ Phase 1 (coarse): one line name+description per skill; LLM judges which skill categories are needed
  │   └─ Returns null (pure chat) → skip Phase 2, go straight to normal AI chat
  ├─ Phase 2 (refined): full info (actions + hints + optional dynamic context) only for matched skills
  └─ Two conclusions (unified TaskPlan format):
       ├─ Valid TaskPlan (1 step = single-step task / N steps = multi-step task, one execution chain) → execution layer
       └─ Invalid (goal=null) → fall back to normal AI
  ↓
【3. Execution layer】TaskExecutor / BatchReActLoop (unified path for 1 and N steps)
  ├─ max_rounds ≤ 1: PAE open loop — TaskExecutor executes serially in dependency order
  ├─ max_rounds ≥ 2: ReAct-Batch verdict loop — VerdictService verdict after each round
  │     DONE narrate & output / RETRY re-run with fixed params / REPLAN re-run two-phase recognition / FALLBACK to normal AI
  ├─ Automatic data flow ({step_1.xxx} placeholders + arithmetic evaluation)
  └─ Operational-step dedup: verdict committed annotation → operation-signature freezing → skip before re-execution
  ↓
【4. Secondary analysis layer】LLMOutputCoordinator
  └─ After verdict DONE, LLMAnalysisService turns execution results into player-facing natural language (closed-loop agnostic)
  ↓
【5. Output layer】AIResponsePipeline
  ├─ 5 carriers (CHAT/ACTION_BAR/BOSS_BAR/TITLE/SIDEBAR) × 7 scenario configs
  └─ Mod players diverted: raw Markdown over the protocol channel; others via MessageDispatcher
  ↓
【6. Completion】
  └─ RequestTraceCollector writes reasoning / skill / verdict segments to conversation.trace
     (both normal completion and interrupt fallback), end-to-end duration to elapsed_ms
```

### Example Flow

```
User: "What am I holding? How much can I sell it for?"
  ↓
【Intent recognition】→ multi-step task
  ├─ step_1: player_inventory.get_player_hand_item
  └─ step_2: market_query.query_price (depends on step_1)
  ↓
【Execution】step_1 → "Diamond Sword"; step_2 → price $500
  ↓
【Verdict】Results answer the player's question → DONE
  ↓
【Secondary analysis + knowledge enhancement】retrieves server economy policy → LLM synthesizes
  "You are holding a Diamond Sword, market price $500. Per the server's economy policy this price is reasonable; selling is recommended."
```

---

## 🔄 ReAct-Batch Verdict Loop and Its Relation to PAE

The v3.0.0 verdict loop is **not a replacement for PAE, but an outer loop wrapped around PAE**:

- **Execution layer untouched**: TaskExecutor's topological sorting, serial progression, and placeholder resolution are all preserved — the loop only decides "after this round, do we go another round".
- **One config parameter covers the whole ReAct spectrum**: `react_batch.max_rounds` in `llm.yml` (default 3) — `1` = single round, verdict skipped, behavior fully equivalent to the old PAE open loop (zero-risk rollback); `≥2` = the iterative execute→verdict→correct loop.
- **The four verdict states**: DONE (results good enough, narrate & output) / RETRY (right path, wrong params, re-run the same skill with fixed params) / REPLAN (wrong path, re-run two-phase recognition to pick another skill) / FALLBACK (skill path hopeless, fall back to normal AI and answer from training knowledge). Requests with missing capabilities are never looped through REPLAN (correction-ladder guard).
- **Operational-step dedup**: the loop re-running risks repeating side effects, guarded by two layers — the verdict LLM annotates committed (irreversible operations) → code freezes by the `skill+action+entities` operation signature → later rounds check the signature and skip.
- **Resume after interruption**: on interrupt, an execution-progress summary plus trace is written into history; the next request lets the LLM autonomously decide to continue / redo / ask the player (no new tables, no injection — conversation history + the committed cache are the guards).

---

## 📊 Plugin Command Mode

The plugin command mode is a pure-text generation interface designed for **third-party plugin integration**, bypassing the Agent pipeline:

```
Console: "/kila plugins <personality> <message> <UUID> [callback]"
  → personality system prompt (pure static) → normal AI chat (incl. knowledge retrieval)
  → pure-text reply → callback command execution ({response} placeholder substitution, timeout guard)
```

**Why no Agent**: ①callbacks require pure text, while the Agent path may return structured data; ②different purpose — here it is "give me a piece of AI text" (content generation), not "do something for me" (task execution); ③avoids intent-recognition overhead under high-frequency calls; ④clear and predictable semantics.

For the full parameter format, callback mechanism, async best practices and MythicMobs placeholder integration, see the Plugin Command Mode Detailed Guide.

---

## 🔍 Core Differences Comparison Table

| Dimension | Player requests (chat/command/Mod) | Plugin command mode |
|------|----------------------|-------------|
| **Trigger** | Player chat / command / Mod panel | Console command (plugins only) |
| **Agent capability** | ✅ Enabled (intent recognition + Skill execution) | ❌ Disabled (direct normal AI) |
| **Skill execution** | ✅ Unified TaskPlan path (1/N steps) | ❌ Not supported |
| **Verdict loop** | ✅ ReAct-Batch (DONE/RETRY/REPLAN/FALLBACK) | ❌ N/A |
| **Lifecycle governance** | ✅ Generation serial mutex + three-layer hooks | ❌ N/A |
| **Execution trace** | ✅ conversation.trace / elapsed_ms persisted | ❌ N/A |
| **Knowledge retrieval** | ✅ Injected at secondary analysis | ✅ Injected at normal chat |
| **Output pipeline** | ✅ AIResponsePipeline (5 carriers) | ❌ Direct output |
| **Streaming output** | ✅ All scenarios | ❌ Not supported |
| **Personality system** | ❌ Not supported (default system prompt only) | ✅ Required (any personality) |
| **Callback mechanism** | ❌ Not needed | ✅ Required (passed to caller) |
| **History** | Isolated by player UUID | Isolated by `UUID_personality-id` combination |
| **Typical scenarios** | Player interaction, task execution | Content generation, plugin integration |

---

## 🗺️ Subsystem Map

One-line positioning of each subsystem with pointers to details (not expanded here):

| Subsystem | Positioning | Details in |
|--------|------|--------|
| Data persistence | H2/MySQL dual DB, Schema v3 auto-migration, write-behind flushing | Database and Persistence Configuration Guide |
| Player profile & social relations | 8-dimension profile + relation graph + server event collection | Player Profile and Social Relations System Guide |
| Login greeting | Personalized greeting aggregated from offline events | Server Owner Guide |
| Server admin | Health monitoring (Spark + AI diagnostics) / player analysis / audit logs | Admin Features Guide |
| Player watch / online subscription | Condition & 11 event types, friends' online/offline notifications (proactive layer, independent of the request pipeline) | Built-in Skills and Events Capability List |
| Web access | WebSearch (10 providers) / WebFetch (SSRF triple protection) | Built-in Skills and Events Capability List |
| Chat suggestions | Clickable follow-up questions after replies (shared core with trigger-command builder) | Server Owner Guide |
| LLM budget governance | Per-player hourly budget + binary circuit breaker | Server Owner Guide |
| Mod client bridge | Protocol channel and visual panel of the optional client mod | Lifecycle and Hooks Technical Documentation + server `service/mod` package |
| Intent recognition prompts | 3 keys / 4 strings configuration, two-conclusion format | Intent Recognition Prompt Configuration Guide |
| Skill framework (SPI) | 20 built-in Skills + third-party registration | Skill SPI Integration Guide |
| Config & i18n | The 8 functional configs are generated once on first start in the package language and never rewritten; `config-schema-version` records the schema version and a major version with a changed structure archives and rebuilds automatically; customizable texts (`language` / `intent_prompts` / `personalities` / skill configs) live in the JAR by default and the same-path files in the data folder are sparse overlays | Server Owner Guide + Internationalization Translation Guide and Glossary |

---

## 💡 Design Philosophy Summary

### Player Request Pipeline

> "Let players interact with the server in the most natural way — the AI understands intent and executes tasks"

- Player-facing, emphasizing intelligence and automation
- **Semantic supervision separated from syntactic execution**: the orchestration layer only does deterministic work (topological sorting, placeholders, signature skipping); semantic judgments like "are the results good" are left to the LLM (recognition routes, verdict checks, analysis narrates)
- **The execution model is in the loop**: the PAE open loop's flaw is "run and output without checking result quality"; the verdict loop adds a "quality check → correction" circuit outside the execution layer, with zero extra cost for simple requests (first-round DONE)
- **Unified path**: no multiple orchestration branches to maintain — one TaskPlan format covers single/multi-step, one max_rounds parameter covers open/closed loop

### Plugin Command Mode

> "A stable and reliable AI text generation interface for third-party plugins"

- Developer-facing, emphasizing stability and predictability
- Pure-text output guarantees callback reliability; bypasses the output pipeline

### Why Design It This Way?

1. **Separation of duties**: the two modes serve different audiences
2. **Performance**: plugin integration does not need intent-recognition overhead
3. **Reliability**: pure-text output guarantees callback stability
4. **Complexity is a liability**: new abstraction must buy measurable gains (e.g. the verdict loop buys automatic correction of quality-deviant requests), never architectural aesthetics

---

## 🎯 How to Choose Which Mode to Use?

### Use the player request pipeline (chat/command/Mod), if:

- ✅ Players need intelligent interaction with the AI
- ✅ Server operations need to be executed (query, purchase, admin, etc.)
- ✅ The AI should understand complex multi-step tasks
- ✅ Output may be diverse (data + advice)

### Use the plugin command mode, if:

- ✅ You are a plugin developer calling the AI from code
- ✅ You only need AI-generated text content
- ✅ The AI reply needs to be passed to other systems
- ✅ A personalized reply style is needed
- ✅ A callback mechanism is needed to automate flows

---

## 🕰️ Evolution Timeline

- **v2.1.1**: two-phase intent recognition (Phase 1 coarse + Phase 2 refined), major token savings
- **v2.2.0**: database persistence, profiles & social relations, greetings, server admin, watch/subscription, web access, chat suggestions, budget governance
- **v3.0.0**: unified TaskPlan orchestration (single-intent branch removed) + ReAct-Batch verdict loop (built on the PAE execution layer; max_rounds=1 equals the original open loop) + request lifecycle governance & execution trace persistence + Mod client bridge

Full per-version changes and migration notes are in the [Changelog](./Changelog).
