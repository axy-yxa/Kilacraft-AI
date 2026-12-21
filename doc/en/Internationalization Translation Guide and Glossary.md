# Kilacraft-AI Internationalization Translation Guide and Glossary

> **Last Updated**: 2026-12-21
> **Scope**: For developers and AI coding agents. Explains the boundaries between the two i18n systems of Kilacraft-AI, the translation maintenance workflow, key and placeholder conventions, terminology, and the checklist for adding a new language. Server owners who want to customize player-visible text should read the Server Owner Guide.

---

## 1. Boundaries of the Two Systems

| Aspect | `language.yml` / `language_<lang>.yml` | `i18n/messages_<lang>.yml` |
|---------|----------------------------------------|----------------------------|
| Used for | Player-visible command and interaction text that server owners may customize | Console logs, internal messages, skill result text, text fragments handed to the LLM |
| Loaded by | `config.LanguageManager` (Bukkit YAML) | `i18n.I18nService` (SnakeYAML) |
| Key form | YAML path keys: `commands.reload-success`, `help.reload` | **Original Chinese text**: `"配置已重载！"` |
| Default value | Every read site in `LanguageManager` carries a hard-coded Chinese default | In `zh` mode no table is read; the key is returned as-is |
| Missing key | Falls back to the Chinese default in code | Silently falls back to the Chinese key (caught by the contract tests) |
| Owner customization | Supported; the external file overrides the JAR baseline | **Not supported**; read only from inside the JAR, never written to the data folder, no override |
| File loading | JAR baseline + external file in the data folder (new keys are filled in automatically) | Read only from the JAR resource `i18n/messages_<lang>.yml` |

**The boundary that is easy to confuse**: skill result text (`SkillResult.message`) goes through `messages_<lang>.yml`, even though it is ultimately relayed to the player by the AI or shown in results; `language.yml` only covers fixed player-facing text emitted directly by commands and interaction entry points — it does not handle LLM prompts or logs.

**Other customizable language config files** (same model: JAR baseline + external file in the data folder):

- `intent_prompts[_<lang>].yml` — intent recognition prompts
- `personalities[_<lang>].yml` — personality prompts
- `skills/<package>/<Skill>[_<lang>].yml` — skill descriptions, action descriptions and hints
- `commands/commands[_<lang>].md` — command documentation (the built-in section is synced by `CommandDocumentSync`, the custom section is preserved)

**`_<lang>`-suffixed fields in regular config files** (`config.yml`, `llm.yml`, `behavior.yml`, `admin.yml`, `database.yml`, `output.yml`, `knowledge.yml`) are ordinary configuration and keep following the "never overwrite once it exists" rule; non-source languages read `_<lang>` → `_en` → the base field in that order.

---

## 2. Key Conventions in `messages_<lang>.yml`

`I18nService` uses the **original Chinese text as the key**: in `zh` mode the key is returned as-is; in other languages the table is looked up, and **a key that is not in the table silently falls back to Chinese**.

- **Exact character match**: punctuation, full-width vs. half-width, spaces and brackets must be identical to the literal in code.
- **Use `{}` placeholders for dynamic content**: `I18nService.tr("已加载 {} 个配置", count)`; do not concatenate strings — the concatenated text will not match any key.
- **Placeholder count and order**: the number of `{}` in the English translation must equal the Chinese key; use indexed placeholders `{0}`, `{1}` to reorder (see §2.1).
- **`String.format` templates**: the `%s` / `%d` sequence must match the Chinese key, and the template itself must be translated via `I18nService.tr(...)` before formatting.
- **Logging**: all logs must go through `PluginLoggerUtil`; never call `plugin.getLogger()` directly.
  - Dynamic (with variables): `info("Module", "已加载 {} 个配置", count)`
  - Dynamic + exception: `error("Module", I18nService.tr("失败: {}", msg), e)` (the exception must be a separate argument)
  - A new log **module name** (the first argument) must also be registered in the `modules:` section at the top of `messages_en.yml`.
