# Kilacraft-AI Intent Recognition Prompt Configuration Guide

> **Last Updated**: 2026-08-16  
> **Description**: This document explains the two-phase intent recognition architecture in detail, and how to configure the intent recognition prompts via `intent_prompts.yml` to guide the LLM in understanding user input and recognizing skill intents.

---

## 📖 Overview

Kilacraft-AI's intent recognition uses a **two-phase architecture (Phase 1 + Phase 2)**, splitting the original "send the full skill list to the LLM at once" into two lightweight calls, significantly reducing token consumption while maintaining recognition accuracy.

```
User input
   │
   ▼
┌─────────────────────────────────────────┐
│  Phase 1 (coarse selection)              │
│  Sends only one line per skill:          │
│  name + description                      │
│  LLM judges which skill categories are   │
│  needed                                  │
└─────────────────────────────────────────┘
   │
   ├── skill_names = null (pure chat) ──▶ Straight to normal AI chat (no Phase 2)
   │
   ▼ skill_names = ["SkillA", "SkillB", ...]
┌─────────────────────────────────────────┐
│  Phase 2 (refined selection)             │
│  Sends full info (actions+hints) only    │
│  for matched skills                      │
│  LLM selects actions + extracts params   │
└─────────────────────────────────────────┘
   │
   ▼
Task orchestration (1 step or N steps) / invalid intent
```

