# DeskDeck release notes (full history, 1.0 to 1.9)

Turns an old Android phone into a desk clock with programmable shortcut tiles (2×2 up to 3×4 per
page, up to 8 swipeable pages). Tiles can run
on the phone (open an app or link) or on your Windows PC (your own key combination, an app you
allowed, or a media key). The PC side is a small tray app, **DeskDeck Companion**.

No account, no cloud. The phone talks to the PC only after pairing, over your local Wi-Fi, a USB
cable, or Bluetooth. All three carry the same encrypted, authenticated connection.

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
1. Copy `DeskDeck.apk` to the phone (USB, cloud drive, or `adb install -r DeskDeck.apk`).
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
4. The window opens on **Pair a phone** the first time, later on **Home**. By default the close
   button (X) hides the window and DeskDeck keeps running in the tray (notification area), so your
   phone stays connected; a one-time balloon says so. To quit, use **Exit DeskDeck** at the bottom of
   the left menu, or tray icon → **Exit**. If you prefer X to quit, change it in **Settings → Window**. *Start when I sign in* is also in Settings.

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

## Home page: clock and media controller (phone)
The app runs in landscape. Page 1 (**Home**) shows the clock on the left and, on the right, a
now-playing card for whatever plays on the PC: album art, title, artist and the player (Chrome,
Edge, Spotify…), a big play/pause button, previous/next, and a progress bar you can drag to jump.
Below it, **PC volume** and **PC screen brightness** sliders with − / + buttons; tap the speaker icon
to mute. Swipe left for your tile pages; a small clock stays at the top there.

How it works on the PC: the companion uses Windows' own media session API (the same one behind
the media controls in the Windows volume flyout). Browsers publish YouTube and YouTube Music tabs
there, so play/pause, next and previous reach the tab directly, even when the browser isn't the
active window. If nothing has published a session, media tiles fall back to media keys.
* *Next* is greyed out when the player offers no next track (normal YouTube: only with autoplay or in
  a playlist). *Previous* on YouTube outside a playlist restarts the current video instead.
* Brightness: laptop/tablet built-in screens work through Windows. External monitors work only if they
  support DDC/CI and have it turned on in their own menu; otherwise the slider says it isn't adjustable.

## Ways to connect
The phone tries these in order every time it connects and uses the first that answers. The pill
shows which one is in use, e.g. `MY-PC · USB cable`.
1. **USB cable.** Works without Wi-Fi and without Android 17's local-network permission.
   * Phone: Settings → About phone → tap *Build number* 7 times → Developer options → **USB debugging** on.
   * PC: install Android **SDK Platform-Tools** (it contains `adb`) and put it on PATH, or in the
     default Android SDK folder. DeskDeck → **Settings** → tick **Allow connecting with a USB cable**.
   * Plug in the phone and tap **Allow** on the USB-debugging prompt. DeskDeck runs
     `adb reverse tcp:47821 tcp:47821`, so the phone reaches the PC at its own `127.0.0.1`.
     Home shows *Cable ready*.
   * You can even pair over the cable: start pairing on the PC and type the code on the phone.
2. **Wi-Fi.** The address saved at pairing (needs the same network).
3. **Bluetooth.** For when Wi-Fi is down. Pair the PC and phone in their normal Bluetooth settings
   first. PC: DeskDeck → Settings → **Allow connecting over Bluetooth**. Phone: pill → *Ways to connect*
   → *3. Bluetooth* → **Choose PC…** (asks for *Nearby devices* on Android 12+). Bluetooth is used
   only for an already-paired DeskDeck connection; pairing over Bluetooth isn't supported.

## Edit shortcuts from the PC
The companion window is a local web page shown with Microsoft Edge WebView2 (built into Windows 11
and current Windows 10). It has no network access of its own. If WebView2 is missing, the window
says how to install it; the phone connection keeps working from the tray either way.

