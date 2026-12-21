# Kilacraft-AI CommandSkill Knowledge Base Example

> **Last Updated**: 2026-08-16  
> **Description**: Server owners register their server's commands in `commands/commands.md` so the AI can execute them on the player's behalf via the command skill (CommandSkill). This mechanism is independent of the knowledge base (`knowledge/` directory).

---

## When to Use This

Your server runs **custom-command plugins** (Essentials, CMI, HuskTowns, MyHome, etc.) providing commands like `/back`, `/home`, `/spawn`, `/tpa`, `/menu`. You want players to trigger them with natural language ("take me home", "teleport me to Steve") — just register those commands in `commands/commands.md`.

> ⚠️ **Important change**: Early versions wrote commands into the knowledge base (`knowledge/` directory) and retrieved them via BM25. That mechanism is deprecated. Commands now go through a **standalone command document** (`commands/commands.md`), are **not retrieved via the knowledge base**, and no longer "seed" the HanLP dictionary. The command skill is always registered — there is no toggle in `config.yml`.

---

## How It Works

```
Player speaks ("I died, take me back to grab my stuff")
   ↓
CommandSkill, as a DynamicContextProvider, filters the visible commands by the player's
   permissions and injects them into the Phase 1 prompt as an "AI-executable commands" summary
   ↓
The LLM sees entries like "back: return to death point" and decides skill=command, command="back"
   ↓
CommandSkill runs /back as the player (bounded by the player's own permissions)
```

Three key facts:

1. **The command document is independent of the knowledge base**: command entries are parsed from `commands/commands.md` and do NOT go through the knowledge base's segmentation/retrieval/scoring pipeline, nor do they participate in corpus seeding (the HanLP dictionary only scans `knowledge/`, not `commands/`).
2. **The command skill is a fallback skill:** if a dedicated skill (economy transfer, market query, etc.) can handle the request, that skill wins. Only server-specific custom commands not covered by a dedicated skill rely on the command skill + the command document.
3. **The `command` parameter has no leading `/`:** the LLM must fill `back`, not `/back`. The `example:` field guides it to the correct value.

---

## The Command Skill (CommandSkill) Contract

| Item | Value |
|---|---|
| Skill name | `command` (implementation class `CommandSkill`, also implements `DynamicContextProvider` and `CallerDescriptionProvider`) |
| Action | Runs a command as the player |
| Parameter | `command`: the full command, **without the leading `/`**, extracted from the player's message |
| Permission | `kilacraft.command.execute` (default **all players**, `default: true`); to restrict it, revoke the permission with a permissions plugin (e.g. LuckPerms). Runs as the player, bounded by the player's own permissions (if the player lacks a permission, so does the AI) |
| Command source | `commands/commands.md` (a single file). Generated on first start from the plugin's built-in template in the language at that time; afterwards the plugin only aligns the **built-in section** with the current language's template on startup or `/kila reload`, leaving your custom section as it is |
| Toggle | **No toggle needed** — the command skill is always registered (the old command-skill config toggle has been removed) |
| Role | Fallback skill (dedicated skills take priority) |

---

## Command Document Format

File location (under the plugin data folder):

```
plugins/Kilacraft-AI/
├── commands/
│   ├── commands.md          # Command document (built-in section + your custom section)
│   └── commands.md.bak      # Full copy from before each sync (never read by the plugin)
└── knowledge/               # Knowledge base (unrelated to this mechanism)
```

> On first startup the plugin auto-generates `commands/commands.md` with Kilacraft-AI's own built-in commands already filled in, plus format notes and commented examples. Just append your server's commands at the end of the file.

### Built-in Section Auto-Sync

The file is divided by a single separator line, `# ============ Add your commands below ============`:

- **Above the separator is the built-in section** — authoritatively managed by the plugin. On startup and `/kila reload`, it is automatically aligned with the built-in command entries of the current jar (new commands added, deprecated commands removed, description fixes applied); your custom content is never touched.
- **Below the separator is your custom section** — preserved verbatim during sync. To override how a built-in command is recognized (e.g. tweak its keywords), copy that entry below the separator and rewrite it; duplicate entries resolve in favor of yours.
- Before each overwriting sync, the plugin backs up the entire previous file as `commands.md.bak` in the same folder (single rolling copy). It exists purely for manual recovery and is never read by the plugin; if you doubt a sync result, rename it back at any time.
- If your file lacks the separator (e.g. from a very old version), the plugin backs it up and rebuilds the standard structure, appending all original content at the end — nothing is lost.

Each command is declared with a `##` heading (**no leading `/`**), followed by four fields:

```
## command_name
description: What the command does
example: Full invocation (with arguments)
permission: Server permission node required to run this command
keywords: Words players might use to express this intent (optional, comma-separated)
```

**Field meanings**:

| Field | Required | Purpose |
|---|---|---|
| `description:` | Yes (**the only required field**) | One sentence on what the command does; injected into the prompt so the LLM can judge whether it matches the player's intent. **The whole entry is skipped when missing** |
| `example:` | No | Full invocation (with arguments); guides the LLM to fill the correct `command` value (**no `/`**). **Falls back to the command name when missing** |
| `permission:` | No | Server permission node. CommandSkill **filters by the player's permissions in real time**: commands the player lacks permission for are NOT injected into that player's prompt (the AI neither sees nor attempts to execute them). **Treated as unrestricted when missing** (visible to all players) |
| `keywords:` | No | Words players might use to express this intent, comma-separated. Supplements synonyms / colloquial phrasings to improve recognition accuracy |

> The command name may also carry argument placeholders, e.g. `## kila session switch <index>`, `## home [home_name]`, to describe parameterized commands.

---

## Full Example (edit `commands/commands.md` directly, append at the end)

