# Dictionaries

This guide describes dictionary installation, pronunciation lookup, and search behavior.

## Use dictionaries

Languages are English (`en`), German (`de`), and Turkish (`tr`). Each has separate
Wiktionary-derived and eSpeak-generated indexes from
[Ghostwriter Dictionary](https://github.com/Prosincerity/Ghostwriter-Dict).

1. Open **Settings → Download Dictionaries** and install a source.
2. Open the editor's book button, select an installed language and mode, and search.
3. Use **Previous** and **Next** to page through words, IPA, and source labels.

Downloads require network access and offer progress, cancellation, and retry.
Use the remove button beside an installed source to free storage. Removal works
offline and deletes all versions of that language/source, including unusable
files and abandoned downloads. Other languages and sources remain installed;
the removed source can be downloaded again later.
Installed search works offline. Result words come from installed indexes.

## Release manifest and installation

Opening **Download Dictionaries** automatically checks the repository's latest
published stable GitHub release. **Check for updates** repeats the check.
The app reads explicit asset URLs and compressed sizes from GitHub, and hashes
from that release's `SHA256SUMS`. Validated metadata is cached locally; a failed
check retains the saved release and installed dictionaries. Editing and search
never check GitHub. Archive downloads and updates start only when selected.

[`dictionary_release.json` pins `kaikki-v20261030-r01` so downloads have a known
format-3 release before the first successful check. The app ignores metadata
cached by older builds and rejects a GitHub release published before the
currently selected release. Newer compatible releases can be discovered
without an app update.

Publish the six `.db.gz` assets, `SHA256SUMS` and a small text asset named
`dictionary-format-3` in a stable release marked
latest on GitHub. The marker filename declares the archive format. Change its
number when the format changes. Only the bundled tag may omit it. Missing,
duplicate or incompatible markers on new releases leave the saved catalog
in use. Keep incompatible formats off latest while supporting older clients
that ignore markers.

The supported names are `<lang>_<version>.db.gz` and
`<lang>_espeak_<version>.db.gz` for `en`, `de`, and `tr`; dates are not parsed.
Checksum entries can use archive basenames or paths such as `en/<archive>`.
Every archive must have one checksum. Missing or ambiguous assets, invalid
checksums, or conflicts with GitHub asset digests reject the release metadata.

`DictionaryInstaller.kt` streams decompressed data into versioned app-private
storage. It checks the SQLite header at the start of the download to reject
incompatible formats before writing a staged database. It verifies the full
archive's SHA-256 and size, then requires `PRAGMA user_version = 3` and checks the dictionary columns
before activating it. Reads and fallback discovery apply the same check. A
regenerated archive can replace an incompatible installation at the same path.
Publish a fresh release tag for each rebuild of an upstream snapshot.
Failed or cancelled installs remove staging files and retain usable format-3 data.
The downloads screen offers an update when an older release is available
offline but the selected latest release is missing. Failed updates retain that action
and the older database until a retry succeeds.

Downloaded databases are excluded from Android backup and the APK.
Search opens them read-only and never inserts generated pronunciations.
The required `dictionary` columns are:

| Column | Use |
| --- | --- |
| `word` | Written headword |
| `ipa` | Pronunciation variant |
| `ipa_reversed` | Reversed phoneme search key |
| `assonance_reversed` | Reversed vowel search key |

## Pronunciation lookup

`DictionaryPronunciations.kt` reads every variant from both installed sources,
with Wiktionary first. Each row supplies the original IPA for display, the
authoritative reversed fields for matching, and the normalized assonance key.
When a query word has a Wiktionary pronunciation, bundled eSpeak supplies an
additional variant. This applies to each German double-rhyme anchor. Phonetic
modes search across the combined variants.
In Rhyme mode, bundled eSpeak also supplies the query IPA when neither installed
source has a pronunciation. The app searches the installed indexes using that IPA.
Word prefix displays the variants and matches the written prefix. Its result
list contains each matching headword once. The engine’s separated
phoneme output supplies boundaries when its spelling agrees with the query IPA.

Lookup uses NFC, lowercase (including Turkish dotted and dotless I), normalized
subscript digits and the producer's curated alphabet. Punctuation, spaces, and
single-letter headwords are ineligible. German double rhyme accepts two
headwords as a phrase.

## Search modes

`DictionarySearchPlan.kt` orders search stages; `DictionarySearch.kt` scans
candidates and returns pages. Ordinary modes exclude the input spelling and
deduplicate result words. Different spellings may share a pronunciation.

| Mode | Match |
| --- | --- |
| Rhyme | Full stressed-vowel-through-end sequence, followed by separate German ending matches when eligible |
| Assonance | Complete vowel sequence, followed by shorter vowel suffixes |
| Word prefix | Written beginning, case-sensitive |
| Word suffix | Phoneme endings, longer matches first |
| Double rhyme | German compounds or two-word input; see below |

Rhyme uses the last primary stress, falling back to secondary stress.
An unstressed single-vowel pronunciation is eligible; an unmarked multi-vowel
pronunciation has no reliable rime. Candidates with shorter pronunciations
are scanned first within each source.

German Rhyme accepts the complete stressed ending at any length, including a
single vowel, two adjacent vowels, and a vowel followed by consonants. It checks
indexed spellings of the stressed diphthong, such as /aʊ/ and /aʊ̯/, and final R
after a long vowel, such as /iːr/, /iːɾ/, and /iːɐ̯/. Pronunciation variants are
evaluated independently.

For German words with a later long vowel, **Ending matches** follow the full
rhymes. This lets a name with early stress match a shorter word when the last
syllable is emphasized in a lyric. The last vowel, including its length, and
all following sounds must agree. Single-vowel words come first. Longer words
must also match the complete vowel pattern, allowing length differences before
the ending. When variants differ by a final plural or genitive /s/, only the
shorter ending supplies this additional group. The two groups share a page
and never repeat a headword.

English and Turkish Rhyme, Word suffix, and each Double-rhyme anchor apply
minimum overlap rules. A single-vowel input of up to four phonemes permits short
matches such as cat/hat. Other inputs require at least three phonemes in the
matching span. Inputs with multiple vowels require at least two vowels in that
span. Stress and tone markers do not count as phonemes.

Word suffix uses the whole input through four phonemes. Longer inputs use
suffixes of x-2, x-4, and so on, extending any tier that falls below the minimum
overlap. For example, writing can match lighting but cannot match baiting or
sing solely through their final vowel. Assonance already stops shorter tiers
at two vowels for multi-vowel inputs. Word prefix remains a spelling search.

Rhyme suppresses compounds that repeat the written and phonetic ending of the
query or an earlier result. German checks the dictionary-backed head's full
pronunciation against the ending and its stressed syllable. The same check
recognizes intact endings whose modifiers have no standalone dictionary entry.
German words with common verb prefixes can appear as rhymes when primary stress
falls within the base. Diphthong-only and long-vowel-plus-R endings also keep
distinct words that share a written ending.
Word-suffix mode retains compounds.

Assonance searches shorter complete input vowel keys first. Each exact key
visits both sources before the next key; fallback tiers run longest first.
Assonance and word-suffix searches prioritize Wiktionary within a tier.
Rhyme and word-prefix searches visit Wiktionary before eSpeak.

English and German assonance group compatible written and phonetic forms.
English favors a returned base form. German favors a compatible infinitive,
then pronunciation-prefix support and shorter spelling. These are heuristics,
not lemma lookup. Completed pages retain their selected forms.

Format 3 stores one escaped IPA field per token, separated by ASCII spaces.
Indexed binary range searches match whole fields, including attached stress,
and traverse notation between sounds. Kotlin checks each candidate's phoneme
sequence and stressed nucleus before accepting a rhyme.

## German decompounding

`GermanDecompounder.kt` tries the longest dictionary-backed head first and
backtracks when the modifier is unknown. Surface parts reconstruct the input.
Linking material stays on the modifier, with its lemma stored separately.
Multiple components and dropped final `e` stems are supported.

Derivational suffixes remain attached when the base is attested, unless an
independently stressed noun head licenses a split. The bound head `nahme`
requires attested `nehmen`. Generated IPA never establishes that a word exists.

`DictionaryLexicon.kt` batches indexed atom lookups and caches resolved splits
within each search. Inputs longer than 96 characters remain whole.

### Regression examples

| Input | Analysis covered by regression tests |
| --- | --- |
| `Hundehütte` | `Hunde + hütte` |
| `Wissenschaftskolleg` | `Wissenschafts + kolleg` |
| `Wissenschaft` | Whole derivation |
| `Gewehrschaft` | `Gewehr + schaft` |

Missing entries, inflection, ambiguous derivations, and incomplete stress
notation can prevent or distort a split. The lexicon supplies no part-of-speech
or etymology annotations.

## Double rhymes

Select German and **Double rhyme**. Enter a compound such as `Straßenbande`
or exactly two words such as `bleibe Straße`. Compound input uses its modifier
and final head as anchors. Both components need stored IPA. For a word the
dictionary cannot split, the app shows its available IPA and asks for two words
or a compound it can split.

Results have two sections. Clean double rhymes require both complete vowel
patterns and close rimes on both anchors. A strong final rime allows more
variation on a first anchor with just one vowel, a final schwa or a matching
final vowel followed by at least two matching consonant sounds. The allowance
is bounded by the cost of one substitution and one insertion. The first anchor
may vary vowel length. Consonant voicing, related consonants, and additions or
omissions incur different costs. Equally good rimes favor a distinct consonant
at the word boundary when the query has one.

Loose double rhymes include an indexed search for the same final vowel and
consonant cluster on the left. A different stressed vowel can qualify here
when the syllable count, stress position and subsequent vowels agree and
the second anchor is close. Reduced vowels cannot trigger this search.
The original complete-vowel matcher pairs the remaining words, allowing
arbitrary consonant differences. Each anchor still meets the shared phoneme
and vowel minimums. Syllabic consonants, diphthong marks, and German `ɑ`/`a`
are normalized. A vocalized R after a vowel stays in that syllable and can
match consonantal /ʁ/.

Compound input favors anchor pronunciations consistent with the whole word.
For attested two-vowel compounds whose standalone parts differ in pronunciation,
clean matching can use the actual compound pronunciation. A single headword
without a verifiable split can also match when its pronunciation marks two
beats. The part before the last stress must match the first anchor closely
and the final rime must be exact. The result shows just the headword and
reserves that spelling across both groups.

Attested compounds show their parts underneath; free pairs use `+`.
Component spellings occur at most once, ignoring case, across sources and pages.
Compounds with both component bases identical to the input are rejected.
Clean results prefer compounds with strong final rimes, then constructed pairs
with exact final rimes, then other close matches. Compatible inflected forms
are grouped using the assonance form filter. A better rhyme takes priority
over the shorter stem. Ties favor a spelling without competing, weaker
pronunciations. Exact final rimes prioritize varied first rimes. After the
ending matches, loose pairs use the original distance and source ordering.
If a word remains unpaired, a clean pair can retain one input component.
Pairs need not form natural phrases.

`DoubleRhymeSearch.kt` scans indexed vowel buckets and pairs remaining words
without a Cartesian product. Each section shows up to 60 results per page.
The search instance keeps the last completed selection for paging while the
query and active dictionary files match. It releases the candidate buckets,
lexicon and database handles after the search. Broad first searches can still
require substantial work.

## Cancellation and distribution

Search and installation run off the UI thread. Input changes cancel obsolete
searches and clear stale results and errors. Cancellation is cooperative between
rows and scans; it cannot interrupt a SQLite call or native conversion in progress.

Use the [dictionary probe](TESTING.md#targeted-dictionary-probe) for checks
and benchmarks on installed data. See [device checks](RELEASING.md#device-checks)
before release.
[THIRD_PARTY_LICENSES.md](../THIRD_PARTY_LICENSES.md) defines attribution and data terms.