DeskDeck → **Shortcuts**. While the phone is connected you see its pages and tiles. Click a tile
(or an empty one) to choose: PC keyboard shortcut (click the box and press the keys; tick *Add
Windows key* for Win combos), website, PC app (from your allowed list, with *Add app…* right
there), media key, mic mute, or a phone link. Pick a name and icon and **Save to phone**.
The phone checks the tile with the same rules as its own editor and saves it; the PC shows *Saved
on the phone* or the reason it was refused (for example *Win+L is reserved by Windows*). Phone apps
can only be chosen on the phone. Grid size and pages are set on the phone.

**Move a shortcut (1.9):** drag a tile onto another tile to swap the two, or onto an empty tile to move it
there. To move it to another page, hold it over that page's name for a moment (the page opens, then drop it
where you want), or drop it right on the page name to put it in that page's first empty spot. Escape
cancels. The phone makes the move and sends back its tiles, so the window shows what the phone really has.

## Pages and grid size (phone)
**Edit** → the tool row above the tiles:
* **Grid 2 × 3** → choose 2×2, 2×3, 3×3 or 3×4. In landscape the grid turns sideways. Making the
  grid smaller never deletes shortcuts: the ones that no longer fit move to free spots on later
  pages, or to new pages (a change that would need more than 8 pages is refused).
* **+ Page** adds an empty page (up to 8). **Rename** names the current page. **Delete page**
  removes it after asking. **Starter tiles** puts the starter shortcuts back on the first page.
* Swipe left/right to change pages; the dots and page name under the grid show where you are.
* **Move a shortcut (1.9):** in Edit mode, press and hold a tile until the phone buzzes, then drag it. Drop
  it on another tile to swap the two, or on an empty tile to move it there. To take it to another page,
  hold it against the left or right edge of the screen: after about half a second the page turns (keep
  holding to go further), then drop it.
* Tapping an **empty tile** opens the editor straight away, even outside Edit mode.

## Use
* **Edit** (top right) → tap any tile. Choose what it does, name, icon, position, or *Clear
  this tile*. **Done** to leave Edit mode.