**Why two phases?** Before the redesign, every recognition stuffed the full information of all skills (including all BukkitAPI action definitions) into the prompt at once. After the split, pure chat only runs one extremely lightweight Phase 1, and skill scenarios only carry the full info of matched skills. See [📊 Performance Evaluation](#-performance-evaluation).

**Path unification (v3.0.0)**: earlier versions had two parallel paths — single intent (SkillIntent) and multi-step task (TaskPlan). They are now unified into the **TaskPlan-only orchestration format** — a single-step task is a TaskPlan with 1 step, a multi-step task is a TaskPlan with N steps, and both share the same execution chain (including the ReAct-Batch verdict closed loop).

---

## 📁 File Locations

```
plugins/Kilacraft-AI/
├── intent_prompts.yml          # Intent recognition prompts (optional sparse overlay: only the keys you change; without this file the built-in prompts are used)
├── llm.yml                     # LLM API config (model, temperature, API key, etc.)
├── config.yml                  # Main config (language settings.language, debug mode, etc.)
└── skills/                     # Optional: sparse overlays for skill configs, or configs shipped by third-party skills
    └── ...                     # The built-in skills' descriptions and actions live inside the plugin; /kila language export skills exports them for reading
```

The default intent recognition prompts live inside the plugin (Chinese and English), so by default there is **no** `intent_prompts.yml` in the data folder. To change them: run `/kila language export intent` in the console — the complete prompts of the current language are exported to `exports/<language>/intent_prompts.yml`; copy the keys you want to change into `intent_prompts.yml` in the data folder (the plugin never reads `exports/`). After editing, run `/kila reload` to hot-reload — no restart needed.

---

## 🏗️ Two-Phase Architecture in Detail

### Phase 1 Prompt Composition

Phase 1 is assembled by `IntentPromptConfigManager.buildPhase1SystemPrompt()` and is **extremely lightweight**:

```
[phase1.role_definition]          ← coarse-selection positioning (better too many than missing) + matching criteria
【Available skills list】
  1. SkillA - one-line description
  2. SkillB - one-line description
  ...（each skill only name + description, no actions/hints）
[phase1.output_format]            ← {"skill_names": [...]} or null
```

Phase 1's goal is **classification** — no need to select concrete actions or extract parameters.

### Phase 2 Prompt Composition

Phase 2 is a **single-string configuration, WYSIWYG** — `phase2.system_prompt` is one complete rule block (role definition, three non-negotiables, question-sentence recognition, security red line, decision flow, two-conclusion formats, orchestration rules, output standards & self-check, quick reference all written inside). The Java side does exactly one thing when assembling: **appends 【Available skills list】 at the end** (matched skills' name + description + all actions + all hints), maximizing the system-prefix cache hit rate.

```
[phase2.system_prompt]            ← complete rules (single string)
【Available skills list】          ← dynamically appended by Java (full info of matched skills)
```

> **Skill-level dynamic context injection**: when Phase 2 assembles each matched skill's info, the code checks `instanceof DynamicContextProvider` — a skill implementing this interface can append a runtime-assembled dynamic block (typical case: WatchSkill injects the available probe list; probes are defined in Java code and cannot be written into static yml). This is an **internal enhancement interface** (`skills/framework/DynamicContextProvider`), not in the SPI jar, inaccessible to third parties; built-in skills that need dynamic content just implement the interface — no changes to the `Skill` contract.

---

## 📋 Configuration Structure Overview

`intent_prompts.yml` has **3 top-level keys, 4 prompt strings**:

| Config key | Purpose | Used by |
|--------|------|------|
| `pending_resume.classify_prompt` | Resume-classification guidance (lightweight classification of player confirm/cancel/provide-value) | Resume recovery |
| `phase1.role_definition` | Phase 1 coarse-selection positioning (better too many than missing) + matching criteria | Phase 1 |
| `phase1.output_format` | Phase 1 output format (`{"skill_names": [...]}` or null) | Phase 1 |
| `phase2.system_prompt` | Phase 2 complete rules (single string, see below) | Phase 2 |

`phase2.system_prompt` is internally organized into the following blocks (fixed order, for reference when locating content):

1. **Role definition & three non-negotiables**: refined-recognition positioning + no fabricated names / no null required parameters / no forced matching
2. **Question-sentence recognition**: sentences starting with "how to" ask for a method, not for execution (exception: the player explicitly requests web search)
3. **Player data security red line**: private data may only be queried/operated on for the player themselves; legal cross-player operations are determined by the skill description text
4. **Decision flow**: problem decomposition → match skills one by one → choose conclusion
5. **Two-conclusion formats**: invalid intent `{"goal": null, "steps": [], "reasoning": "..."}` / task orchestration `{"goal": "...", "steps": [...]}` — no confidence field, no single-intent branch
6. **Conclusion-format strong binding**: the conclusion sentence uniquely determines the JSON structure; contradiction between reasoning and JSON is a fatal error
7. **Orchestration rules**: step ordering & timing intervals, temporal semantics, step count & degradation, derived values (arithmetic placeholders)
8. **Continuous conversation principles**: reference resolution, history reuse rules, pending resume (framework-managed), meta-operation relative adjustments
9. **Output standards & self-check**: reasoning conclusion-sentence requirement, capability-gap declaration, placeholder rules, entity formats, pre-output self-check
10. **Quick decision reference**: one-line verdicts for common scenarios

---

## 🔧 Config Sections in Detail

### 1. `pending_resume.classify_prompt` (pending-resume classification guidance)

When a Skill returns `needInfo` (missing parameters / confirmation required), the framework snapshots the parameters into the player's dedicated resume slot. After the player's next reply, the system runs **one lightweight classification** with this prompt (not the full Phase 1/2): determine whether the player confirms, cancels, provides new values, or is talking about something unrelated. Existing parameters are held by the framework automatically — the prompt requires the LLM to **never rebuild or guess any parameter value**, only to classify intent.

- Obvious confirm/cancel words in Chinese or English ("确认/取消/yes/no") take the **keyword short-circuit**, skipping the LLM call.
- Only ambiguous or value-providing replies use LLM classification, guided by `classify_prompt`.

> Resume config (enabled/TTL/max rounds) is in the `pending_resume` section of `config.yml`: `enabled` (default true), `ttl_seconds` (default 300), `max_rounds` (default 5). Resume state is memory-only, one slot per player, cleared on terminal state/cancel/timeout/disconnect/shutdown.

### 2. `phase1.role_definition` (Phase 1 coarse-selection positioning)

Role definition for the coarse-selection stage, centered on "**better too many than missing**":

- Match strictly based on each skill's description text in 【Available skills list】; no association reasoning from your own external knowledge
- "Data obtained may help answer" does not constitute a match reason; if no skill description directly serves the user's intent, return null
- **Strict skill-name restriction**: only copy names from the list verbatim (including underscores); never fabricate, guess, or misspell
- **Combined-intent recognition**: ratio/percentage parameters, cross-category operation chains, implicit data dependencies of execution actions, and generalized requests broken down by dimension — all must include the corresponding skills
- Special handling of external-knowledge topics: information-retrieval skills are "an external source that supplements and verifies your own knowledge", not the default answer source — match them only when the player explicitly requests web search, the information is time-sensitive, or your own knowledge is uncertain and needs fact-checking

### 3. `phase1.output_format` (Phase 1 output format)

```
Skills needed: {"skill_names": ["SkillName1", "SkillName2"]}
No skills needed: {"skill_names": null}
```

### 4. `phase2.system_prompt` (Phase 2 complete rules, single string)

All Phase 2 rules live in this single string (see the 10 internal blocks in "Configuration Structure Overview"). Highlights:

- **Two-conclusion formats** (block 5):

```json
Invalid intent: {"goal": null, "steps": [], "reasoning": "reason why no relevant skill was recognized"}

Task orchestration: {"goal": "overall goal description",
                    "steps": [{"id": "step_0", "skill_name": "SkillName", "action": "Action",
                               "entities": {"paramName": "paramValue"}, "depends_on": []}],
                    "reasoning": "recognition rationale (optional)"}
```

- **Single-step / multi-step are two forms inside task orchestration**: single-step = 1 action + all parameters provided (explicitly by the user) + no dependency on other actions' return values; multi-step (dependency chain) = parameters missing and must be queried first; multi-step (independent queries) = multiple independent queries / comprehensive evaluation. There is no separate "single intent" JSON format.
- **Key boundary**: matched a skill but missing required parameters ≠ invalid intent — if parameters can be obtained via skill queries, use multi-step (dependency chain) to query first, then act; if parameters can only be provided by the user but the operation itself is clear, still orchestrate the action (parameter left empty) and let the skill guide completion via NEED_INFO; only return invalid intent when the request is too vague to even determine what operation to perform.

---

## 🎯 Core Rules Explained

### The "Three Non-Negotiables" (highest priority)

Located at the start of `phase2.system_prompt`, with priority above all other rules in the prompt:

1. **No fabricated skill/action names** — only use names that actually exist in 【Available skills list】, copied verbatim (including underscores)
2. **No null required parameters** — when missing, switch to multi-step and query first; never set null
3. **No forced matching** — the description text must directly serve the user's intent

### Single-Step vs Multi-Step Orchestration: the Three Conditions

Single-step orchestration requires **all three conditions at once**:

1. The user's request can be completed with exactly **one action**
2. All required parameters of that action have been **explicitly provided** by the user (or the skill description explicitly declares a default behavior that fills the gap)
3. No dependency on another action's return value

**Any failure → multi-step orchestration is mandatory**. The most common failure is "required parameters not provided by the user" — even if another query action of the same skill can obtain them, you must query first, then act.

### Arithmetic Placeholders (derived-value parameters)

When a parameter value is "a ratio or difference based on some real-time data" (e.g. "transfer half my balance", "one third", "10% off", "5 less than current"), numeric scalar parameters (amount, quantity, price, etc.) support arithmetic placeholders:

```
{step_X.field} operator number, single binary operation (+ - * /), evaluated automatically at execution.

Example: transfer one third of balance → amount="{step_0.balance}/3"
         all of balance              → amount="{step_0.balance}"
         10% off                     → amount="{step_0.price}*0.9"
```

**Limitations**: single binary operation only; no compound expressions (like `/2+100`), parentheses, or percent signs; no arithmetic evaluation when the field value is mixed into text. For ratios that cannot be expressed in one operation, query first and inform the user, then ask for a concrete value. Never fabricate a concrete number (the data does not exist at planning time).

### Missing Parameters: Query First, Then Act

Core principle: **rather take one extra step to obtain the parameter than ever return a null parameter**.

```json
// ✅ Correct: cross-skill query-first-then-act
{"goal":"Query A data and execute B based on the result",
 "steps":[
   {"id":"step_0","skill_name":"SkillA","action":"queryAction","entities":{},"depends_on":[]},
   {"id":"step_1","skill_name":"SkillB","action":"executeAction","entities":{"paramName":"{step_0.returnField}"},"depends_on":["step_0"]}
 ]}

// ❌ Wrong: null required parameter (execution will fail)
{"goal":"...","steps":[{"id":"step_0","skill_name":"SkillName","action":"executeAction","entities":{"requiredParam":null},"depends_on":[]}]}
```

### Conclusion-Sentence Mechanism (reasoning-JSON strong binding)

The last sentence of `reasoning` must be an explicit decision conclusion: "结论：返回无效意图" or "结论：任务编排" (the English prompt carries the corresponding English conclusion sentences). This conclusion sentence is injected into the secondary-analysis prompt, letting the AI see the user's original message and the intent-recognition decision during analysis, thereby avoiding hallucinated output. **Reasoning and conclusion must be consistent**: a negative judgment already made in the reasoning chain is the final stance — the conclusion sentence must not reverse it; the conclusion sentence and JSON structure must also match (task orchestration = non-empty steps; invalid intent = empty steps and null goal). Contradiction is a fatal error.

---

## 📊 Performance Evaluation

This section estimates the token savings of the two-phase architecture versus the pre-redesign single phase using **real prompt character counts**. All data comes from measurements of the current built-in skill configs, with a consistent, reproducible methodology.

### Estimation Method

- **Data source**: real character counts of `intent_prompts.yml` and the `skills/` directory (`wc -m` measured, comments and blank lines excluded)
- **Pre-redesign baseline**: code confirms the old (single-phase) flow iterated over **all** skills sending full `actions + hints`, line-by-line identical to the current Phase 2 logic except the scope shrank from "all" to "matched" — so the comparison is apples-to-apples
- **Token conversion**: intent prompts are mostly Chinese mixed content; ~0.6 token/character is used as a rule of thumb (Chinese is actually higher, English/symbols lower, so the mixed median is used). **The saving ratio is character-based and independent of the token coefficient — most robust**

### Three-Scenario Comparison

> The numbers below are measured stats from the v2.1.x era, used to illustrate the saving magnitude of the two-phase architecture. The current version has 20 built-in skills and 71 BukkitAPI read-only actions (split into 5 skills), so absolute character counts have shifted, but **the saving-ratio conclusion is unchanged** (two-phase still saves significantly over single-phase on the heavy skills).

| Scenario | Prompt composition | Characters | vs baseline |
|------|-----------|--------|--------|
| **Pre-redesign baseline** (single phase, every recognition) | Main rules + all skills in full (BukkitAPI action definitions dominate) | **≈ 106K** | — |
| **Pure chat** | Phase 1 only (returns `null`, no Phase 2) | **≈ 8K** | **↓ ~92%** |
| **Ordinary skill** (1 matched built-in skill, full-size median) | Phase 1 + Phase 2 | **≈ 38K** | **↓ ~65%** |
| **Complex skill** (match includes full BukkitAPI actions) | Phase 1 + Phase 2 | **≈ 73K** | **↓ ~32%** |

**Token conversion** (~0.6 token/char): baseline ≈ 64K → three scenarios ≈ 4.8K / 22.6K / 43.5K

### Data Basis

- There are currently **20 built-in skills** (12 at the time of the v2.1.x measurement), each with its own Skill yml
- BukkitAPI (`skills/bukkit/*.yml`, 5 API skills totaling **71 read-only actions**; the same directory also contains the two non-query skills sound_fx / player_stats) dominates the full-prompt size
- Phase 1 sends only one line `name + description` per skill
- The ordinary-skill full-size median is at the ServerHealthSkill magnitude

### Estimation Limitations

- **Character count ≠ tokens**: the actual token count varies with the concrete tokenizer (DeepSeek/GLM etc.). For an exact value, count the actual prompts with the target model's tokenizer and replace the table above
- **Conversation history excluded**: intent recognition also appends conversation history (`intent_history_count`, default 7 rounds), but that part is identical before and after the redesign and does not affect the saving ratio
- **Response speed cannot be estimated statically**: two-phase adds one extremely lightweight Phase 1 call, but each recognition no longer carries the full skill list; net latency depends on model and network and must be measured live

### How to Reproduce the Estimate

```bash
# The built-in skill configs live inside the plugin; export the current language first (to exports/<language>/)
/kila language export skills

# Full skill size (pre-redesign skill list) — run inside exports/<language>/skills
grep -h -vE '^\s*#|^\s*$' bukkit/*.yml | wc -m            # All actions in bukkit dir (5 API skills, 71 actions + sound_fx/player_stats)
find . -name "*.yml" | xargs grep -hvE '^\s*#|^\s*$' | wc -m

# Prompt rules size — run inside exports/<language>/
grep -vE '^\s*#|^\s*$' intent_prompts.yml | wc -m
```

---

## 🛠️ Usage

### Hot Reload

After editing `intent_prompts.yml`, no server restart is needed:

```
/kila reload
```

The log will output "意图识别提示词配置重载完成" (intent recognition prompt config reloaded).

### Language Switching

- `settings.language: zh` in `config.yml` → the built-in Chinese prompts; `en` → the built-in English prompts
- The overlay entries you write in the data folder's `intent_prompts.yml` **apply to every language** (key-level overlay, there are no language-suffixed copies): a Chinese overlay also takes effect on an English server — move the file away before switching languages if you want a different set per language
- To see the complete prompts of the current language: `/kila language export intent`

### Customizing Prompts

All 4 prompt strings can be freely edited. **Please note**:

- The **key names** (`pending_resume.classify_prompt`, `phase1.role_definition`, `phase1.output_format`, `phase2.system_prompt`) cannot be changed — the code reads fixed paths; renaming a key means discarding that block
- The **values** (prompt text) can be adjusted freely
- Deleting a key makes that block fall back to the code's built-in default, but may degrade recognition quality
- `phase2.system_prompt` is a single string: the internal block order is by design (rules first, quick reference last). When editing, keep the two-conclusion JSON formats and the conclusion-sentence mechanism consistent — the parser judges by the goal/steps structure and does not recognize the legacy confidence field or single-intent format

---

## 💡 Optimization Strategies

- **Keep rules abstract**: never hard-code concrete skill names in the global prompts, otherwise the prompt breaks when skills are added or removed
- **Use skill-level injection**: skill-specific dynamic content (e.g. the probe list injected by `DynamicContextProvider`) is implemented by the skill itself, not piled into the global prompt blocks
- **Never mix the two conclusions**: task orchestration and invalid intent are mutually exclusive JSON structures; do not introduce a third structure when editing (the code only recognizes goal+steps)
- **Prefer arithmetic placeholders**: for relative-value needs (half, one third, 10% off), prefer arithmetic placeholders over letting the LLM fabricate concrete numbers

---

## 🧪 Testing & Debugging

- **DEBUG logs**: with debug mode on, the console outputs Phase 1 classification results, Phase 2 selected skills & actions, and the parsing process
- **Exception tiers**: JSON parse failures of Phase 1/Phase 2 log at WARN, unexpected exceptions at ERROR — a WARN means the LLM returned an unexpected format; an ERROR means a code-level exception needs investigation
- **Invalid-intent diagnostics**: judged by the steps array — original steps non-empty but all skill names invalid → logged as "invalid skill name"; no steps at all → "non-skill request". The two cases are logged separately, distinguishing "the LLM fabricated a skill name" from "the LLM judged no skill needed"

---

## 📝 Best Practices

1. **Back up before editing**: back up `intent_prompts.yml` before modifying prompts
2. **Small-step verification**: change one block at a time, observe the effect with DEBUG logs
3. **Keep the three non-negotiables**: the three rules at the start of `phase2.system_prompt` are the quality floor — do not delete them
4. **No skill hard-coding**: referencing concrete skill names in the global blocks is a maintenance nightmare

---

## ⚠️ Notes

- Prompts evolve with versions. After upgrading, if you want the latest prompt effects, delete the corresponding overlay entries from the data folder's `intent_prompts.yml` — that is exactly why only the keys you change should be written; a full copy keeps the old prompts on top of every new version
- All prompt blocks have code-level defaults — **the plugin runs normally without `intent_prompts.yml` at all** (using the built-in default prompts)
- Third-party SPI skill descriptions are also injected into 【Available skills list】 dynamically; the prompt rules apply to them equally

---

## ❓ FAQ

**Q: Why didn't my edits to `intent_prompts.yml` take effect?**  
A: Check whether you ran `/kila reload`; check that the overlay sits at `intent_prompts.yml` in the data folder root (exported files under `exports/` are never read); check that you edited one of the 4 valid keys (editing a nonexistent legacy key name is silently ignored by the code).

**Q: How to improve intent recognition accuracy?**  
A: First optimize each skill's own `description` (Phase 1 only reads this one line), then adjust the matching criteria and decision flow in `phase2.system_prompt`. If accuracy is low, focus on how multi-step tasks are recognized.

**Q: What does an overly long prompt affect?**  
A: It increases token consumption and response time. The two-phase architecture already mitigates this greatly, but `phase2.system_prompt` is sent as one whole string — keep it concise and remove redundant wording when editing.

**Q: Can I use a single phase only?**  
A: Two-phase has been the core architecture since v2.1.1; rolling back to single-phase is not supported. If you worry about Phase 1 mis-filtering, strengthen the "better too many than missing" principle in `phase1.role_definition`.

**Q: Where did the `confidence` field and single-intent format from the old docs go?**  
A: After the v3.0.0 path unification, the single-intent (SkillIntent) path was removed and all orchestration is unified into the TaskPlan format; the confidence-gating mechanism was also removed (decision correctness is now guaranteed by the conclusion-sentence mechanism and the ReAct-Batch verdict loop). The legacy single-intent JSON template is no longer recognized by the parser.

---

## 🆚 Difference from the Personality System

| | Intent Recognition Prompts | Personality System |
|---|---|---|
| Config file | `intent_prompts.yml` | `personalities.yml` |
| Purpose | Guides the LLM to recognize skill intents, select actions, extract parameters | Defines the AI's tone, style and persona in normal conversation |
| Active stage | Intent recognition stage | Normal-conversation reply stage |
| No interference | The intent recognizer is not a game NPC persona | Persona does not affect skill intent recognition |

---

## 🔗 Related Files

- `llm.yml` — LLM API config (model, temperature, API key, max_tokens); the `agent` section holds intent-history rounds and related parameters
- `config.yml` — main config (language, debug mode, `pending_resume` section)
- `skills/` — each skill's description, actions and hints
- `skills/bukkit/*.yml` — 5 API skills (71 read-only actions) + sound_fx / player_stats
- Changelog `更新日志.md` — version change records

---

## 📞 Support & Feedback

For prompt configuration issues, you can:
- Check console DEBUG logs to locate the problem
- Refer to the FAQ section
- Contact the developer via the Discord community linked in the README