- **Skill results**: `SkillResult.success/failure/needInfo` and `SkillResultFormatter.skipped` translate the message passed in, so Chinese literals can be passed directly.
- **Full-width punctuation**: a lone `：`, `（`, `）`, `、`, `，`, `【` or `】` used as output must go through `I18nService.tr("：")`; punctuation used for data processing (`contains`/`split`/`startsWith`, etc.) is exempt.
- **Zero overhead in Chinese mode**: in `zh` mode no translation table is loaded and `tr` returns the original key; changes must not alter Chinese output (including existing full-width punctuation).
- **Single entry point for the current language**: business code reads language capabilities only through the `LanguageProfile` returned by `LanguageRegistry.current()` (`sourceLanguage`, `resourceSuffix`, `keySuffixes()`, etc.). The old language-check entry points on `I18nService` / `ConfigManager` (`isZh()` / `isChinese()` / `getLanguage()`, etc.) have been removed and must not be reintroduced, and business code must never compare against the literals `"zh"` / `"en"` directly. Language codes, the fallback language, resource suffixes and vocabulary directories may only appear in `LanguageRegistry` / `LanguageProfile`; `LanguageRegistry.configure` may only be called from `ConfigManager.loadConfig()`.

### 2.1 Placeholders

- `{}`: replaced in argument order; the existing 1000+ messages use this form.
- `{0}`, `{1}`…: replaced by argument index; may repeat and reorder, used to adjust word order in translations; unrecognized braces are left as-is, and a missing argument leaves the placeholder in place. The set of indexed placeholders in a translation (occurrence count per index) must match the Chinese key.
- `%s` / `%d`: only for `String.format` templates; not processed by the `{}` filling of `I18nService`.

### 2.2 Plurals

Chinese and English currently split by `count == 1` into two Chinese keys (e.g. `{}挂了 1 次` / `{}挂了 {} 次`), with one translation each. In English avoid forms like `You's` that attach `'s` to a pronoun; keep the same style as the existing `You had ...` phrasing. Languages that need `one/few/many/other` plural categories (e.g. Russian) should be evaluated before such a language is actually added — either a lightweight plural suffix (`tPlural`) or ICU MessageFormat — rather than pulling a plural engine into the current Chinese/English implementation up front.

---

## 3. Audit, Tests and Maintenance Workflow

For every change that adds or modifies Chinese text:

1. Run the audit:
   ```bash
   mvn -o test -Dtest=MessagesEnRegistryContractTest,I18nLanguageCoverageTest
   ```
2. Read the report `target/i18n/audit-report.txt`. It lists problems by tag with their location (`file:line`, key, source context):
   - `MISSING_MODULE` / `MISSING_TR_KEY` / `MISSING_LOG_KEY` / `MISSING_FACTORY_KEY` / `MISSING_FORMAT_KEY`: keys or module names that are not registered;
   - `PLACEHOLDER_MISMATCH`: the `{}` count or `%s/%d` sequence of an English translation does not match the Chinese key;
   - `ENGLISH_VALUE_TRANSLATABLE`: an English translation still contains Chinese or full-width punctuation;
   - `BARE_PUNCTUATION`: a lone full-width punctuation mark not routed through translation;
   - `STALE_KEY`: entries no longer referenced by any source literal or other resource (report only, does not fail);
   - `DYNAMIC_TR_KEY` / `DYNAMIC_LOG_KEY` / `DYNAMIC_LOG_MODULE`: call sites the static scan cannot resolve (variables, ternaries, enum values, etc.) for manual review;
   - `MISSING_LANGUAGE_RESOURCES`: language files, skill configs, command docs, vocabulary or `_<lang>` config fields missing for a supported language.
3. Write the missing entries into `messages_<lang>.yml` (or the corresponding language resource) following the glossary and style rules in this document.
4. Review the `git diff` (only the added/modified entries need review), then run `mvn -o clean test` for the full regression.

An AI coding agent may draft translations from the report and the glossary, but translations must pass placeholder/format validation and a human diff review before they are committed; never call an online translation service at build time.

`target/i18n/audit-report.txt` is a diagnostic artifact and is not committed. The translation table is a pure translation table inside the JAR: after upgrading the plugin, new and modified translations take effect automatically, and releases no longer ask owners to delete `i18n/messages_en.yml`.

---

## 4. Translation Style and Glossary

### 4.1 Style Rules

