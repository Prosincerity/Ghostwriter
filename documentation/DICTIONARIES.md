# Dictionaries

Use this guide to install pronunciation indexes, publish compatible archives and check search results.

## Use dictionaries

1. Open **Settings → Download Dictionaries**.
2. Choose English (`en`), German (`de`) or Turkish (`tr`). Download **Wiktionary Kaikki**, **eSpeak NG generated** or both.
3. In the editor, select **Dictionary** to open **Rhyme Search**.
   Choose an installed language and a [search mode](#search-modes).
4. Enter a query. Use **Previous** and **Next** to page through results.

Opening the downloads screen checks the latest stable
[Ghostwriter Dictionary release](https://github.com/Prosincerity/Ghostwriter-Dict/releases/latest).
**Check for updates** repeats the check. Only a selected download transfers an archive.
Editing and search use local data. See [data licenses](../THIRD_PARTY_LICENSES.md) for attribution.

| Situation | Action |
| --- | --- |
| Download interrupted | Retry. The installer removes the staging file and retains usable installations. |
| Update available | Install the new version or keep searching the older index offline. |
| Local files unreadable | Restore access, then select **Check for updates** to rescan. Other readable sources remain available. |
| Free storage | Remove a source to delete its versions and partial downloads for that language. |

## Release manifest and installation

[`DictionaryReleaseCatalog`](../app/src/main/java/com/prosincerity/ghostwriter/dictionary/data/DictionaryReleaseCatalog.kt)
uses [`dictionary_release.json`](../app/src/main/assets/dictionary_release.json) as the baseline.
It accepts a valid cached catalog with an equal or later `publishedAt`.
A failed refresh leaves the selected catalog intact.

Publish each rebuild under a fresh stable tag. Supply the following assets
for a release marked latest.

| Asset | Requirement |
| --- | --- |
| `<lang>_<version>.db.gz` | One Wiktionary archive per language |
| `<lang>_espeak_<version>.db.gz` | One eSpeak archive per language |
| `dictionary-format-3` | Exactly one format marker. Only the bundled tag may omit it. |
| `SHA256SUMS` | One SHA-256 per archive. Use basenames or paths ending in the basename. |

The marker filename declares the format. Change its number with the format.
Keep incompatible releases off latest while supporting clients that ignore markers.
The app rejects an incompatible marker even on the bundled tag.

The catalog checks `published_at` against the selected release and rejects drafts,
prereleases, ambiguous assets, unexpected download URLs and conflicting digests.
It uses GitHub's compressed sizes and caches validated metadata in `dictionaries/release.json`.

[`DictionaryInstaller`](../app/src/main/java/com/prosincerity/ghostwriter/dictionary/data/DictionaryInstaller.kt)
stages each database under `filesDir/dictionaries/<lang>/<tag>/`.
It checks the SQLite header, compressed size and SHA-256 before activation.
The final files are `wiktionary.db` and `espeak.db`.

Installation and read-only lookup require SQLite `user_version` 3 and these
columns in the `dictionary` table.

| Column | Meaning |
| --- | --- |
| `word` | Written headword |
| `ipa` | Display pronunciation |
| `ipa_reversed` | Reversed phoneme tokens |
| `assonance_reversed` | Reversed vowel key |

[`IpaKeyCodec`](../app/src/main/java/com/prosincerity/ghostwriter/dictionary/domain/IpaKeyCodec.kt)
serializes escaped token fields separated by ASCII spaces. Search uses the stored
keys for indexed scans and checks candidate sounds in Kotlin.

## Pronunciation lookup

`DictionaryHeadword` normalizes Unicode to NFC, converts subscript digits and
applies language-aware lowercase mapping, including Turkish `I` and `İ`.
Single letters, spaces and punctuation fail the headword filter.
[Double rhyme](#double-rhymes) handles two-word input separately.

`DictionaryPronunciations` reads all installed variants, Wiktionary first.
The [bundled engine](ESPEAK_NATIVE.md) can add a query variant when Wiktionary
supplies a pronunciation. In **Rhyme**, it can also generate a missing query IPA.
Generation never inserts rows or supplies result words.

## Search modes

[`DictionarySearchPlan`](../app/src/main/java/com/prosincerity/ghostwriter/dictionary/data/DictionarySearchPlan.kt)
orders the search stages. `DictionarySearch` returns up to 60 words per ordinary
page, excludes the query spelling and removes duplicate headwords.

| Mode | Match |
| --- | --- |
| Rhyme | Sounds from the stressed vowel through the end |
| Assonance | Complete vowel patterns, then shorter vowel suffixes |
| Word prefix | Written prefix after normalization, using case-sensitive matching |
| Word suffix | Phoneme endings, longest eligible overlap first |
| Double rhyme | Two German pronunciation anchors |

`DictionarySearchSession` cancels obsolete queries and clears results when input
changes. Search checks for cancellation between scans. A database or native
call in progress can delay cancellation.

### Rhyme and suffix rules

`IpaSearchKeys` uses the last primary stress or, if absent, the last secondary
stress. Without stress marks, only a single-vowel pronunciation supplies a rime.

English and Turkish rhymes, word suffixes and double-rhyme anchors require
three overlapping phonemes, except for single-vowel inputs of at most four
phonemes. Multi-vowel inputs require at least two overlapping vowels.
Word suffix drops two leading phonemes per tier without crossing these limits.

German rhyme accepts short stressed endings and variants of diphthongs or
long vowels followed by R. **Ending matches** follow full rhymes when a later
long vowel and the sounds after it match. Single-vowel candidates come first.

`CompoundRhymeFilter` suppresses repeated compound endings in rhyme results.
Word suffix keeps compounds. English and German assonance group related forms
using spelling and pronunciation heuristics.

## German decompounding

`GermanDecompounder` tries the longest dictionary-backed head first and
backtracks if the modifier fails. Linking material stays on the modifier.
Inputs over 96 characters remain whole. Generated IPA cannot establish a split.

Derivational suffixes stay attached to known bases unless the head has
independent stress. Missing entries or stress marks can change the split.

### Regression examples

| Input | Expected analysis |
| --- | --- |
| `Hundehütte` | `Hunde + hütte` |
| `Wissenschaftskolleg` | `Wissenschafts + kolleg` |
| `Wissenschaft` | Whole derivation |
| `Gewehrschaft` | `Gewehr + schaft` |

See [decompounding tests](../app/src/test/java/com/prosincerity/ghostwriter/dictionary/domain/GermanDecompounderTest.kt)
for derivations, linking forms and exceptions such as `nahme` requiring `nehmen`.

## Double rhymes

Enter a German compound such as `Straßenbande` or exactly two words.
`DoubleRhymeSearch` uses the modifier and final head for a compound.
Both anchors need stored pronunciations. If a split fails, try two words.

- **Clean double rhymes** favor close rimes on both anchors. A strong final rime permits more variation on the first.
- **Loose double rhymes** include vowel-pattern matches and compatible endings with different stressed vowels.
- Attested compounds show their parts. A `+` joins constructed pairs. Component spellings do not repeat across pages.

Each section shows up to 60 results per page. Paging reuses the last selection
while the query and active database files match. See the [ranking tests](../app/src/test/java/com/prosincerity/ghostwriter/dictionary/data/DoubleRhymeSearchTest.kt)
and [installed-data probe](TESTING.md#targeted-dictionary-probe) for verification.
