# DeskDeck (Part 1)

Turns an old Android phone into a desk clock with six programmable shortcut tiles. Tiles can run
on the phone (open an app or link) or on your Windows PC (your own key combination, an app you
allowed, or a media key). The PC side is a small tray app, **DeskDeck Companion**.

No account, no cloud. The phone talks to the PC only over your local Wi-Fi, after pairing.

```
android/   Kotlin + Jetpack Compose app (Android 8.0 – 17, API 26 – 37)
  app/              the app
  protocol-tests/   runs the phone's connection code on a desktop JVM (tests only)
  tools/            run-interop-test.sh: phone code vs. the real Windows server code
windows/   C# / .NET 10
  DeskDeck.Core/        protocol, pairing, storage, server (no Windows-only code)
  DeskDeck.Companion/   WinForms tray app (Windows only): UI, SendInput, DPAPI
  DeskDeck.Core.Tests/  xUnit tests
  DeskDeck.TestHost/    console host that records actions; used only for the interop test
```

## Install the test builds

### Phone
1. Copy `DeskDeck-part1.apk` to the phone (USB, cloud drive, or `adb install DeskDeck-part1.apk`).
2. Open it and allow "Install unknown apps" for the app you opened it with when Android asks.
3. Open **DeskDeck**. It works as a clock and runs phone tiles straight away, without a PC.

The APK is a release (R8-minified) build signed with a **debug test key**. If you later build it yourself,
uninstall this copy first, because Android refuses an update signed with a different key.

### Windows PC (Windows 10 or 11, x64)
1. Unzip `DeskDeckCompanion-win-x64.zip` anywhere, for example `%LOCALAPPDATA%\DeskDeck`.
2. Run `DeskDeckCompanion.exe`. It's self-contained (no .NET install needed) and **unsigned**, so
   SmartScreen may say "Windows protected your PC": choose *More info → Run anyway*.
3. When Windows Firewall asks, allow it on **Private networks** only. (If you missed the prompt:
   Windows Security → Firewall → Allow an app → DeskDeckCompanion → Private.)
4. The window opens on **Pair a phone**. Closing the window keeps it running in the tray
   (notification area). Tick *Start when I sign in* on the Status tab if you want.

Settings live in `%APPDATA%\DeskDeck\config.json`. Pairing keys in that file are encrypted with
Windows DPAPI for your Windows user.

## Pair
1. Phone and PC on the same Wi-Fi/LAN (guest networks with "client isolation" block this).
2. PC: tray icon → **Pair a phone…** → **Start pairing**. A QR code and a 10-character code appear;
   they work once and expire after 3 minutes. Three wrong attempts close the window.
3. Phone: tap the status pill at the top left (`PC: not paired`) → **Scan QR code**, or type the
   address, port (47821) and code shown on the PC → **Pair**.
4. On Android 17 the phone asks for **Nearby devices / local network** access. Allow it; without it
   Android blocks all connections to the PC.
5. The pill turns green: `<PC name> connected`.

To add PC apps a tile can start: PC → **Apps** tab → **Add app…** (an `.exe` or shortcut). The phone
can only start apps in that list.

## Use
* **Edit** (top right) → tap any tile. Choose what it does, name, icon, colour, position, or *Clear
  this tile*. **Done** to leave Edit mode. **Starter tiles** restores the defaults.
