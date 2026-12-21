# Dosar cu Șină

<p align="center"><img src="marketing/app-store/header/readme-banner.png" alt="The Dosar cu Șină ring binder, with a passport, a bill, an insurance policy and other papers around it"></p>

A documents binder for the rare-but-predictable parts of life admin. A *dosar cu șină* is the slotted folder Romanian households keep their papers in. This app is that folder on an iPhone: the car's ITP and insurance, the boiler check, the passport, the cat's vaccine, the warranty on the washing machine.

- **Capture first.** Take a photo, or share a PDF or a message from another app. The app reads it on the phone, files it, and works out when to remind you.
- **A binder, not a to-do list.** It opens on one box per thing you look after, each with one line that says whether all is well.
- **Calm.** The list of what's next stays short, and reminders come as early as each renewal needs, no earlier.
- **Offline.** Everything works without a network or an account.

The app is in Romanian. It is for everyone, and built so that people who aren't comfortable with technology can use it just as well: four labelled tabs, big buttons, nothing hidden behind a swipe.

<p align="center">
  <img src="marketing/app-store/screenshots/iphone-6.3/01-binder.png" width="200" alt="The binder: one box per thing you look after, each with a status line">
  <img src="marketing/app-store/screenshots/iphone-6.3/02-upcoming.png" width="200" alt="Urmează: what is due next, kept short">
  <img src="marketing/app-store/screenshots/iphone-6.3/03-car.png" width="200" alt="A car’s page: ITP, insurance, vignette and services, with the odometer">
  <img src="marketing/app-store/screenshots/iphone-6.3/04-capture.png" width="200" alt="Reading an invoice on the phone and filing it with the car">
</p>

<p align="center">
  <img src="marketing/app-store/screenshots/iphone-6.3/05-trip.png" width="200" alt="A trip abroad: the documents each traveller and the car need">
  <img src="marketing/app-store/screenshots/iphone-6.3/06-search.png" width="200" alt="Search across the whole binder">
  <img src="marketing/app-store/screenshots/iphone-6.3/07-document.png" width="200" alt="A passport behind Face ID, with how long it is still valid">
</p>

<p align="center"><sub>The App Store screenshots, with a made-up household (<a href="marketing/app-store/screenshots">all of them, iPhone and iPad</a>).</sub></p>

## Privacy

