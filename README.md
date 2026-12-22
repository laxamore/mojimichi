# Mojimichi 文字道

**The path of characters**: an offline kanji course and Japanese dictionary for Android, with meanings in English and Indonesian and an interface in English, Indonesian or Japanese.

Learn kanji and vocabulary with lessons, typed reviews and spaced repetition (FSRS). Skip levels you already know by passing strict exams. Practise writing stroke by stroke. Look up anything in a full offline dictionary, from inside the app or from any other app's text-selection menu.

## How Mojimichi was made

Mojimichi is vibe-coded: I built it with an AI coding assistant. The AI wrote nearly all of it while
I directed it: I decided what to build and how it should work, made the design choices, and tested
the app. In detail:

- **Code**: the Android app, the data pipeline, the tests and the tooling were written by AI.
- **Mnemonics**: all of them were written by AI. None has been reviewed by a person yet; the app
  marks them as drafts.
- **Indonesian meanings**: machine-translated by AI from the English dictionary data, not yet
  reviewed; the app marks them "Terjemahan" (translated).
- **Component names, sound keywords, the icon and the documentation**: also made with AI.
- **Dictionary facts** (meanings, readings, stroke order, pitch accent, example sentences) were not
  made by AI: they come from open dictionaries built by people, credited in
  [ATTRIBUTION.md](ATTRIBUTION.md).

So expect mistakes, especially in the mnemonics and translations. Corrections are very welcome; see
[CONTRIBUTING.md](CONTRIBUTING.md). Translation and review progress is in
[docs/COVERAGE.md](docs/COVERAGE.md).

| Home | Lesson | Review | Search | Word | Kanji |
|---|---|---|---|---|---|
| ![](docs/screenshots/home.png) | ![](docs/screenshots/lesson.png) | ![](docs/screenshots/quiz.png) | ![](docs/screenshots/search.png) | ![](docs/screenshots/word.png) | ![](docs/screenshots/kanji.png) |

## Features

**Study**
- Learning path of ~3,000 kanji (Jōyō, then Jinmeiyō) in 98 levels, with 98 components and ~5,500 words on the main track plus ~3,500 optional extra words.
- Components unlock kanji (component study can be turned off in Settings), kanji unlock words, an item reaches Sprout when it finishes its learning reviews (about 3.5 days if you get it right, 1.5 days in levels 1–2), and 90% of a level's kanji at Sprout levels you up: about a week per level at full speed.
- Lessons in batches, then typed reviews: meaning and reading are separate questions; romaji turns into kana as you type, so no Japanese keyboard is needed.
- Typo tolerance, hidden extra answers (synonyms, other word forms and spellings), your own synonyms, any reading of the taught kind (all on'yomi, or kun'yomi with or without okurigana), a "shake" for a reading of the other kind, and "I made a typo" undo.
- FSRS-5 scheduling with learning steps (4 h → 8 h → 23 h → 47 h; 2 h → 4 h → 8 h → 23 h in levels 1–2), leech detection and a workload guard (lessons pause when 150 items are at Seed; an optional daily new-item limit).

**Strict level skipping**
- Placement test (adaptive, ~15 minutes) suggests a level; nothing is unlocked by it.
- Level exams: every kanji of the level plus a third of its words, meaning and reading, one attempt, no hints, timed. Pass mark 90%.
- Results are per item: misses become lessons even when the level is passed; untested words are verified in later reviews (max 40 a day); a level reopens if more than 20% of its verifications fail.
- "I know this" on any dictionary page is a one-question check under the same rules. There is no way to mark something known without answering it.

**Writing**
- Stroke-order animations from KanjiVG.
- Trace, guided and from-memory modes; each stroke is checked for shape, direction and order.
- Optional writing reviews per kanji with their own schedule.

**Dictionary**
- ~219,000 JMdict words and ~10,000 kanji, offline.
- Search by Japanese, romaji or English (Indonesian when translations exist); conjugated forms are deinflected (食べなかった → 食べる, negative past).
- Radical search, handwriting search (ML Kit, one-time model download) and camera text lookup (ML Kit, on device).
- Kanji pages: readings, stroke order, components, words grouped by reading, look-alikes. Word pages: furigana, pitch accent, senses, conjugation table, example sentences.
- "Look up in Mojimichi" from text selection in any app, and Share-to-app.

**Your data**
- Daily automatic snapshots, export/import, daily backup to a folder you choose (e.g. one synced by Google Drive), Android Auto Backup.
- Restore replaces or merges; merging replays the combined review history through FSRS. Every restore takes a safety snapshot first.
- Lists, notes, your own mnemonics and synonyms. English and Indonesian interface.
- No account, no analytics, no ads. The only network use is the optional handwriting-model download.

## Repository layout