* Phone tile types: *Phone app* (any app with a launcher icon), *Phone link* (https, mailto:, tel:,
  geo:, or an app's own link; file/content/intent/javascript links are refused).
* Tap the **clock** for clock options: *Digital*, *Analog* or *Stacked* style, the time-of-day
  **sky** above it (sun moving across the day, sunset colours, moon and twinkling stars at night),
  and **Motion effects** (drifting glow, rolling digits, tile wiggle in Edit mode). Turn motion off on
  the oldest phones or to save battery on an always-on desk clock.
* PC tile types: *PC website* (type e.g. `www.youtube.com`; it opens in the PC's default browser;
  http/https only), *PC mic mute* (mutes/unmutes the PC's default microphone for every app and
  reports the state Windows reads back), *PC shortcut* (tick Ctrl/Alt/Shift/Win and type the main key: letters, digits,
  F1–F24, Space, Enter, Esc, Tab, arrows, Home/End, PageUp/PageDown, Delete, Insert, PrintScreen,
  Num0–9, and the punctuation keys `;` `=` `,` `-` `.` `/` `\` `[` `]` `'` and backquote), *PC app*, *PC media* (play/pause, next, previous, stop, volume, mute).
* After a PC tap the bar at the bottom shows what Windows reported, e.g.
  `Sent Ctrl+Shift+M to notepad (Untitled - Notepad).` "Sent" means Windows accepted the keys for
  the active window. It does not prove the app did anything.
* If the active window runs as administrator, Windows blocks input from the companion (it never
  elevates). The phone shows "blocked" when the companion can detect that.
* Ctrl+Alt+Delete and Win+L are refused: Windows reserves them.

### Connection states
`not paired` → `Pairing…` → `Connecting…` → `connected` (green). If the PC goes away it shows
`disconnected` and retries every 1, 2, 4 … 15 s; tap the pill → **Retry now** to try at once.
`needs attention` means the PC refused this phone (revoked) or local-network access is missing.
While not connected, PC tiles are dimmed with **Offline** and a tap says *Nothing was sent*.
Taps are never queued or replayed after reconnecting.

### Forget / revoke
* Phone: status pill → **Forget this PC**. If connected, the PC removes the phone too; otherwise
  also revoke it on the PC.
* PC: **Paired phones** tab → select → **Revoke selected phone**. A connected phone is
  disconnected at once and can't reconnect without pairing again.

## Security design (short)
* Pairing: P-256 ECDH with a fresh key on each side; both sides prove they know the one-time code
  (HKDF + HMAC over the whole exchange) before a 256-bit pairing key is stored. The PC also proves
  the code back, so the phone can't be paired to an impostor that doesn't know it.
* Each connection: new P-256 ECDH keys, mutual HMAC proof of the pairing key, then AES-256-GCM
  with strict per-direction counters (replayed or reordered frames close the connection).
  Every tap carries a unique id; the PC also refuses an id it has already run.
* Before authentication the PC answers only pairing (when you opened a pairing window) or the
  handshake. Nothing runs before that. Repeated failures from one address are throttled.
* No shell, no arbitrary paths: the phone can send only a key combination, a media key, the id
  of an app you allowed, an http/https web address (opened by the default browser), or a mic toggle. The companion runs as your user, asInvoker, never elevated.
* Phone stores the pairing key encrypted with an Android Keystore key; app backup is disabled.

## Build from source

### Android (Linux, macOS or Windows)
Needs JDK 17+ and the Android SDK (platform `android-37.1`, build-tools 37). Android Studio works too.
```
cd android
echo "sdk.dir=/path/to/Android/Sdk" > local.properties   # or set ANDROID_HOME
./gradlew :app:assembleRelease      # app/build/outputs/apk/release/app-release.apk
./gradlew :app:assembleDebug        # debug build
./gradlew :app:testDebugUnitTest    # Robolectric UI tests (API 26 and 37) + model tests
tools/run-interop-test.sh           # phone code vs. real Windows server code (needs .NET 10 SDK)
adb install -r app/build/outputs/apk/release/app-release.apk
```

### Windows companion
Needs the .NET 10 SDK. Building works on Windows or Linux; running needs Windows.
```
cd windows
dotnet test DeskDeck.Core.Tests
dotnet publish DeskDeck.Companion -c Release -r win-x64 --self-contained true ^
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:EnableCompressionInSingleFile=true -o publish
publish\DeskDeckCompanion.exe
```
(On Linux/macOS use `\` instead of `^` for line continuation.)

## Code layout (for Part 2 later)
* `app/.../model` – tile and action model (serialisable, versioned layout file).
* `app/.../data` – layout file and pairing storage.
* `app/.../actions` – phone-side actions.
* `app/.../net` – protocol and connection manager (no Android imports; tested on a desktop JVM).
* `app/.../ui` – Compose screens.
* `windows/DeskDeck.Core` – protocol/server shared by the tray app and tests; the Windows-only parts
  (SendInput, DPAPI, WinForms) are isolated in `DeskDeck.Companion`.
