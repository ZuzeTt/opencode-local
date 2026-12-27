# Translating the Android app

App text lives in Android string resources. OpenCode Local maintains UI text in **English** and
**Russian**; other upstream locales were removed and fall back to English.

## Where the text is

Each module has its English text in `src/main/res/values/` and Russian in
`src/main/res/values-ru/`:

| File | What it holds |
| --- | --- |
| `core/src/main/res/values/strings_common.xml` / `strings.xml` | Shared words and language tag. |
| `server/src/main/res/values/strings.xml` | Connection and server messages. |
| `app/src/main/res/values/strings.xml` | Connection screen and server form. |
| `feature/<name>/src/main/res/values/strings.xml` | That feature's screens. |
| `feature/settings/src/main/res/values/strings_onboarding.xml` | Onboarding / What's New. |
| `feature/settings/src/main/res/values/strings_whatsnew_entries.xml` | What's New entries. |

`python3 scripts/translations.py ru` lists missing or mismatched Russian strings.

## Maintaining Russian text

When adding or changing an English string, add or update the matching entry in the `values-ru`
file in the same module. Keep the `name`, placeholders (`%1$s`, `%2$d`), escaping (`\'`, `\n`,
`&amp;`) and plurals consistent with English. Entries marked `translatable="false"` stay English.

Run the check:

```sh
python3 scripts/translations.py ru
android/scripts/check.sh
```

`android/scripts/check.sh` runs `translations.py ru` before assembling, linting and running the fork
unit tests. It fails on missing strings, placeholders/plurals/escaping that differ from English, or
strings that no longer exist in English. Text that only looks untranslated is a warning.

The upstream model-assisted translation scripts (`scripts/translate.py`) target the desktop app's
many locales and Anomaly Console models; they are not required for the fork's English/Russian
maintenance. If you want to add another language, copy the English files to a `values-<code>`
folder, translate them, set the language tag and add the code to the app's language list, then
extend `translations.py`/`check.sh` accordingly.

## Writing new text

- Put text in the module's `strings.xml`, never in a Kotlin literal.
- In composables use `stringResource` / `pluralStringResource`. Outside composables (reducers,
  models, enums, errors) use `localized(R.string.x)` / `localizedPlural(R.plurals.x, count, count)`
  from `ai.opencode.core.strings`.
- Call `localized` inside a function or `get()`, never in a `const val`, top-level `val` or enum
  constructor argument: those capture the language once at startup.
- One resource per sentence; do not build sentences from translated pieces or compare/store
  translated text (use an ID or enum).
- Format dates and numbers for display with `appFormattingLocale()`.
- Logs, model prompts/tool descriptions, text sent to a model, exported Markdown, developer-only
  screens and brand names stay English.

## Known limits

- Text already held in state when the language changes (an open alert, a loaded list) stays in the
  old language until that state is rebuilt or the app restarts.
- Voice calls transcribe and speak English only.