```
composeApp/                 Kotlin Multiplatform app (Android target)
  src/commonMain/kotlin/dev/laxa/mojimichi/
    core/                   pure logic: FSRS, kana, answers, deinflection, strokes, unlocks, exams, sessions
    data/                   dictionary + progress repositories, backups
    study/                  StudyService: the study rules in one place
    ui/                     Compose screens, theme, English/Indonesian strings
    platform/               interfaces implemented per platform
  src/commonMain/sqldelight/ dict.db and user.db schemas (dict schema is shared with the pipeline)
  src/androidMain/          Android implementations, widget, workers, manifest, icon
  src/commonTest/           unit tests; src/androidUnitTest/ integration tests on the real dictionary
tools/dictbuilder/          Python pipeline that builds dict.db from pinned open data
tools/icon/                 generates the launcher icon from KanjiVG strokes
content/                    curated content: component names (en/id), mnemonics, translations
docs/                       screenshots, translation coverage report (COVERAGE.md)
```

## Building

Requirements: JDK 17+, Android SDK (platform 36), Python 3.11+.

1. Build the dictionary (downloads ~30 MB of pinned sources, takes about a minute):
   ```bash
   cd tools/dictbuilder
   python3 -m dictbuilder fetch
   python3 -m dictbuilder build
   ```
   This writes `composeApp/src/androidMain/assets/dict.db` (~127 MB, ~55 MB compressed in the APK) and `ATTRIBUTION.md`. The build fails if validation checks fail (2,136 Jōyō kanji, readings, stroke data, prerequisite order…). The Gradle build refuses to run without it.

   To show the in-app "Report a problem" flag, set the GitHub repository it opens issues in, in
   `gradle.properties` or with `-P`: `mojimichi.issuesRepo=owner/name`. Without it the flag is hidden.

2. Build and install the app:
   ```bash
   ./gradlew :composeApp:installDebug
   ```
   APKs are split per CPU architecture (`arm64-v8a`, `armeabi-v7a`, `x86_64`); a release APK is about 63 MB.

3. Tests:
   ```bash
   ./gradlew :composeApp:testDebugUnitTest
   cd tools/dictbuilder && python3 -m unittest discover tests
   ```

### Updating the data

`tools/dictbuilder/sources.lock` pins every source to a release and SHA-256. To move to the newest releases:
```bash
python3 -m dictbuilder fetch --update && python3 -m dictbuilder build
```
JMdict's priority tags come from the raw `JMdict_e.gz`, which has no versioned releases; it is marked as a rolling source and its checksum is updated with a warning.

### Release signing

Create `keystore.properties` in the repository root (it is git-ignored):
```properties
storeFile=release.jks
storePassword=…
keyAlias=mojimichi
keyPassword=…
```
Then `./gradlew :composeApp:assembleRelease`. Without the file, release builds are signed with the debug key so they still install.

### iOS

The shared code (logic, data, UI) is Kotlin Multiplatform and has no Android dependencies; platform services sit behind interfaces in `platform/Platform.kt`. Adding iOS needs a Mac: add `iosArm64()`/`iosSimulatorArm64()` targets, an `iosApp` Xcode project, the SQLDelight native driver, and iOS implementations of the platform interfaces (speech, ML Kit, notifications, files).

## Content

- **Component names** (`content/components.toml`): all 253 RADKFILE components, named in English and Indonesian. Names are unique so an answer always identifies one component.
- **Mnemonics** (`content/mnemonics/<lang>/*.json`): `{"k:生": {"meaning": "…", "reading": "…", "draft": true}}`, for every component and kanji in English and Indonesian. All were written by AI: `examples.json` interactively, the `levelNN.json` files with `dictbuilder generate-mnemonics`. None has been reviewed by a person yet, so all show as drafts. The pipeline rejects a reading mnemonic that quotes kana which isn't the taught reading. Learners can also write their own in the app.
- **Indonesian meanings** (`content/translations/id/kanji.json`, `words.json`), for every kanji and word in the course, made with `dictbuilder translate-meanings`: `{"生": {"meanings": ["hidup", …]}}` and `{"1206900": {"senses": {"0": {"glosses": ["murid"], "verified": false}}}}`. Translations marked unverified are shown with a "Translated" tag and English is still accepted in reviews; a reviewer sets `"verified": true` (for a kanji, or per word sense).

## Contributing

Corrections to Indonesian meanings and mnemonics are especially welcome, no programming needed.
See [CONTRIBUTING.md](CONTRIBUTING.md) for how to fix translations, review mnemonics, report
dictionary errors upstream and build the app.

## Data sources and licenses

The generated dictionary database is CC BY-SA 4.0, built from JMdict, KANJIDIC2 and KRADFILE/RADKFILE (EDRDG), JmdictFurigana, KanjiVG, Kanjium (including Tanos JLPT data) and Tatoeba example sentences. See [ATTRIBUTION.md](ATTRIBUTION.md); the same credits are shown in the app under Settings → Data sources.

The study flow is inspired by spaced-repetition kanji courses in general; no content from any commercial course is used.

## License

Mojimichi mixes three licenses:

- **Code** (the app and `tools/`): [Apache License 2.0](LICENSE).
- **Content** in [`content/`](content/LICENSE.md) (Indonesian translations, mnemonics, component names,
  sound keywords): CC BY-SA 4.0. The translations adapt JMdict and KANJIDIC2.
- **App icon**: derived from KanjiVG, CC BY-SA 3.0.

The dictionary database built by `tools/dictbuilder` (`dict.db`, not stored in this repository) is
CC BY-SA 4.0. See [ATTRIBUTION.md](ATTRIBUTION.md) for every data source and its notice.
