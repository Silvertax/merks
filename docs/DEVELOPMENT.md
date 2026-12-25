# Development

## Build

```
./gradlew testGithubDebugUnitTest assembleGithubRelease
```

Requires JDK 21 and the Android SDK (platform 36). There are two versions: `github`, which looks for updates itself, and `play` for Google Play, without the updater and the accessibility shortcut. Release signing reads `MERKS_KEYSTORE`, `MERKS_KEYSTORE_PASSWORD`, `MERKS_KEY_ALIAS` and `MERKS_KEY_PASSWORD` from the environment, or `storeFile`, `storePassword`, `keyAlias` and `keyPassword` from a local `keystore.properties` (never committed). Without them the debug key is used and the build warns: such an APK does not install over the released app.

## Releasing

1. Raise `versionCode` and `versionName` in `app/build.gradle.kts`.
2. Describe the changes in a new section `## <version>` of `CHANGELOG.md`.
3. Create a GitHub release with the tag `v<version>`. Title and description can stay empty.

The Build workflow then checks that the tag matches the app version, runs the tests, builds and signs `merks.apk`, checks that it carries the release key (fingerprint in `.github/release-cert.sha256`), attaches it to the release and fills in an empty title and description. The description comes from `CHANGELOG.md`, or from the commit messages if the changelog has no section for the version.

## F-Droid

Not submitted yet; the app is distributed through GitHub releases for now. Prepared: `gradle assembleRelease -Pfdroid` builds an unsigned APK without the update check against GitHub (F-Droid would bring the updates), and store texts and pictures live in `fastlane/metadata/android/`.

## Tests

`./gradlew testGithubDebugUnitTest` runs the unit tests and the app tests in a simulated Android 15 (Robolectric), in German and English: update from an old database, speaking to confirmation, changing a date by voice, the "Up next" widget and notification, calendar series, reminder buttons, settings, language choice, list and widget. Nothing goes to the network.

`WidgetSizeTest` lays out every widget as the home screen of a Pixel 7 Pro does, in every display size, print size and grid the phone offers (`PixelHome` has the arithmetic), and `PixelAppTest` the screens of the app: nothing may be cut short.

- `MERKS_LIVE=1 ./gradlew testGithubDebugUnitTest --tests '*LiveApiTest'` also talks to the real Anthropic API; with `MERKS_API_KEY` set it checks a working key as well.
- `MERKS_SCREENSHOTS=<folder>` renders the screens as PNG files; `MERKS_SCREENSHOTS_LANG=en` renders the English app.
- `MERKS_PATTERNS=<file>` writes down all text patterns and what they find in the texts of the tests; `python3 tools/patterns/check.py <file>` then compares that with ICU, the engine Android uses instead of the JDK's. The workflow does this on every build.
