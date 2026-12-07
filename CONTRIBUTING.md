# Contributing to Mojimichi

Thank you for helping. Most of Mojimichi is data and writing, so you don't need to be a
programmer to make a real difference: a corrected Indonesian meaning or a better mnemonic helps
every learner who meets that kanji.

## Ways to help

| You want to… | Where it happens | How |
|---|---|---|
| Report something wrong | GitHub issues | The flag icon in the app, or a [new issue](../../issues/new/choose) |
| Fix an Indonesian meaning | `content/translations/id/` | Pull request ([below](#indonesian-meanings)) |
| Make a right answer count | `content/answers/` | Pull request ([below](#extra-answers)) |
| Improve or review a mnemonic | `content/mnemonics/` | Pull request ([below](#mnemonics)) |
| Fix an English meaning, reading, stroke order or pitch accent | Upstream data (JMdict, KANJIDIC2, KanjiVG, Kanjium) | Report it upstream ([below](#english-meanings-readings-and-other-dictionary-data)) |
| Rename a component or a sound keyword | `content/components.toml`, `content/sound_keywords.toml` | Open an issue first |
| Change which kanji are taught, or the levels | `tools/dictbuilder` | Open an issue first ([below](#kanji-and-levels)) |
| Fix a typo in the app's text | `EnStrings.kt`, `IdStrings.kt` | Pull request ([below](#app-text)) |
| Change code | `composeApp/`, `tools/` | Pull request ([below](#code)) |

Small fixes can go straight to a pull request. For anything that changes how the course works
(levels, names, keywords, scheduling), please open an issue first so we can agree on it.

## Setting up

You need Python 3.11+ for content work, and JDK 17+ and the Android SDK to build the app.

```bash
cd tools/dictbuilder
python3 -m dictbuilder fetch     # downloads the pinned open data (~30 MB), once
python3 -m dictbuilder build     # builds the dictionary, including your content changes
```

`build` validates everything it reads and stops with a message if something is wrong, so running
it is the quickest way to check a content change. Before sending a pull request, also run:

```bash
python3 -m dictbuilder check-mnemonics 1 98      # if you touched mnemonics
python3 -m unittest discover tests               # pipeline tests
python3 -m dictbuilder coverage --write          # refresh docs/COVERAGE.md if you changed content
cd ../.. && ./gradlew :composeApp:testDebugUnitTest   # app tests (needs the built dictionary)
```

## Indonesian meanings

The Indonesian meanings were machine-translated from the English ones and are shown with a
"Terjemahan" (translated) tag until a person has reviewed them. Reviewing them is one of the most
useful things you can do. [docs/COVERAGE.md](docs/COVERAGE.md) shows how much is translated and
reviewed so far, per language.

**Kanji** (`content/translations/id/kanji.json`), keyed by the kanji:

```json
"空": {
  "meanings": ["kosong", "langit", "kehampaan", "lowong", "vakum", "hampa udara"],
  "source_en": ["empty", "sky", "void", "vacant", "vacuum"],
  "verified": false
}
```

**Words** (`content/translations/id/words.json`), keyed by the JMdict entry number, with one
entry per English sense, in the same order (`"0"` is the first sense):

```json
"1245290": {
  "senses": {
    "0": {"glosses": ["langit", "udara", "angkasa"], "source": "translated", "verified": false},
    "1": {"glosses": ["cuaca"], "source": "translated", "verified": false}
  }
}
```

The entry number is shown in the issue the app opens (`w:1245290:空` is 空 read そら), or search for the word on
[jisho.org](https://jisho.org) or in `dict.db` (`SELECT ent_seq FROM word WHERE primary_form = '空'`).

Guidelines:

- Learners type these as answers, so keep them **short glosses**, not explanations: 1–4 per sense,
  the most common first, lowercase. A short note in parentheses is fine: `pergi (ke suatu tempat)`.
- Verbs: the common active form first, then the root if it is also common (`menulis`, `tulis`).
  Adjectives in their plain form (`besar`).
- Standard Indonesian (KBBI spelling). Keep loanwords Indonesians really use (`internet`).
- Translate the **Japanese** word, using the English only as a guide: English glosses are often
  ambiguous ("bank", "spring").
- Don't edit `source_en`: it records what was translated.
- When you have checked an entry (or a word's senses), set `"verified": true`. The "translated"
  tag then disappears in the app. Only verify what you have actually checked.

## Extra answers

Learners type meanings from memory, so besides the meanings shown, other right answers should
count: synonyms, other forms of the same word, other spellings. These live in
`content/answers/<lang>.json` (`en.json`, `id.json`), keyed like the mnemonics plus `w:<entry number>`
for words (it applies to every spelling of the word). They are accepted but never shown.

```json
"w:1387210": ["sebelum", "dahulu", "dulu", "terlebih dahulu"],
"k:先": ["dahulu", "duluan", "terdahulu"]
```

The app already ignores case, punctuation, notes in parentheses, a leading "to"/"a"/"the" or
"yang", a trailing "-nya", and small typos, so don't add variants that differ only in those.
Add only answers that really mean what the item means. The first lists were drafted by AI
(`python3 -m dictbuilder draft-answers id`), so if you see a wrong one, removing it is just as useful.

## Mnemonics

Every component and kanji has a meaning mnemonic, and every kanji a reading mnemonic, in English
(`content/mnemonics/en/`) and Indonesian (`content/mnemonics/id/`):

```json
"k:休": {
  "meaning": "A PERSON (SIDE) leans against a TREE to REST.",
  "reading": "Wait for your CUE (きゅう), then take a REST.",
  "draft": true
}
```

Keys are `c:<component>` for components (meaning only) and `k:<kanji>` for kanji. All of them were
written by AI: `examples.json` holds the first ones, written interactively to set the
style and used as examples when generating the rest; the `levelNN.json` files hold the generated
ones, grouped by the level the item is taught in. None has been reviewed by a person yet, so all are
marked as drafts and show a "draft" label in the app.

To **review** a draft, check it against the rules below, fix what's needed, and set
`"draft": false`. To **write** one from scratch, look up the facts first:

```bash
python3 -m dictbuilder brief 12 12     # meanings, taught reading, sound keyword and parts for level 12
```

Rules:

- **Meaning**: a tiny story built from the item's parts, using their names in CAPITALS (component
  names, or the meaning of a part that is itself a kanji), ending on the kanji's main meaning in
  CAPITALS. For components, describe the shape so it looks like its name.
- **Reading**: the taught reading appears **exactly once**, in parentheses, in hiragana:
  `(きゅう)`. No other kana in parentheses, and don't mention other readings.
  - On'yomi: put the reading's sound keyword (from `content/sound_keywords.toml`, the English one
    in English and the Indonesian one in Indonesian) in CAPITALS right before it, in a sentence
    that links the keyword to the meaning.
  - Kun'yomi: teach it through a common real word that uses the kanji with that reading.
- **Indonesian** mnemonics use the Indonesian names and keywords and should read naturally; they
  don't have to translate the English story.
- 1–3 short sentences, family-friendly, nothing about politics, religion, real people or brands,
  and nothing taken from other courses.

`check-mnemonics` catches the mechanical mistakes (wrong or missing reading, unknown keys, missing
entries); the build also rejects a reading mnemonic that teaches the wrong reading.

## English meanings, readings and other dictionary data

English meanings, readings, word lists and example sentences come from open dictionaries that
many apps share, so errors are best fixed at the source, where the fix helps everyone:

- Words and English glosses: [JMdict](https://www.edrdg.org/jmdict/j_jmdict.html) (EDRDG), which
  accepts corrections through its online editor.
- Kanji meanings and readings: [KANJIDIC2](https://www.edrdg.org/wiki/index.php/KANJIDIC_Project) (EDRDG).
- Stroke order: [KanjiVG](https://github.com/KanjiVG/kanjivg).
- Pitch accent, JLPT levels, look-alikes: [Kanjium](https://github.com/mifunetoshiro/kanjium).
- Example sentences: [Tatoeba](https://tatoeba.org).

If it affects Mojimichi badly, also open an issue here so we know. Once fixed upstream, the next
data update (`python3 -m dictbuilder fetch --update`) brings it in.

Which reading a kanji's lesson teaches is chosen by the pipeline from how the kanji is used in
common words (an on'yomi is preferred when it is common enough). If a choice looks wrong, open an
issue.

## Adding a language

Translation coverage is tracked per language folder, so a new language appears in
`docs/COVERAGE.md` and in the app (Settings → Data sources) as soon as it has content. Making it a
full language of the app is a bigger job; please open an issue first. It needs:

1. Content: `content/translations/<code>/` (kanji and word meanings, same format as `id/`) and
   `content/mnemonics/<code>/`.
2. A name for every component and a sound keyword per reading. These are columns in
   `content/components.toml` and `content/sound_keywords.toml` (`name_id`, `id`) and in the
   dictionary schema (`component.name_id`, `kanji.meanings_id`), which today exist for
   Indonesian only, so they need a per-language form first.
3. The app: a `Lang` entry (`core/model/Items.kt`) and a `Strings` implementation for the
   interface (`ui/i18n/`).
4. The AI drafting prompts in `tools/dictbuilder` (`translate.py`, `generate.py`) are written for
   Indonesian and need a version for the new language.

## Kanji and levels

The course is generated, not hand-made: every Jōyō kanji, then every Jinmeiyō kanji, ordered by
frequency, school grade and JLPT level, with each kanji's parts taught before it. Levels hold 30
kanji, and each kanji brings about 3 words. The rules live in
`tools/dictbuilder/dictbuilder/learning_path.py` and the settings in `build --kanji-per-level` and
`--words-per-kanji`.

Changing them moves items between levels for everyone who is already studying, so please open an
issue first describing what you'd like to change and why. Progress is stored per item, so nobody
loses what they learned.

## Component names and sound keywords

Component names (`content/components.toml`) are the answers learners type, and sound keywords
(`content/sound_keywords.toml`) are reused by every reading mnemonic for that reading. Changing one
means updating every mnemonic that uses it, so open an issue first. Component names must stay
unique, and a component's `key` must never change.

## App text

Interface text lives in `composeApp/src/commonMain/kotlin/dev/laxa/mojimichi/ui/i18n/`:
`EnStrings.kt` (English) and `IdStrings.kt` (Indonesian). A new piece of text is declared in
`Strings.kt` and added to both files.

## Code

- Build and run with `./gradlew :composeApp:installDebug`; see the README for details.
- Keep changes focused, match the style of the surrounding code, and add or update tests for
  behaviour you change.
- Run the tests listed under [Setting up](#setting-up) before opening a pull request.

## Using AI tools

You're welcome to draft translations or mnemonics with AI tools, as the project itself does. Say
so in your pull request, and leave `"draft": true` / `"verified": false` unless you have checked
the result yourself.

## License

By contributing, you agree that your contributions are licensed under the project's licenses:
code under the [Apache License 2.0](LICENSE), and content in `content/` under
[CC BY-SA 4.0](content/LICENSE.md).
