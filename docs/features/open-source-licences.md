# Open-source licences

Talaria ships third-party code under licences that want their notices to travel with the binary:
Apache 2.0 for AndroidX, Compose, Media3, OkHttp, kotlinx, LiteRT and most other libraries, MIT for
xterm.js, KaTeX, Mermaid and Silero VAD, BSD for the protobuf runtime inside Glance and for Smart
Turn, and Google's own terms for Play services and ML Kit. AGP drops the libraries' `META-INF`
licence files from the APK, so the app shows them itself.

## What the user sees

Settings ends with an **About** group. Its caption is the version running, and its one row,
**Open-source licences**, opens a list of every third-party component in the APK, sorted by name.
Each row shows the component's name, its Maven module and version (just the version for a bundled
file), and its licences. A search field narrows the list by name, module, organisation or licence.
The Settings search also finds the page.

Tapping a component opens its page: module and version, the licences with links to them, the
project's website, and then the licence and notice texts in full, in a monospaced font that can be
selected and copied. Long texts, such as LiteRT's 2 MB `THIRD_PARTY_NOTICE.txt` (shared by its two
modules and stored once), are cut into
paragraphs so that the page scrolls without composing the whole text at once. Links open in a Custom
Tab.

## How the list is made

Nothing is kept by hand except the bundled assets. For each variant, the build task
`generate<Variant>OpenSourceLicenses` ([buildSrc/src/main/kotlin/OpenSourceLicenses.kt](../../buildSrc/src/main/kotlin/OpenSourceLicenses.kt))
writes `licenses/index.json` and `licenses/texts/*.txt` into the variant's generated assets:

- **Libraries.** Every module on the variant's runtime classpath. The debug build also lists the
  Compose tooling it carries. The name, website, organisation and licences come from the module's
  Maven POM, or from its parent POMs where the module's own leaves them out. The POMs are read
  while the build is configured, and the configuration cache keeps the result.
- **Licence texts.** The texts of the licences that POMs name are in [app/licenses/](../../app/licenses):
  `Apache-2.0.txt` and templates for MIT and the BSD licences. Google's Android SDK License and ML
  Kit Terms of Service are vendor terms that change over time, so the page links to them instead
  of copying them.
- **What a library carries itself.** `LICENSE`, `NOTICE` and `THIRD_PARTY_NOTICE` files at the root
  or in `META-INF` of each JAR or AAR, and in an AAR's `classes.jar`, are copied. Each Play services
  AAR has one long `third_party_licenses.txt`. It is cut where its `third_party_licenses.json` says,
  so that the pieces its modules share are stored once.
- **A module's own text.** `app/licenses/modules/<group>_<artifact>.txt` replaces the template for
  that module. The Glance protobuf runtime uses one to name its copyright holder.
- **Bundled assets.** [app/licenses/bundled-components.json](../../app/licenses/bundled-components.json)
  names each component bundled as a file (xterm.js, addon-fit, KaTeX and Mermaid; the Silero VAD and
  Smart Turn models join them with the voice work that bundles them) with its version, website,
  licence and licence file under `app/src/main/assets/`. For Mermaid it
  also copies the bundled-licence comment that esbuild left at the end of `mermaid.min.js`.

All texts are stored once by content hash. In the debug build, which has no LiteRT yet, the data
takes about 1.1 MB, or about 110 KB compressed in the APK. The data lives in the assets, so R8 does not
touch it and no keep rules are needed. The page reads it with kotlinx.serialization, which the app
already uses, and adds no runtime dependency.

## When the build stops

The task fails rather than leave a component out:

- A POM names a licence that `knownLicences` doesn't know, or names no licence at all. To fix it,
  add the licence's text to `app/licenses/` and a matching entry to `knownLicences`. If the licence
  is vendor terms, link to it.
- A `LICENSE*`, `NOTICE*` or `COPYING*` file under `app/src/main/assets/` isn't named in
  `bundled-components.json`. Every new bundled asset with a licence file has to be listed there.
- A file that `bundled-components.json` names is missing.

## Code

| Part | Where |
| --- | --- |
| Gradle task and POM reading | [buildSrc/src/main/kotlin/OpenSourceLicenses.kt](../../buildSrc/src/main/kotlin/OpenSourceLicenses.kt), wired per variant in [app/build.gradle.kts](../../app/build.gradle.kts) |
| Licence texts and the bundled-asset list | [app/licenses/](../../app/licenses) |
| Pages | [ui/account/OpenSourceLicences.kt](../../app/src/main/java/me/zerot2/talaria/ui/account/OpenSourceLicences.kt), routes `OpenSourceLicencesRoute` and `OpenSourceLicenceRoute` in `ui/navigation/AccountDestination.kt` |
| About group | `SettingsContent` in [ui/account/AccountScreen.kt](../../app/src/main/java/me/zerot2/talaria/ui/account/AccountScreen.kt) |
| Tests | `OpenSourceLicencesTest` (reading the index, the summaries, the search and the paragraph splitting) |

## Not covered yet

- Mermaid's bundle contains many npm packages, among them d3 (ISC), dagre, khroma and marked. Only
  the licence comments that esbuild kept are shown. Listing each package means reading Mermaid
  12.4.0's dependency tree when the bundle is updated.
- No test runs against a real device or emulator yet. The page has been checked only through the
  build and JVM tests.
