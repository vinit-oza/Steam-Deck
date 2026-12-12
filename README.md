# DeskDeck (Steam Deck repo): old Android phone → desk clock + shortcut controller for Windows

**Version 1.9.** Turn a spare Android phone into a good-looking desk clock and a Stream Deck-style button
panel. Tap a tile and the phone opens an app or link, or tells your Windows PC to press a keyboard shortcut,
launch an app, or send a media key. A small Windows tray app, **DeskDeck Companion**, receives those taps.

* **No account, no cloud, no ads.** The phone and PC talk directly over your own network (Wi-Fi), a USB cable, or Bluetooth.
* **Authenticated and encrypted** (P-256 key exchange, AES-256-GCM). Nothing runs until you pair with a one-time code.
* **Safe by design.** No remote shell, no admin rights, no lock-screen control, no arbitrary commands.
* **Light on memory** on both devices, and it runs on old phones (Android 8.0 and up, API 26 to 37).

> The app is called **DeskDeck**. This repository is named *Steam Deck* at the owner's request. DeskDeck is not
> made by or affiliated with Valve, Elgato or any other hardware maker.

![Phone: Home page with a Flip clock, sky and media controller](docs/screenshots/phone-home-flip.png)

> **Honest status.** Everything below was built and tested in a Linux cloud machine: the phone's connection code is
> run against the real Windows server code, and the screens are rendered with sample data. **It has not yet been run
> on a real phone or on real Windows.** Every feature that needs real hardware is marked *untested* and has a matching
> step in [CHECKLIST.md](CHECKLIST.md). Screenshots here are renders, not photos of a real device.

---