* Phone tile types: *Phone app* (any app with a launcher icon), *Phone link* (https, mailto:, tel:,
  geo:, or an app's own link; file/content/intent/javascript links are refused).
* In **Edit** mode, tap the **clock** (or its yellow **Clock style** button) to open the clock editor:
  style, font, colour, how the numbers change, seconds, the time-of-day **sky** behind it (sun moving
  across the day, sunset colours, moon and twinkling stars at night) and **Motion effects** (moving sky,
  number changes, tile wiggle in Edit mode). Turn motion off on the oldest phones or to save battery on an
  always-on desk clock. Outside Edit mode, tapping the clock does nothing.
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

### New in 1.9
**Drag shortcuts to move them, on the phone and in the Windows app.**
* **Phone:** tap **Edit**, then press and hold a tile until the phone buzzes and drag it. The tile lifts and
  follows your finger, its old spot goes faint and the spot it will land on gets a yellow outline. Drop it on
  another tile and the two swap places; drop it on an empty tile and it simply moves there. Hold it at the
  left or right edge to turn to the previous or next page (a yellow arrow shows at that edge), then drop it.
  A short tap still opens the tile editor, and nothing moves outside Edit mode.
* **Windows:** in **Shortcuts**, drag a tile with the mouse onto another tile (swap) or an empty one (move).
  Hover a page name to open that page while dragging, or drop on the page name to use its first empty spot.
  The window says *Moved on the phone* once the phone has done it.
* **Safety:** the PC only asks; the phone checks that both tiles are still the ones the PC saw and refuses
  with *The tiles changed on the phone. Try again.* if not, so a stale window can't move the wrong tile.
  Moves use the same encrypted, paired connection as tile edits. Nothing new listens on the network.
* **Both apps need 1.9.** A 1.8 phone ignores the move, and after 6 seconds the Windows window says the
  phone needs DeskDeck 1.9 or newer.

### New in 1.8
**New clock and clock editor.** In **Edit** mode the clock shows a yellow **Clock style** button. It opens a
full-screen editor with a live preview of your clock (sky included) next to the choices, and small live
samples of every style. Changes show at once and are kept on the phone.
* **Styles:** *Classic* (light, large digits; was "Digital"), *Bold* (heavy two-colour digits, date in
  capitals, a thin bar that fills over each minute), *Flip* (split-flap cards; the top flap falls and the
  new half lands), *LED* (seven-segment digits with faint unlit segments, soft glow and a blinking colon),
  *Analog* (open dial, numerals in your font) and *Stacked* (hours over minutes, day and date beside).
* **Fonts:** Clean (the phone's own), Tall (Bebas Neue), Rounded (Varela Round), Mono (Space Mono), Serif
  (DM Serif Display) and Tech (Audiowide). They're bundled in the app (the APK grew by about 0.3 MB) under the SIL
  Open Font License, so they look the same on every phone; licences are in `android/third_party/fonts/` and
  inside the APK. LED draws its own segments, so there the font is used for the date.
* **Colour:** white, yellow or green. The second colour (minutes on Bold and Stacked, the second hand) is
  yellow on a white clock and white otherwise.
* **When the numbers change:** *Fade* (new default: the old digit dissolves while the new one settles in,
  about 0.8 s), *Slide* (a short roll up, shorter than 1.7's) or *None*. Only the digits that change move.
  Flip always flips; Analog and LED don't use this.
* **Show seconds:** small digits beside the minutes, a small third card on Flip, a second hand on Analog.
  With seconds on, the clock updates every second; otherwise once a minute.
* The clock still shifts by a few pixels each minute so it doesn't burn into older screens.
* Your 1.7 choice carries over: "Digital" becomes Classic, Analog and Stacked stay.
* **Memory:** the clock faces build their shapes, gradients and date formats once and reuse them. The
  always-on parts (sky, background glow, analog second hand, LED colon) now only move what's already built,
  so they create no new objects per frame; before 1.8 the sky and background made new gradients on every
  frame. The Bold minute bar and LED redraw once a second, not every frame. Only your chosen font is loaded;
  opening the clock editor loads the other five as well (about 0.5 MB, the size of the font files).

**Windows companion 1.8: less memory.** Nothing changes in how it looks or works; it just holds less.
* **The exe is no longer compressed.** A compressed single-file exe has to unpack its code into memory on
  every start; uncompressed, Windows reads the code straight from the file and can share or drop those pages.
  The exe is bigger on disk (about 135 MB instead of 59 MB) but the zip is smaller (about 51 MB).
* **Transfers give their memory back.** Transfer buffers now belong to the transfer and are freed when it
  ends (before, they stayed parked in the app). About 4 seconds after the last transfer or speed test ends,
  or after the phone disconnects, the app collects and returns the memory to Windows.
* **Nothing is polled in the tray without a phone.** Volume, mic and brightness are only read while a phone
  is connected or the window is open.
* **Lighter window in the background.** When the DeskDeck window is minimised or another app is in front,
  WebView2 is asked to drop what it can rebuild; clicking the window brings it back. Closing the window still
  ends WebView2 completely (as since 1.5).
* **Leaner garbage collector setting** (compacts more eagerly), on top of the 1.5 settings.

What I measured (on this Linux build machine, with the server part of the app, running the phone's real
connection code through a file transfer and a speed test; Windows itself and the WebView2 window can't run here):

| | 1.7 | 1.8 |
|---|---|---|
| App memory kept after the transfer and speed test | 109 MB | 82 MB |
| Of that, .NET objects still held | 54 MB | 8 MB |
| Highest point during the test | 110 MB | 93 MB |
| Private memory at start (single-file build), compressed vs. uncompressed exe | 28 MB | 6 MB |

On Windows the numbers will differ (Windows also trims the tray app's working set after a transfer); please
check them in Task Manager (CHECKLIST R12–R14).

### New in 1.7
**Wi-Fi speed test.** Files → **Test speed** measures the network alone for about 20 seconds: phone → PC
and PC → phone, each with 1 and with 4 connections. The data is generated on the fly and nothing is saved
on either side, so your phone's storage speed doesn't count. Afterwards DeskDeck uses whichever was
faster for real transfers (4 only if it was more than 3% faster), and remembers it. Until you run it, big
transfers use 4 connections as in 1.6. How to read the result:
* Close to the "up to about … MB/s on this link" line: Wi-Fi is the limit. Get the phone nearer the
  router, use 5 GHz, or put the PC on an Ethernet cable.
* Far below that line: something between phone and PC (a PC on Wi-Fi, a busy or old router, a Wi-Fi
  extender) is the limit.
* The test is fast but real transfers are much slower: the phone's storage is the limit (common on
  older phones, especially when receiving).
* The speed test needs both apps on 1.7. A 1.6 PC answers "Update DeskDeck on the PC".

**DeskDeck logo on Windows.** `DeskDeckCompanion.exe` now has its own icon (a yellow clock over a grid of
tiles, the same idea as the phone's app icon) in Explorer, the taskbar, Alt+Tab, the tray and the window's
title bar. It's drawn by `windows/tools/make_icon.py`, with simpler artwork for the small tray sizes.

**Tiles show what's happening.**
* **Mute PC mic** shows *Mic on* (green, mic icon) or *Mic muted* (yellow, crossed-out mic). This is what
  Windows reports for the default microphone, read about once a second, so it also changes when you mute
  from Teams, a keyboard key or Windows settings.
* **Play / Pause** shows *Playing* or *Paused* (or *Nothing playing*) and its icon matches.
* **Next / Previous / Stop** show the song that's playing now, so you see the track change after a tap.
* **Mute** shows *Sound on* / *Sound muted*; **Volume up/down** show the volume.
* Keyboard shortcuts, apps and links can't be checked, so those tiles show *Sent* (or *Opened* for phone
  tiles) for a few seconds after a tap, or *Didn't work* if it failed. *Sent* means Windows accepted the
  keys, not that the app did something.

**Clock and sky are one scene.** The sky (sun, clouds, moon and stars) is now drawn straight behind the
clock with no grey card, so the time and the weather animation sit together on the page background.

**Change the clock only in Edit mode.** Tapping the clock does nothing now. Tap **Edit** in the top bar:
the clock gets a dashed outline and a **Clock style** label; tap it to choose the style (1.8 adds more),
the sky and motion. Tap **Done** and the clock is locked again.

### New in 1.6
**Install both new builds.** File transfer changed in 1.6, so a 1.6 phone and a 1.5 PC (or the other way
round) can still connect and use tiles, but Files says "Update DeskDeck on the PC/phone to 1.6".

**RAM on the PC stats page.** The RAM card shows GB used, the total, how much is free and a percentage
gauge with a history line. Tap it (or **Top RAM apps**) for the details: in use, available, cached,
committed, number of processes, memory type, speed and slots used (when Windows reports them), and the
apps using the most memory, with all of an app's processes added together. Up time moved into the CPU card.

**Faster file transfer.**
* Transfers of 8 MB or more now run over **4 parallel encrypted connections** instead of one. The
  encryption work is spread over several CPU cores on both sides, and a short Wi-Fi hiccup on one
  connection no longer stalls the others.
* The phone no longer fixes its network buffer sizes, so Android sizes them for the link. (In 1.6 I said
  the fixed sizes were the likely reason for ~105 Mbps. That was wrong: at that speed they weren't the
  limit. The speed test in 1.7 shows what really is.)
* Speed is shown in **MB/s** with Mbps in brackets, e.g. "71.0 MB/s (568 Mbps)", plus time left; a
  finished transfer shows its average. 1 MB/s = 8 Mbps, so 900 Mbps is about 112 MB/s.
* The phone's Files screen shows its Wi-Fi link, e.g. "Wi-Fi 6 · 5 GHz · link 1201 Mbps, up to about
  75 MB/s on this link". The PC's Send files page shows how the PC is connected, e.g. "Ethernet cable
  (link 1 Gbps)" or "Wi-Fi (link 866 Mbps)".
* **What 900 Mbps needs**, all at once: a Wi-Fi 6 (or a good Wi-Fi 5) phone showing a link of 1200 Mbps
  or more, close to the router on 5 GHz or 6 GHz; the PC on a gigabit **Ethernet cable** (a PC on Wi-Fi
  shares the air with the phone and roughly halves the speed); and a phone CPU from about 2017 or later
  (older ones can't encrypt that fast). Real Wi-Fi gives about half the link rate, so a phone showing
  "link 866 Mbps" tops out around 50 MB/s and "link 433 Mbps" around 25 MB/s, whatever the app does.
  If Files says **2.4 GHz**, join your router's 5 GHz network.
* I could not measure real Wi-Fi speed (no phone here): see the honest test table in CHECKLIST.md.

**Pause, resume and stop transfers.** Each running transfer has ⏸ / ▶ and ✕ buttons, on the phone's Files
screen and on the PC's Send files page. Either side can pause, resume or stop; the other side shows
"Paused on the PC" or "Cancelled on the phone · 1 of 2 saved". Files that finished before you stopped
are kept; the half-received file is deleted. A transfer the PC offered can also be cancelled before the
phone picks it up.

**Clipboard sync switch on Windows.** The PC's Home page has a **Clipboard sync** card with a switch,
and the tray icon menu has a **Clipboard sync** tick. They do the same as Settings → Clipboard sync.
Sync still only happens when the phone's own Clipboard switch is on too.

**Upright or sideways.** The new button at the right end of the phone's top bar switches DeskDeck
between landscape (sideways, the default for a desk stand) and portrait (upright). Your choice is
remembered. Upright, the top bar shows icons only, the stats page stacks its cards, and Files puts the
**+** card above the list.

**Smoother sliders and media controls.**
* Volume and brightness sliders (phone and PC window) no longer jump back while you drag: the slider
  follows your finger, sends at most every 60 ms (always including the final value), and keeps your value
  after you let go until the PC confirms it.
* The phone's slider thumb jumps straight to where you touch.
* The PC applies only the newest brightness value when several arrive quickly, on a background worker,
  so a slow monitor doesn't queue up old values. Volume is read back right after it's set, so the phone
  doesn't briefly show the old level.
* Play/pause changes the button at once; the song position moves smoothly and only corrects itself
  when it's more than 1.5 s off.

### PC stats page (1.5)
Swipe right from Home (Home is still the first screen you see) to open **PC stats**: CPU load, clock
speed and threads, RAM used, GPU load and video memory, free space on each drive, network speed and
up time, with small history lines for CPU and GPU. The numbers come from the same Windows sources
Task Manager uses. The PC only measures while a phone is showing this page, so it costs nothing the
rest of the time. Temperatures aren't shown: Windows doesn't offer them without admin rights or extra
drivers.

### Clipboard sync (1.5)
The **Clipboard** button next to Edit has an on/off switch (off until you turn it on).
* PC → phone: copy text on the PC and it's ready to paste on the phone straight away, even while
  DeskDeck is minimised.
* Phone → PC: Android only lets an app read the clipboard while it's on screen, so text you copy
  on the phone goes to the PC when you switch back to DeskDeck, or when you tap **Send phone
  clipboard to PC**. You can also use Android's share menu → **Send to PC** on selected text.
* Text only (up to 48 KB). Text that password managers mark as private on Windows is never sent.
  The PC also has its own switch under Settings → Clipboard sync.

### File transfer (1.5)
The **Files** button next to Edit opens the transfer screen. Tap the big **+** to pick any files
(photos, videos, PDFs, documents, anything); they're saved on the PC in **Downloads\DeskDeck**.
From the PC, open **Send files** and drag files onto the window (or *Choose files*); they're saved
on the phone in **Downloads/DeskDeck** (Android 8 and 9: in DeskDeck's own Download folder). You
can also share files from any app with **Send to PC**.
* Works when the phone is connected over **Wi-Fi** (not over the USB cable or Bluetooth).
* Speed: files go straight from phone to PC over your own network, encrypted, with no cloud, no
  size limit and no throttling. The phone keeps Wi-Fi in high-performance, low-latency mode while a
  transfer runs. See **New in 1.6** for the parallel connections and what limits the speed.
* Received files on Windows are tagged like downloads, so Windows warns before running a program
  that came from the phone.

### Memory use (1.5)
* PC: closing the window now really closes it (DeskDeck keeps running in the tray), which ends the
  window's WebView2 browser processes, usually the biggest part of DeskDeck's memory. It reopens in
  about a second. Background garbage collection is turned off and memory is handed back to Windows
  when the window closes. Stats are only measured while a phone shows them; the clipboard is only
  read when a phone has sync on.
* Phone: stats only flow while the stats page is on screen and the app is open; transfers stream
  through a few fixed 512 KB blocks (about 5 MB with 4 connections) whatever the file size;
  off-screen pages aren't kept in memory.

### Look (1.4)
Both apps use one black glass theme. Black is the main colour; yellow and green are only small
accents: yellow marks PC tiles, active controls and the play button; green marks phone tiles and
"connected". Warnings are yellow. Tiles no longer have their own colours (older layouts keep the
stored value, it just isn't shown).

### Staying connected when minimised (1.4)
Once paired, the phone keeps the PC connection open when you minimise DeskDeck or the screen turns
off. Android only allows that from a *foreground service*, so a quiet notification shows
"Connected to <PC>" while it runs. Its **Disconnect** button stops the background connection until
you open DeskDeck again. On Android 13+ the app asks once to show notifications; if you say no,
the connection still stays up, you just don't see the notification. If Android kills the app
(rare, or after a battery-saver setting), opening DeskDeck reconnects. On battery, Android's Doze
can still pause the network after a while with the screen off; a desk clock on its charger isn't
affected. Forgetting the PC stops the service.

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
* USB and Bluetooth are just other pipes for the same protocol: a USB or Bluetooth connection still
  has to pass the paired-key handshake, and nothing runs before that. The USB link needs USB
  debugging, which you turn on and approve on the phone; DeskDeck only asks adb for a port reverse.
  Bluetooth uses only devices you already paired in Android's settings (no scanning).
* Tile edits from the PC come only over an authenticated connection, and the phone re-checks them
  (same shortcut and link rules, keeps its own tile ids) before saving. The phone's layout is sent
  only to the paired PC and contains no pairing secrets.
* File transfers: every parallel connection does the same paired-key handshake with its own fresh
  keys, and the PC accepts it only while that phone's normal connection is up. An extra connection
  can only join a transfer that its own phone started, and only before data starts flowing. Received
  file names are cleaned (no paths, no reserved names) and files land only in Downloads\DeskDeck.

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
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o publish
publish\DeskDeckCompanion.exe
```
(On Linux/macOS use `\` instead of `^` for line continuation.)

## Code layout (for Part 2 later)
* `app/.../model` – tile and action model (serialisable, versioned layout file).
* `app/.../data` – layout file and pairing storage.
* `app/.../actions` – phone-side actions.
* `windows/DeskDeck.Companion/web/index.html` – the companion's interface (HTML/CSS/JS, embedded in the exe).
* `app/.../net` – protocol, transports (Wi-Fi/USB sockets) and connection manager (no Android
  imports; tested on a desktop JVM). `app/.../bluetooth` – the Android Bluetooth link.
* `app/.../ui` – Compose screens.
* `windows/DeskDeck.Core` – protocol/server shared by the tray app and tests; the Windows-only parts
  (SendInput, DPAPI, WinForms, adb bridge and Bluetooth listener in `Bridges.cs`) are isolated in
  `DeskDeck.Companion`.