- English translations use natural, concise English; log and prompt sentences are capitalized, and the ending `!` / `.` follows the tone of the original — do not add Chinese full-width punctuation.
- Chinese full-width punctuation becomes English half-width equivalents (`,`、`:`、`(`、`)`, etc.); `§` color codes are kept as-is.
- Placeholders `{}`, `{0}`, `%s`, `%d` are kept as-is, with matching count, type, order and meaning; never translate inside a placeholder.
- Keep the following untranslated: command names (`/kila ...`), permission nodes (`kilacraft.*`), config keys, placeholders, `§` color codes, brand/plugin names (Kilacraft-AI, GlobalMarketPlus, MythicMobs, CMI, Spark, Vault, PlaceholderAPI, etc.).
- Skill identifiers (e.g. `bukkit_player_info`, `web_search`), action names and JSON field names are kept as-is.
- Player-facing explanations use second person `you`; console logs use impersonal statements (avoid `I/we`).

### 4.2 Minecraft Terms

| Chinese | English |
|---------|---------|
| 主世界 | Overworld |
| 下界 | Nether |
| 末地 | The End |
| 生物群系 | Biome |
| 生物 / 实体 | mob / entity |
| 附魔 | Enchantment |
| 药水效果 | Potion Effect |
| 进度 | Advancement |
| 坐标 | coordinates |
| 红石电路 | redstone circuit |
| 物品栏 / 背包 | inventory |
| 主手 / 副手 | main hand / off hand |
| 生存模式 / 创造模式 / 冒险模式 / 旁观模式 | Survival / Creative / Adventure / Spectator mode |
| 和平 / 简单 / 普通 / 困难（难度） | Peaceful / Easy / Normal / Hard |
| 村庄 / 村民 | village / villager |
| 掉落物 | drops |

### 4.3 Plugin Terms

| Chinese | English |
|---------|---------|
| 技能 | skill |
| 动作 | action |
| 意图识别 | intent recognition |
| 续体 / 待确认续体 | pending resume / pending action |
| 裁决 | verdict |
| 执行轨迹 | execution trace |
| 对话推荐 | suggestions |
| 联网搜索（原生） | web search (native search) |
| 网页抓取 | web fetch |
| 生命周期钩子 | lifecycle hook |
| 玩家画像 | player profile |
| 社交关系 | social relations |
| 自定义监听 | custom watch |
| 跨玩家监控 | player watch |
| 知识库 | knowledge base |
| 连接池 / 缓存 | connection pool / cache |
| 重载 | reload |
| 配置项 / 配置段 | config key / section |
| 健康监控 / 诊断报告 | health monitoring / diagnostic report |
| 主线程 / 异步线程 | main thread / async thread |
| 宿主机 / 服务端 | server / server core |

### 4.4 Common Sentence Patterns

- `已...` → `...ed` / `Successfully ...`, chosen by context; avoid stacking `Successfully` everywhere.
- `无法...` → `Failed to ...` / `Unable to ...` (prefer `Failed to ...` in logs).
- `...失败: {}` → `Failed to ...: {}`.
- `未找到...` → `... not found` / `No ... found`.
- `你没有权限...` → `You don't have permission to ...`.
- `请...` → `Please ...`; prompts aimed at the LLM keep the original system tone and JSON constraints.

---

## 5. Checklist for Adding a Language

Using `ru` as an example (`LanguageRegistry.codes()` and the audit tests report every gap):

1. Register a `LanguageProfile` for `ru` in `LanguageRegistry`: language code, `sourceLanguage=false`, resource suffix `_ru`, `TextProcessor` factory, language and thinking directive, vocabulary directory, whether to append enum tokens, search/update source preferences, etc.
2. Add `src/main/resources/i18n/messages_ru.yml`: translate the full key set of `messages_en.yml` (the `I18nLanguageCoverageTest` failure report lists missing keys; copying English as a placeholder is fine while incomplete — at runtime it falls back to English by design).
3. Add `language_ru.yml` (matching the path keys of `language.yml`), `intent_prompts_ru.yml`, `personalities_ru.yml`, `skills/**/*_ru.yml`, `commands/commands_ru.md`, `internal/vocabulary/ru/items.txt`.
4. Add `_ru` versions of the language fields in the 7 config files (currently 24 dual-language fields, incl. prompts, messages, sidebar width, custom dictionary).
5. Run the audit until `MISSING_LANGUAGE_RESOURCES` is empty; then run `mvn -o clean test`.
6. Update the `settings.language` description in `config.yml` and the owner documentation as needed.

What the audit covers automatically: all static keys, module names, placeholders, file existence and structure, paired skill configs, `_<lang>` config fields, unregistered languages. What still needs human judgment: whether `TextProcessor` needs a dedicated implementation, prompt semantics and quality, plural rules, terminology and proper-noun translation.
