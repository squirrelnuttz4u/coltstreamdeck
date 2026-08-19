# Building and installing the deck app

## What the S7 can run

| | |
|---|---|
| Galaxy S7 (SM-G930/935) | Android 8.0 Oreo, API 26 |
| App `minSdk` | 23 |
| App `targetSdk` / `compileSdk` | 34 |
| Screen | 1440×2560, 5.1″ — a 4×3 grid gives comfortably thumb-sized keys |

`minSdk 23` leaves room for even older spares. Core library desugaring is on, so
`java.time` and friends work on API 23–25.

## Building

You need Android Studio (Koala or newer) or a command-line SDK with
platform 34 and build-tools 34.

```bash
cd android
./gradlew :app:assembleDebug
```

Output: `android/app/build/outputs/apk/debug/app-debug.apk`.

## Installing and launching

### The quick version

```bash
# 1. phone: USB debugging on, plugged in, "Allow USB debugging" accepted
cd host && node dist/index.js devices     # confirm adb sees it

# 2. build and install
cd ../android && ./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk

# 3. launch it
cd ../host && node dist/index.js launch
```

Or just hit **Run** in Android Studio, which does the build, install and launch
in one step.

### The package name gotcha

The debug build carries an `applicationIdSuffix`, so it installs as
**`com.coltstreamdeck.deck.debug`**, not `com.coltstreamdeck.deck`. Debug and
release therefore install side by side as two separate apps, and a launch
command aimed at the wrong id silently does nothing.

`coltdeck launch` tries the debug id first and falls back to the release one.
To do it by hand:

```bash
adb shell monkey -p com.coltstreamdeck.deck.debug -c android.intent.category.LAUNCHER 1
```

`coltdeck devices` shows which ids are actually present:

```
  ce0417... device       SM G930F  [com.coltstreamdeck.deck.debug]
```

### If `adb install` fails

| Error | Fix |
|---|---|
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | A build signed with a different key is already there. `adb uninstall com.coltstreamdeck.deck.debug` first. |
| `INSTALL_FAILED_USER_RESTRICTED` | Samsung blocks USB installs until *Developer options → Install via USB* is on. On some carrier firmware you must be signed into a Samsung account for that toggle to appear. |
| `INSTALL_FAILED_OLDER_SDK` | You built with a `minSdk` above 26. The S7 tops out at Android 8.0. |
| `device unauthorized` | Accept the prompt on the phone; if none appears, *Developer options → Revoke USB debugging authorisations*, then replug. |
| `no devices/emulators found` | Almost always a charge-only cable. |

### Building without Android Studio

```bash
# one-time: command-line SDK
sdkmanager "platform-tools" "platforms;android-34" "build-tools;34.0.0"
export ANDROID_HOME=$HOME/Android/Sdk        # wherever you installed it
```

The wrapper handles Gradle itself, so `./gradlew :app:assembleDebug` is all you
need after that. If Gradle cannot find the SDK, create `android/local.properties`:

```properties
sdk.dir=/Users/you/Library/Android/sdk
```

> **Note on Gradle**: the wrapper is committed (Gradle 8.7, the minimum AGP
> 8.5.2 accepts), so `./gradlew` works without a local Gradle install. For a
> supply-chain-conscious setup, pin the distribution by adding
> `distributionSha256Sum=<sum>` to `gradle/wrapper/gradle-wrapper.properties` —
> the value is published at
> <https://services.gradle.org/distributions/gradle-8.7-bin.zip.sha256>.

### Release build

The release build type is configured for R8 with resource shrinking and — for
convenience — is signed with the debug key. Before distributing it anywhere,
replace that with a real key:

```kotlin
signingConfigs {
    create("release") {
        storeFile = file(System.getenv("COLTDECK_KEYSTORE") ?: "release.jks")
        storePassword = System.getenv("COLTDECK_STORE_PASSWORD")
        keyAlias = System.getenv("COLTDECK_KEY_ALIAS")
        keyPassword = System.getenv("COLTDECK_KEY_PASSWORD")
    }
}
```

and point `buildTypes.release.signingConfig` at it. The ProGuard rules already
keep the kotlinx-serialization machinery and the `Action` hierarchy, which is
what R8 would otherwise strip and turn into a runtime
`SerializationException` — visible only in release builds.

## First run

1. **Developer options** — *Settings → About phone → Software information*, tap
   *Build number* seven times.
2. **USB debugging** — *Settings → Developer options → USB debugging*, on.
3. Plug into the computer and accept **Allow USB debugging** (tick *Always allow
   from this computer*).
4. Start the daemon on the computer. It installs the reverse port forward
   automatically.
5. In the app: **Hosts** → tap each host → set the **port** to match that
   machine and paste its **pairing token** (`coltdeck pair` prints it).

The dot goes green. The pre-configured hosts are "Windows PC" on `8765` and
"Mac" on `8766`; edit, add, or delete them freely.

## Making it feel like hardware

*Settings* in the app:

- **Keep screen on** — on by default. A control surface that sleeps is useless.
- **Fullscreen** — hides the status and nav bars.
- **Orientation** — locked to landscape by default; a 4×3 grid wants the long
  edge horizontal.
- **Brightness** — override it low. The S7's AMOLED next to a monitor is bright.
- **Haptics** — fires on touch-*down*, not release, which is what makes a press
  feel mechanical.
- **Stay connected in the background** — foreground service, so the sockets
  survive you switching apps.

### Physical setup

- A cheap adjustable phone stand at ~60° works well.
- Use a **data** cable. Plenty of micro-USB cables are charge-only and will
  leave you debugging a connection that was never going to work.
- Charging over the same cable means the phone can live permanently on the desk.
- The S7 has one micro-USB port, so it can only be *cabled* to one machine at a
  time. To drive both at once, cable one and reach the other over Wi-Fi (set
  that host to Wi-Fi mode with the machine's LAN IP, and start its daemon with
  `--lan`), then route individual buttons to a specific host in the button
  editor.

## Editing the deck

Tap the pencil in the top bar. Cells become editable; tap one to open the
editor, tap **+** on an empty slot to add a button.

Each button can have a **tap**, **long press** and **double tap** action, an
icon (emoji, a Material glyph, or up to three characters of text), a colour, and
a badge bound to a host state key such as `git.branch`.

Deleting a button clears its slot rather than shifting its neighbours — deck
muscle memory depends on positions staying put.

Long-press and double-tap handlers are only attached when a button actually
defines them, because waiting to see whether a second tap is coming adds
latency. Buttons without a double-tap action fire immediately.

## Profiles

Profiles are plain JSON, the same shape the host uses. They sync
last-write-wins on a `rev` counter: edit on the phone and it pushes to the
connected host; edit `~/.config/coltdeck/profiles/*.json` on the machine and it
comes back the other way.

*Settings → Profile → Export* shares the JSON out, so you can version a layout
in a repo or move it to another phone.