Below shows how to append third-party plugin commands after the built-in ones. The first part is the plugin's own `kila` series (built-in, **no need to write by hand** — shown here only as a format reference); the second part is the third-party commands (Essentials, etc.) you should add.

````markdown
# AI Executable Commands Document
#
# This file is auto-generated by Kilacraft-AI with built-in plugin commands.
# Add commands from other plugins and custom commands below.
# Run /kila reload after editing to apply changes.
#
# This file is independent from the knowledge base (knowledge/ directory),
# used only for AI command execution skill intent recognition.

# ...(built-in kila session / kila usage / kila reload etc. omitted here)...

# ============ Add your commands below ============

## home
description: Teleport to your set home
example: home [home_name]
permission: essentials.home
keywords: go home, back to base, my hut, take me to my home

## tpa
description: Request a teleport to a player (you only go after they accept)
example: tpa player_name
permission: essentials.tpa
keywords: teleport, find player, go to a friend, take me to someone

## back
description: Return to your last position (usually where you died and dropped items)
example: back
permission: essentials.back
keywords: death point, recover items, take me back to where I was

## spawn
description: Teleport to the server's main spawn point
example: spawn
permission: essentials.spawn
keywords: go to spawn, spawn point, back to town, teleport to city

## menu
description: Open the main menu (shop, teleport, quests, kits, etc.)
example: menu
permission: essentials.menu
keywords: open menu, where is the shop, claim kit, where are the quests
````

> On a Chinese-language server the built-in section uses the field names `说明:` / `示例:` / `权限:` / `关键词:`; the format is identical. The built-in section follows `settings.language` and is aligned automatically; your own custom section is never translated automatically — keep writing it with the English field names shown above, the parser accepts either set.

---

## Why It's Written This Way (each choice serves a specific link in the chain)

| Choice | Which link it serves | Why |
|---|---|---|
| Command name as the `##` heading, **no `/`** | Parsing + prompt injection | The parser splits command entries by `##`; the heading is the command name itself, so the LLM directly sees the fillable `command` value |
| `example:` gives the full invocation (with arguments) | Teaches the LLM the command value | Explicitly tells the LLM what to fill and that it has **no `/`**; parameterized commands (e.g. `tpa player_name`) rely on the example to show the argument format, reducing mistakes |
| `permission:` filled with the accurate server permission node | **Dynamic per-player filtering** | CommandSkill implements `DynamicContextProvider` and filters each entry against the player's current permissions: if the player lacks `essentials.home`, `home` is never injected for them — the AI neither sees nor attempts it (no unauthorized commands get executed) |
| `keywords:` stacks Chinese/colloquial synonyms | Improves recognition accuracy | When a player says "go home / back to spawn" in their language, these words help the LLM match the right command entry |
| `description:` clarifies the command's boundaries and limits | Reduces LLM misuse | One sentence stating "what it can do / when it can't" (e.g. "you only go after they accept") prevents the AI from forcing a command in an unfit scenario |
| Only server custom commands — not "pay money / check market" | The command skill is a fallback | Requests covered by dedicated skills (economy / market) are handled by those skills; writing them here only muddies the match |
| One command per `##` block | Recall completeness | Each command is injected as an independent entry, giving the LLM everything it needs to produce the command (description + example + keywords) |

---

## Two Important Reminders

1. **The command document does NOT enter the HanLP dictionary**: corpus seeding (auto-populating the dictionary) only scans the `knowledge/` directory, **not `commands/`**. So whether you write `/back` in full in the command document has no effect on tokenization. Command recognition relies on the structured fields above + the prompt — NOT on keyword tokenization recall. This differs from the old mechanism.

2. **Always give an example for parameterized commands:** for things like `home main-base` or `tpa Steve`, just writing "teleport to a player" lets the LLM fill it wrong; a concrete example (`example: tpa player_name`) makes the LLM follow the argument format.

---

## Ops

| Action | Command | Purpose |
|---|---|---|
| Reload the command document | `/kila reload` | Run after editing `commands/commands.md` to apply immediately (no server restart needed) |
| Command document health check | `/kila doctor` | The self-check inspects the command skill's entries (`hasCommandEntries`); if the document is empty or malformed it will warn |

> Edits to the command document are **hot-reloadable**: run `/kila reload` after editing, no restart required. After switching `settings.language`, the same `/kila reload` realigns the built-in section with the new language's template and leaves your custom section untouched (the full file as it was before the sync is kept as `commands.md.bak` in the same folder).

---

## Checklist

Go through this when optimizing any command document:

- ☐ One command per `##` heading, and the heading has **no leading `/`**?
- ☐ Each command has the required `description:` field (the whole entry is skipped when missing)? (`example:` falls back to the command name, `permission:` is treated as unrestricted when missing — still fill them as needed)
- ☐ `permission:` is the **accurate server permission node** (e.g. `essentials.home`)?
- ☐ `example:` gives the full invocation and has **no `/`** (e.g. `home [home_name]`, not `/home`)?
- ☐ Parameterized commands provide a concrete argument placeholder in `example:` (e.g. `tpa player_name`)?
- ☐ `keywords:` lists several colloquial / native-language phrasings players might use?
- ☐ Nothing that a dedicated skill already covers (economy / market)?
- ☐ The file is at `commands/commands.md`, UTF-8 encoded?
- ☐ After editing you ran `/kila reload`, and `/kila doctor` passed the self-check?

---

## Related Documentation

- [Knowledge Base Guide](./Knowledge%20Base%20Guide.md) - knowledge-base retrieval mechanism, segmentation strategy, scoring algorithm (the command document does NOT use this)
- [Knowledge Base File Template](./Knowledge%20Base%20File%20Template.md) - general knowledge-base template and rules