- Your data stays on your device and, while iCloud sync is on (it is from the start), in your own private iCloud database, so the same binder is on your iPhone and iPad and comes back on a new phone.
- No accounts, no analytics, no tracking, no servers of ours.
- Reading documents happens on the phone. If you add your own key for an AI provider in Settings (Google Gemini, OpenAI, Anthropic Claude, or an OpenAI-compatible service such as one on your home network), you can choose to have a document read by it; only that document's first page is sent, when you tap or, if you turn it on, after a weak reading on the phone (an identity document asks first). Keys stay in the Keychain on your device.
- Identity documents, health and any section you choose can be locked with Face ID.
- The full privacy policy, in Romanian and English: [bek00letz.github.io/DosarCuSina/confidentialitate](https://bek00letz.github.io/DosarCuSina/confidentialitate/) (see [Web pages](#web-pages)).

## Status

Pre-release. Not on the App Store yet.

- **iOS only**, iOS 26 and later.
- **Android is being ported**, by the plan in [docs/ANDROID_PLAN.md](docs/ANDROID_PLAN.md): the project and its checks are in place (see [Android](#android)), the app's features aren't yet. The `.dosar` backup format ([spec](shared/schemas/dosar-v3.md), [fixtures](shared/fixtures)) is the cross-platform contract the port follows.

What is built, and what isn't yet, is in [SPEC.md](SPEC.md). Where work stands right now is in [docs/HANDOFF.md](docs/HANDOFF.md).

## Requirements

- A Mac with Xcode 27 or later: the app builds against the iOS 27 SDK and runs on iOS 26 and later.
- An iPhone simulator running iOS 26 or later, already installed in Xcode.

## Build and run

1. Clone the repository and turn on the hooks, which run the privacy and architecture checks before each commit (once per clone):

   ```sh
   git clone https://github.com/bek00letz/DosarCuSina.git
   cd DosarCuSina
   git config core.hooksPath .githooks
   ```

2. Open `ios/DosarCuSina.xcodeproj`.
3. Pick the `DosarCuSina` scheme and an iPhone simulator, then Run.

On first launch the app is empty. Tap *Încarcă exemple* (load examples) to explore with made-up data, and remove it later in Settings.

To run on your own iPhone, choose your team under Signing & Capabilities for the app, widget and share extension targets. You may need bundle identifiers and an App Group your team owns. Keep those changes out of your commits.

Every build is stamped with a build number (the number of commits, so it only goes up) and the commit it came from, by `scripts/stamp-build-info.sh`. The app shows them at the bottom of Settings, under Despre: *Versiunea 1.0 (build 180) · 7754ec8*. Include that line when you report a problem.

## Tests

```sh
./tests/run_tests.sh
```

It runs the `DosarCuSinaTests` target (Swift Testing) on an iPhone simulator that is already installed with iOS 26 or 27. It never downloads a runtime or creates a simulator. To pick one yourself:

```sh
SIMULATOR_ID=<udid> ./tests/run_tests.sh
```

To run one suite while you work:

```sh
xcodebuild test -project ios/DosarCuSina.xcodeproj -scheme DosarCuSina \
  -destination 'id=<udid>' -only-testing:DosarCuSinaTests/<SuiteName> CODE_SIGNING_ALLOWED=NO
```

`xcrun simctl list devices available` lists the simulators you have.

Every pull request runs the same script on GitHub (the `build-and-test` check, on an Xcode 27 Mac with an iPhone simulator it finds there), together with the privacy and architecture checks. [CONTRIBUTING.md](CONTRIBUTING.md#what-runs-on-every-pull-request) says what each does and how to fix a failure. The architecture check runs locally in about a second:

```sh
scripts/architecture-check.sh
```

## Android

The Android app is being ported by [docs/ANDROID_PLAN.md](docs/ANDROID_PLAN.md). It is the Gradle project in `android/`, for Android 11 and later:

| Module | What it holds |
| :--- | :--- |
| `core` | Values and engines, in pure Kotlin (no Android), tested on the JVM. |
| `archive` | The `.dosar` reader and writer, in pure Kotlin. |
| `store` | The household database: Room on its bundled SQLite, in the iOS models' shape, tested on the JVM. Room's schema of every version is committed in `android/store/schemas/`; a change to what is stored is a new version there and a migration. |
| `catalog` | The built-in catalog, in pure Kotlin: [shared/catalog/](shared/catalog/), which the iOS tests export, copied into its resources and read. |
| `app` | The Android app, `com.ar.dosarcusina.app`: Compose with Material 3. |

You need a JDK (17 or later; GitHub uses 25) and the Android SDK, found through `ANDROID_HOME` or `sdk.dir` in `android/local.properties` (which git ignores). From `android/`, build the app (debug, and the release build unsigned) and run every module's tests:

```sh
./gradlew assembleDebug assembleRelease test
```

Android Lint and detekt, with warnings as errors:

```sh
./gradlew lint detekt
```

One module's tests while you work:

```sh
./gradlew :core:test
```

### Signing a release

The release build is signed only when the upload key's four settings are found outside the repository, in `~/.gradle/gradle.properties` or the environment; without them it stays unsigned, as on GitHub. Never commit a keystore, its passwords or its path.

```properties
DOSAR_UPLOAD_STORE_FILE=/path/to/upload.jks
DOSAR_UPLOAD_STORE_PASSWORD=…
DOSAR_UPLOAD_KEY_ALIAS=upload
DOSAR_UPLOAD_KEY_PASSWORD=…
```

Then, from `android/`, the bundle for Google Play is `app/build/outputs/bundle/release/app-release.aab`:

```sh
./gradlew bundleRelease
```

The upload key only signs what goes to Play; Play signs the app phones install (Play App Signing). Keep a copy of the keystore and its passwords somewhere safe: a lost upload key can be reset through Play Console, but it takes days.

Android's words are generated from the iOS String Catalogs, never written by hand: after a change to a catalog, or to the few words Android says differently ([shared/strings/android-differs.json](shared/strings/android-differs.json)), write them again from the repository's root and commit what changed:

```sh
python3 scripts/android-words.py
```

Every pull request runs the first two on GitHub as `android-build-and-test` and `android-lint` (which also checks the words are up to date), and `android-launch` opens the debug and release apps on an emulator and runs the tests in `android/app/src/androidTest` there, the app's main paths among them, against the debug build and the release build shrunk as Google Play gets it ([.github/workflows/android.yml](.github/workflows/android.yml), [scripts/android-launch-check.sh](scripts/android-launch-check.sh)). Versions are in `android/gradle/libs.versions.toml`, Lint's settings in `android/lint.xml` and detekt's in `android/config/detekt/detekt.yml`. The build fails on any dependency on Google Play services, Firebase or ML Kit, and the app asks for no internet permission.

## App Store screenshots and listing

The screenshots are taken by UI tests, never by hand, so they can be taken again whenever a screen changes. The `DosarCuSinaScreenshots` scheme launches a development build with `-DosarScreenshots <scene>`: the app opens on a binder of its own (a separate store that never syncs, so the phone's binder is never touched), filled once with a made-up household through the app's own actions (`ScreenshotStage`), at the screen the scene names. A release build has none of it.

On GitHub: Actions › Screenshots › Run workflow. It also runs on a pull request that changes the household, the UI tests, the captions or the framing. The run's artifacts are `screenshots` (the raw captures, a folder per device, light and dark) and `framed-screenshots` (the light ones with their captions, at App Store Connect's pixel sizes, a folder per device, numbered in the order to upload them). By default it takes the iPhone 6.3″ (iPhone 17 Pro, 1206 × 2622: the size App Store Connect asks for first, under *iPhone with Dynamic Island (medium display)*, and scales down from), the iPhone 6.9″ (iPhone 17 Pro Max, 1320 × 2868) and the iPad 13″ (iPad Pro 13-inch, 2064 × 2752).

On a Mac, with a simulator that is already installed (each takes a few minutes; the status bar reads 9:41, Face ID is enrolled on the simulator). Each run makes its household in a store of its own; the trips the app keeps on that simulator are replaced by the screenshots' trip, so use a simulator you don't otherwise test trips on:

```sh
scripts/app-store-screenshots.sh /tmp/screenshots "iPad Pro 13-inch (M5)"
swift marketing/frame-screenshots.swift /tmp/screenshots /tmp/framed
swift marketing/frame-screenshots.swift /tmp/screenshots /tmp/framed --only 03-car   # one screen
```

The set to upload is kept in [marketing/app-store/screenshots/](marketing/app-store/screenshots): `iphone-6.3/` (the one App Store Connect asks for), `iphone-6.9/` and `ipad-13/`, numbered in upload order, and the pictures at the top of this page are the 6.3″ ones. When a screen changes, take the set again and replace those files with the run's `framed-screenshots` in the same pull request.

The product page's header (21:9, 3840 × 1646) and its search-results picture (3:2, 3840 × 2560), which iOS 27 shows above the screenshots, are drawn in code with no words in them: the icon's binder on its navy, with placeholder papers around it. They are kept in [marketing/app-store/header/](marketing/app-store/header) and drawn again with `swift marketing/header-art.swift marketing/app-store/header`, which also writes the banner at the top of this page at half the size (`readme-banner.png`).

The captions are text in [marketing/app-store/captions.json](marketing/app-store/captions.json); the listing (name, subtitle, description, keywords, review notes, age rating) is in [marketing/app-store/ro.md](marketing/app-store/ro.md), and the featuring nomination, in English for Apple's editors, in [marketing/app-store/nomination.md](marketing/app-store/nomination.md), in Romanian only (DECISIONS, 2026-11-18). `python3 marketing/check-listing.py` checks every field against App Store Connect's limits.

## Google Play images

Google Play's listing images are made the same way, never by hand, from the same household: its declaration is exported with the examples (`shared/catalog/examples/screenshots.json`, see [shared/catalog/README.md](shared/catalog/README.md)) and Android's debug build makes it through the examples' loader as the person's own (`ScreenshotStage` in `android/app/src/debug/`; a release build has none of it). The pictures on it and the invoice the capture screen reads are the iPhone app's own drawing (`scripts/screenshot-pictures.sh`, on a Mac).

On GitHub: Actions › Play images › Run workflow. It also runs on a pull request that changes what the images are made from. A Mac draws the pictures, an emulator (a 1080 × 2400 phone, API 35) takes the seven screens in light and dark and draws the listing's icon from the launcher icon (`scripts/play-screenshots.sh`), and a Mac frames the light ones with their captions at Play's 9:16 (`swift marketing/frame-screenshots.swift <screens> <framed> --store google-play`, 1080 × 1920), draws the feature graphic (`swift marketing/header-art.swift <folder> google-play`: 1024 × 500, no words, the binder inside the middle Play never crops) and checks the set as Play Console does (`scripts/play-images-check.py`). The run's artifact `google-play-images` is the set to upload, laid out as [marketing/google-play/images/](marketing/google-play/images) is: `screenshots/` in upload order, `icon-512.png` and `feature-graphic-1024x500.png`. When a screen changes, replace that folder with the run's artifact in the same pull request.

The captions are the App Store's; where Android must say something else (a locked category opens with the phone's own unlock, not Face ID), the Play wording is in [marketing/google-play/captions-differ.json](marketing/google-play/captions-differ.json), with why.

## Repository layout

| Path | What's there |
| :--- | :--- |
| `ios/DosarCuSina/` | The app: `App`, `Models`, `Services` (the engines), `Navigation`, `Views` (with the `DesignSystem`), `Intents`, `Resources`. |
| `ios/DosarCuSinaWidgets/` | Home Screen and Lock Screen widgets. |
| `ios/DosarCuSinaShare/` | The share extension. |
| `ios/Shared/` | Code compiled into the app and its extensions: the App Group handoff. |
| `ios/DosarCuSinaTests/` | Tests. |
| `ios/DosarCuSinaScreenshots/` | The UI tests that take the App Store's screenshots (their own scheme, never in the test run). |
| `ios/Legacy/` | The first version of the app. Not compiled, kept as a way back. |
| `shared/` | The `.dosar` format and fixtures, the built-in catalog the iOS tests export (`catalog/`), test vectors, Romanian administrative standards, starter templates. |
| `android/` | The Android app, a Gradle project: `core`, `archive` and `catalog` in pure Kotlin, `app` the Android app (see [Android](#android)). |
| `android/Legacy/` | The first Android version. Not built, kept as a way back. |
| `tests/` | The iOS test runner, plus the first versions' scripts in `tests/legacy/`. |
| `docs/` | Decisions, handoff notes, copy guide, archive. |
| `marketing/` | The App Store and Google Play listings' text, the screenshots' captions, the scripts that frame them and draw the header art and pictures, and the finished sets to upload (`app-store/screenshots/`, `google-play/images/`). |
| `site/` | The public web pages: the privacy policy and help, in Romanian and English, published with GitHub Pages. |
| `scripts/`, `.githooks/` | The privacy and architecture checks, the architecture exceptions and fixtures, and the hook that runs both. |
| `.github/` | Code owners, templates, and the workflows for the checks and the web pages. |

## Web pages

The privacy policy and the help page the App Store links to are a small static site in [`site/`](site/): plain HTML and one stylesheet, no scripts, in Romanian with an English version of each. [.github/workflows/pages.yml](.github/workflows/pages.yml) publishes it with GitHub Pages whenever `site/` changes on `main`. The repository's Pages setting is **Source: GitHub Actions** (Settings › Pages); Pages can serve a branch only from its root or `docs/`, and `docs/` holds the project's own documents.

| Page | Address |
| :--- | :--- |
| Politica de confidențialitate | `https://bek00letz.github.io/DosarCuSina/confidentialitate/` |
| Ajutor | `https://bek00letz.github.io/DosarCuSina/ajutor/` |
| Privacy policy (English) | `https://bek00letz.github.io/DosarCuSina/en/privacy/` |
| Help (English) | `https://bek00letz.github.io/DosarCuSina/en/help/` |

The app opens the first two from Settings › Despre; their addresses are written once, in `PublicPages`, and `PublicPagesTests` checks that each is a page `site/` serves and that every link inside the site leads somewhere. When what the app does with data changes (a new permission, something new that leaves the phone), change both languages of the policy in the same pull request, with a new date. To look at the pages before publishing, serve the folder under the same path, for example `mkdir -p /tmp/pages && ln -s "$PWD/site" /tmp/pages/DosarCuSina && python3 -m http.server --directory /tmp/pages`, and open `http://localhost:8000/DosarCuSina/`.

## Contributing

Read [CONTRIBUTING.md](CONTRIBUTING.md) first. If you work with an AI coding agent, point it at [AGENTS.md](AGENTS.md).

Found a security or privacy problem? Don't open an issue. Report it privately, as [SECURITY.md](SECURITY.md) explains.

## Licence

[PolyForm Noncommercial 1.0.0](LICENSE). You may use, change and share the code for any noncommercial purpose. Selling it or using it commercially is not allowed.