## Contents
1. [What's in the box](#whats-in-the-box)
2. [Feature tour (with screenshots)](#feature-tour)
3. [Install](#install)
4. [Pair your phone and PC](#pair-your-phone-and-pc)
5. [Using it day to day](#using-it-day-to-day)
6. [Security](#security)
7. [Build from source](#build-from-source)
8. [Project layout](#project-layout)
9. [What is tested and what is not](#what-is-tested-and-what-is-not)
10. [Licence](#licence)
11. [More documentation](#more-documentation)

---

## What's in the box

| Part | What it is |
|---|---|
| `android/` | The phone app. Kotlin and Jetpack Compose, Android 8.0 to 17 (API 26 to 37). |
| `windows/` | The PC companion. C# on .NET 10, a tray app with a WebView2 window. Windows 10/11 x64. |
| Test builds | `DeskDeck.apk` and `DeskDeckCompanion-win-x64.zip` (a self-contained single exe, unsigned). They are build outputs, shared separately, not stored in this repository. |

## Feature tour

### 1. Desk clock with six styles
The Home page is an always-on desk clock that follows the phone's 12 or 24-hour setting and lives on a calm
black glass theme with yellow and green accents. In **Edit** mode a yellow **Clock style** button opens a full-screen
editor with a live preview.

![Clock editor](docs/screenshots/phone-clock-editor.png)

* **Styles:** Classic, Bold, Flip (split-flap cards), LED (seven-segment), Analog, Stacked.
* **Fonts:** Clean (the phone's own), Tall (Bebas Neue), Rounded (Varela Round), Mono (Space Mono), Serif (DM Serif Display), Tech (Audiowide). Bundled under the SIL Open Font License.
* **Colour:** white, yellow or green.
* **Digit motion:** Fade, Slide or None. Only the digits that change move.
* **Seconds** can be shown on every style.
* **Sky scene:** a sun, clouds, moon and stars matching the time of day sit behind the clock.
* The clock drifts a few pixels each minute so it doesn't burn into old screens.

![Fonts](docs/screenshots/phone-clock-fonts.png)
![Sky through the day](docs/screenshots/phone-sky.png)
![LED style in green](docs/screenshots/phone-home-led.png)

Animated previews of the digit change: [Flip](docs/screenshots/phone-anim-flip.gif),
[Fade](docs/screenshots/phone-anim-fade.gif), [Slide](docs/screenshots/phone-anim-slide.gif).

### 2. Media controller (Home page)
When the PC plays something, the Home page shows the track, artist, album art and a progress bar, with play,
pause, next, previous and seek. Volume and brightness sliders control the PC, and they follow your finger without
jumping. This works with YouTube, Spotify and anything that reports to the Windows media controls.

![Edit mode on the Home page](docs/screenshots/phone-home-edit-mode.png)

### 3. Shortcut tiles
Swipe to the tile pages. Each page is a grid of 2×2 up to 3×4, with up to 8 pages. Every tile can do one of:

| Runs on | Action |
|---|---|
| **PC** | A keyboard shortcut (for example `Ctrl+Shift+Esc`, `Win+D`), sent to the active window. |
| **PC** | Start an app from a list you approved on the PC. |
| **PC** | A media key: play/pause, next, previous, stop, volume up/down, mute. |
| **PC** | Open a website in the PC's default browser. |
| **PC** | Mute or unmute the PC's microphone. |
| **Phone** | Open an installed phone app. Works with no PC at all. |
| **Phone** | Open a link. Works with no PC at all. |

Tiles show live state: **Mic on/Mic muted**, **Playing/Paused**, the current track, **Sound on/Sound muted** and
the volume. Shortcut tiles say **Sent** (Windows accepted the keys), never "worked", because DeskDeck cannot see whether
the target app acted. While the PC is not connected, PC tiles are dimmed with **Offline** and a tap says *Nothing was sent*.
Taps are never queued or replayed after a reconnect.

![Tiles with live state](docs/screenshots/phone-tiles.png)

### 4. Edit tiles, pages and grid on the phone
Tap **Edit**: tap a tile to change its action, label and icon; change the grid size; add, rename or delete pages
(up to 8); or restore the starter tiles. Shrinking the grid never deletes a shortcut, it moves them to free spots.

### 5. Drag to move shortcuts (new in 1.9)
In Edit mode, press and hold a tile until the phone buzzes, then drag it. Drop it on another tile to **swap** the
two, or on an empty tile to **move** it. Hold it against the left or right screen edge and the page turns, so you can
take a shortcut from page 3 to page 2 or to any position. A short tap still opens the editor.

![Dragging a tile to the page edge](docs/screenshots/phone-drag-edge.png)

Animated: [within a page](docs/screenshots/phone-drag-same-page.gif), [across pages](docs/screenshots/phone-drag-other-page.gif).

The Windows app does the same with the mouse (see below). The PC only *asks*; the phone checks that both tiles are
still the ones the PC saw and refuses otherwise, so a stale window can't move the wrong tile.

### 6. PC stats page
Swipe right from Home: CPU load, clock and threads, RAM (used, free, cached, memory type, top memory apps), GPU load
and video memory, disks, network speed and up time, with history lines. Measured only while a phone is looking at the
page, so it costs nothing the rest of the time.

![PC stats](docs/screenshots/phone-pc-stats.png)
![RAM details](docs/screenshots/phone-ram-details.png)

### 7. Fast file transfer, both ways
**Files** sends photos, videos or any files to the PC (saved in `Downloads\DeskDeck`), and the PC sends files to the
phone (`Downloads/DeskDeck`). It uses up to 4 parallel encrypted connections, shows speed in **MB/s** with Mbps in
brackets, and you can **pause, resume or stop** from either side. A built-in **Wi-Fi speed test** (nothing is saved)
shows what limits you: Wi-Fi, the PC's connection, or the phone's storage. Android's share menu has **Send to PC**.

![Files and speed test](docs/screenshots/phone-files-speed-test.png)

### 8. Clipboard sync
Optional, off by default, text only. Copy on the PC and paste on the phone straight away. Phone-to-PC happens when
you switch back to DeskDeck, from a button, or via **Send to PC** in the share menu. Text that password managers mark
private is never sent.

![Clipboard sync](docs/screenshots/phone-clipboard.png)

### 9. Landscape or portrait
A button in the top bar switches between sideways (desk stand) and upright, and remembers the choice.

![Portrait Home](docs/screenshots/phone-home-portrait.png)

### 10. Stays connected in the background
Once paired, the phone keeps the PC connection when you minimise the app or the screen turns off (an Android
foreground service with a quiet notification and a **Disconnect** button).

### 11. Windows companion
A tray app with a black-and-yellow glass window. Closing the window keeps DeskDeck in the tray (and frees the
window's memory); **Exit DeskDeck** quits.

| | |
|---|---|
| ![Home](docs/screenshots/windows-home.png) | ![Shortcuts](docs/screenshots/windows-shortcuts.png) |
| **Home**: now playing, PC volume and brightness, clipboard switch, connections (Wi-Fi, USB, Bluetooth) and an activity log. | **Shortcuts**: see and edit the phone's tiles from the PC. |
| ![Send files](docs/screenshots/windows-files.png) | ![Edit shortcut](docs/screenshots/windows-editor.png) |
| **Send files**: drag files onto the window, with pause/resume/stop. | **Edit shortcut**: keyboard combo (click and press keys), website, PC app, media key, mic mute, phone link. |
| ![Pair](docs/screenshots/windows-pair.png) | ![Settings](docs/screenshots/windows-settings.png) |
| **Pair a phone**: one-time QR and code. | **Settings**: run in tray, start with Windows, clipboard, USB, Bluetooth. |
| ![Paired phones](docs/screenshots/windows-phones.png) | ![Apps](docs/screenshots/windows-apps.png) |
| **Paired phones**: revoke any phone at once. | **Apps**: the allow-list of apps a phone may start. |

**Drag to move on Windows (1.9).** In **Shortcuts**, drag a tile onto another tile (swap) or an empty one (move).
Hover over a page name to open that page while dragging, or drop on the page name to use its first empty spot. A
floating copy follows the mouse, the target is outlined, Escape cancels, and the window says *Moved on the phone* once
the phone has done it.

![Windows drag](docs/screenshots/windows-drag.png)

> **Both apps must be 1.9** for moves from the PC. A 1.8 phone ignores the request and the window says so after
> 6 seconds.

### 12. Ways to connect
| Link | How | Notes |
|---|---|---|
| **Wi-Fi / LAN** | Default. Same network, QR or typed code. | Guest networks with client isolation block it. Files need Wi-Fi. |
| **USB cable** | Needs USB debugging and Android platform-tools on the PC. | Uses `adb reverse`; same encrypted handshake. |
| **Bluetooth** | Devices already paired in Android settings. | Same protocol over RFCOMM. |

### 13. Memory efficient
Phone: the always-on clock, sky and background reuse their shapes and gradients instead of creating new ones every
frame; stats and transfers stream through small fixed buffers; off-screen pages aren't kept. PC: the exe is not
compressed (so Windows can share its pages), transfer buffers are returned after a transfer, nothing is polled in the
tray when no phone is connected, and the window's browser is trimmed in the background and ended when closed.
Measured on a Linux build machine (server part of the app): memory kept after a transfer and speed test went from
109 MB to 82 MB. **Not yet measured on Windows or on a phone.**

---

## Install

### Phone
1. Copy `DeskDeck.apk` to the phone and open it. Allow "Install unknown apps" when Android asks.
2. Open **DeskDeck**. It already works as a clock and runs phone tiles, without a PC.

The test APK is signed with a debug key. If you later build it yourself, uninstall this copy first.

### Windows PC (Windows 10 or 11, x64)
1. Unzip `DeskDeckCompanion-win-x64.zip` anywhere and run `DeskDeckCompanion.exe` (no .NET install needed). It is
   unsigned, so SmartScreen may warn: choose *More info → Run anyway*.
2. When Windows Firewall asks, allow **Private networks** only.
3. The window opens on **Pair a phone**. Closing it keeps DeskDeck in the tray.

Settings are in `%APPDATA%\DeskDeck\config.json`; pairing keys in it are encrypted with Windows DPAPI.

## Pair your phone and PC
1. Phone and PC on the same Wi-Fi.
2. PC: **Pair a phone** → **Start pairing**. A QR code and a 10-character code appear; they work once and expire after
   3 minutes. Three wrong tries close the window.
3. Phone: tap the status pill at top left → **Scan QR code** (or type the address, port 47821 and code).
4. On Android 17, allow *Nearby devices / local network*; without it Android blocks the connection.
5. The pill turns green: `<PC name> connected`.
6. To let tiles start PC apps: PC → **Apps** → **Add app…**.

**Forget or revoke from either side.** Phone: status pill → **Forget this PC**. PC: **Paired phones** → **Revoke**.
A revoked phone cannot reconnect without pairing again.

## Using it day to day
* **Home** (first screen): clock, media, volume and brightness. **Swipe right** for PC stats, **left** for tiles.
* **Edit**: clock style, tiles, grid, pages, drag to move.
* **Clipboard** and **Files** are in the top bar. The last button rotates the screen.
* **Connection states:** not paired → Pairing… → Connecting… → connected. If the PC goes away it retries after 1, 2, 4 … 15 s; tap the pill → *Retry now*.

Troubleshooting: see [docs/USER-GUIDE.md](docs/USER-GUIDE.md).

## Security
No shell, no elevation, no login-screen control, no unauthenticated listener, no cloud. The phone can only send a key
combination, a media key, the id of an app you allowed, an http/https address, a mic toggle, or a tile move/edit. See
[docs/SECURITY.md](docs/SECURITY.md) for the design.

## Build from source
```bash
# Android (JDK 17+, Android SDK 37.1)
cd android
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :app:assembleRelease          # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest        # UI + model tests
tools/run-interop-test.sh               # phone code vs. the real Windows server code (needs .NET 10 SDK)

# Windows (.NET 10 SDK; building works on Linux, running needs Windows)
cd windows
dotnet test DeskDeck.Core.Tests
dotnet publish DeskDeck.Companion -c Release -r win-x64 --self-contained true \
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o publish
```

## Project layout
```
android/app/src/main/java/com/deskdeck/app/
  model/   tiles, actions, layout (versioned file), clock options
  data/    layout file, pairing storage, display settings
  actions/ phone-side actions
  net/     protocol, transports, connection manager (no Android imports; tested on desktop JVM)
  ui/      Compose screens: dashboard, clock faces, tile drag, editor, stats, files
android/protocol-tests/   runs the phone's connection code against the Windows server code
windows/DeskDeck.Core/        protocol, pairing, storage, server (no Windows-only code)
windows/DeskDeck.Companion/   WinForms tray app, WebView2 UI (web/index.html), SendInput, DPAPI
windows/DeskDeck.Core.Tests/  xUnit tests
windows/DeskDeck.TestHost/    console host used only by the interop test
```

## What is tested and what is not
Passed here: 59 Windows server tests; phone model tests; the phone's real connection code against the real Windows
server code (pairing, taps, reconnect with no replay, revoke, tile edits and moves, file transfer, speed test);
release APK build and Android lint (warnings only); the Windows exe builds; all screens rendered with sample data.

**Not run:** a real phone or emulator, real Windows (key sending, mic mute, media session, DPAPI, tray, WebView2),
USB cable and Bluetooth on real hardware, real Wi-Fi speed, and the Robolectric UI tests (written, but a 165 MB
download was refused here). The full table is in [CHECKLIST.md](CHECKLIST.md).

## Licence
MIT. See [LICENSE](LICENSE). The bundled clock fonts keep their own SIL Open Font License (`android/third_party/fonts/`).

## More documentation
* [docs/FEATURES.md](docs/FEATURES.md): every feature in detail.
* [docs/USER-GUIDE.md](docs/USER-GUIDE.md): step-by-step use and troubleshooting.
* [docs/SECURITY.md](docs/SECURITY.md): security design.
* [docs/RELEASE-NOTES.md](docs/RELEASE-NOTES.md): full history of every version.
* [CHECKLIST.md](CHECKLIST.md): what to test yourself, and what was tested.
