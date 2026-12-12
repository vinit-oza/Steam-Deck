# DeskDeck 1.9: test it yourself

Tick each line on your own phone and PC. Write down the phone model + Android version and the
Windows version you used.

## A. Phone on its own (PC companion not running)
- [ ] A1. Install `DeskDeck.apk` (over the old one is fine; your tiles are moved to page 1 automatically), open DeskDeck. Big clock, date, six tiles, pill says `PC: not paired`.
- [ ] A2. Clock format: Android Settings → System → Date & time → toggle *Use 24-hour format*. Return to DeskDeck: the clock switches (AM/PM label appears/disappears) within a minute, usually at once.
- [ ] A3. Rotate the phone: portrait (clock above a 2×3 grid) and landscape (clock left, 3×2 grid right) both fit with nothing cut off.
- [ ] A4. Tap **Phone settings**: Android Settings opens. Go back.
- [ ] A5. **Edit** → tap an empty or any tile → *Phone app* → *Choose app…* → pick an app (e.g. Camera) → name it → **Save** → **Done**. Tap it: that app opens. Turn Wi-Fi off and tap again: it still opens.
- [ ] A6. Edit a tile → *Phone link* → `https://example.com` → Save. Tap: the browser opens.
- [ ] A7. Invalid targets: Edit → *Phone link* → `file:///sdcard` → Save stays disabled with a reason. Uninstall the app you mapped in A5 (or map one, then uninstall it), tap its tile: red message "… isn't installed or can't be opened".
- [ ] A8. Tap a PC tile (e.g. **Mute mic**): it's dimmed with **Offline**; message says *PC not connected. Nothing was sent.*
- [ ] A9. Edit mode: change a tile's icon and colour, move it with the arrows under *Position*, and **Clear this tile** on another. Done.
- [ ] A10. Restart: swipe DeskDeck away from Recents (or reboot the phone), reopen. All edits from A5–A9 are still there.

## B. Pair with Windows
- [ ] B1. Run `DeskDeckCompanion.exe`. Allow it on Private networks if the firewall asks. Tray icon appears.
- [ ] B2. **Start pairing** shows a QR code, a code like `7K2QH-9XMDA`, the PC address and a 3:00 countdown.
- [ ] B3. Phone: tap the pill → *Scan QR code* (or type address + code) → **Pair**. On Android 17, allow local network / nearby devices. Message *Paired with <PC>*; pill turns green `<PC> connected`.
- [ ] B4. PC **Paired phones** tab shows your phone as *Connected (ip:port)*.
- [ ] B5. Wrong code: start pairing again on the PC, type a wrong code on the phone: *Wrong pairing code.* After 3 wrong tries the PC closes the pairing window. Let a code expire (3 min): pairing is refused.

## C. Windows shortcut with a visible effect
- [ ] C1. Open Notepad on the PC and click into it.
- [ ] C2. Phone: Edit → a tile → *PC shortcut* → tick **Ctrl** (and untick others) → main key `A`, Save; Edit another → *PC shortcut* → **Ctrl** + **Shift** + key `S` (Save As). Type some text in Notepad, then tap the Ctrl+A tile: all text gets selected. Tap the Ctrl+Shift+S tile: the Save As dialog opens. Phone says `Sent Ctrl+Shift+S to notepad (…)`.
- [ ] C3. Your own combo: map something you use, e.g. **Ctrl+Shift+M** in Teams/Zoom, or **Win+D**. Visible effect happens on the PC.
- [ ] C4. Media: start music/video in a browser or Spotify, tap **Play / Pause** and **Next track**.
- [ ] C5. PC app: PC → *Apps* tab → *Add app…* → pick e.g. `C:\Windows\System32\notepad.exe`. Phone: Edit → *PC app* → Notepad → Save. Tap: Notepad starts; phone says *Windows started Notepad.*
- [ ] C6. Admin window: open Task Manager (it runs as admin) and keep it in front. Tap a PC shortcut: phone shows *blocked … runs as administrator* (or "sent" with a warning if Windows hides the detail). Nothing happens in Task Manager.

- [ ] C7. Website: Edit → a tile → *PC website* → `www.youtube.com` → Save. Tap: YouTube opens in the PC's default browser. Phone says *Opened www.youtube.com in the PC's browser.*
- [ ] C8. Mic: Edit → **Mute PC mic** (or any tile) → *PC mic mute* → Save. Tap: phone says *PC microphone is now MUTED (checked with Windows)*; Windows Sound settings → Input shows the mic muted, and Teams/Zoom/Discord show it muted. Tap again: *now ON*. (If you set the tiles up before this update, your old Mute mic tile still sends Ctrl+Shift+M: change it to *PC mic mute*.)

## D. Disconnect, reconnect, no duplicates
- [ ] D1. Open Notepad, tap a tile that types into it (e.g. map **Shift+A**). One `A` appears per tap.
- [ ] D2. Quit the companion (tray → Exit). Within ~15 s the pill turns red `disconnected`, PC tiles show **Offline**. Tap Shift+A three times: *Nothing was sent.* Phone tiles still work.
- [ ] D3. Start the companion again. Pill turns green within ~15 s (or tap pill → *Retry now*). Notepad got **no** extra `A`s.
- [ ] D4. Turn the phone screen off for a minute, turn it on: it reconnects; no extra actions on the PC.
- [ ] D5. Turn off the PC's Wi-Fi/unplug Ethernet briefly, reconnect: same result as D3.

## E. Forget and revoke
- [ ] E1. PC → *Paired phones* → select the phone → **Revoke**. The phone disconnects at once and shows `needs attention` / "isn't paired with this PC anymore". PC tiles stay offline.
- [ ] E2. Pair again (B2–B3). Then phone → pill → **Forget this PC**: message *Forgotten on both the phone and the PC*; the phone disappears from the PC's list; the pill says `PC: not paired`.

## G. Look and feel
- [ ] G1. Tap **Edit**, then the clock → try the styles (see R). The choice is kept after restarting the app.
- [ ] G2. Sky: by day a glowing sun with turning rays and drifting clouds; around 5–7 am / 5–8 pm a low orange sun; at night a moon with twinkling stars. (Change the phone's time to check quickly, then set it back.)
- [ ] G3. Tiles: press bounces, the icon pops, a light sweeps across, and a green/red ring fades after the result. In Edit mode the tiles wiggle gently.
- [ ] G4. Turn *Motion effects* off: the screen becomes still (sky stays as a picture, no wiggle) and taps still work.
- [ ] G5. Windows companion: dark window with a left menu; the status dot breathes; the pairing page shows a countdown ring around the remaining time.

## H. Windows app fixes
- [ ] H1. Open DeskDeck on the PC at 100%, 125% and 150% display scaling (Settings → Display → Scale). Every page (Home, Shortcuts, Pair, Phones, Apps, Settings) shows its content: no blank or black areas, no text cut off or overlapping.
- [ ] H2. Switch quickly between pages and resize/maximise the window: no flicker to blank.
- [ ] H3. Click the window's X: it hides, a balloon says DeskDeck is still running, the phone stays green. Double-click the tray icon: it comes back.
- [ ] H4. **Exit DeskDeck** (bottom of the left menu) quits completely; the phone goes red within ~15 s.
- [ ] H5. Settings → *Closing the window exits DeskDeck completely* → X now quits. Set it back if you like.

## I. Edit phone shortcuts from the PC
- [ ] I1. With the phone connected, PC → **Shortcuts** shows the same tiles, names and colours as the phone (and page buttons if the phone has more than one page).
- [ ] I2. Click a tile → *PC keyboard shortcut* → click the box → press Ctrl+Shift+S → name it → **Save to phone**. PC says *Saved on the phone*; the phone tile changes within a second; tapping it in Notepad opens Save As.
- [ ] I3. Click an empty tile → *Open a website on the PC* → `www.youtube.com` → Save. The tile appears on the phone and works.
- [ ] I4. Try a refused one: shortcut with *Add Windows key* + L → Save. The PC shows the refusal reason (the PC dialog itself may already block it); the phone tile is unchanged.
- [ ] I5. *Start a PC app* → **Add app…** inside the dialog → pick notepad.exe → Save. Tapping the tile on the phone starts Notepad.

## J. Grid sizes and pages (phone)
- [ ] J1. Edit → **Grid 2 × 3** → choose **3 × 4**: twelve smaller tiles, labels still readable, the six existing shortcuts kept. Rotate: it turns sideways and still fits.
- [ ] J2. Choose **2 × 2**: four tiles on page 1, the other shortcuts moved to page 2 (swipe left). Nothing lost.
- [ ] J3. **+ Page**, **Rename** it (e.g. "Streaming"), add a tile there. Swipe between pages; dots and the page name follow.
- [ ] J4. **Delete page** asks first, then removes it.
- [ ] J5. Restart the app: grid, pages, names and tiles are all kept.
- [ ] J6. Outside Edit mode, tap an empty tile: the editor opens.

## K. More ways to connect
- [ ] K1. USB: turn on USB debugging on the phone, install Platform-Tools on the PC, PC → Settings → tick *USB cable*, plug in, tap Allow on the phone. PC Home says *Cable ready*. Turn Wi-Fi off on the phone: the pill shows `<PC> · USB cable` and PC tiles work.
- [ ] K2. Unplug the cable with Wi-Fi on: it reconnects over Wi-Fi (pill `· Wi-Fi`) within ~15 s; no repeated taps on the PC.
- [ ] K3. Bluetooth: pair phone and PC in their Bluetooth settings. PC → Settings → tick *Bluetooth* (Home shows it listening). Phone → pill → *Ways to connect* → *Choose PC…* → pick the PC. Turn phone Wi-Fi off and unplug USB: the pill shows `· Bluetooth` and PC tiles work (may take a few seconds longer).
- [ ] K4. Bluetooth *Turn off* on the phone, or untick it on the PC: the phone stops using it.

## L. Home page media controller (phone, landscape)
- [ ] L1. The app opens in landscape (and stays landscape when you turn the phone). Page 1 shows the clock on the left and the media card and PC controls on the right.
- [ ] L2. Play a song on **YouTube Music** in Chrome or Edge on the PC. Within ~2 s the card shows the title, artist, album art and "Chrome"/"Edge"; the progress bar moves.
- [ ] L3. Tap pause/play, next and previous: the browser tab reacts even when another window is in front.
- [ ] L4. Normal **YouTube** video: play/pause works; next works with autoplay on or in a playlist (greyed out otherwise); previous restarts the video.
- [ ] L5. Drag the progress bar: the song jumps there.
- [ ] L6. Spotify desktop app: same as L2–L3.
- [ ] L7. Volume slider and − / +: the Windows volume changes, and changing it on the PC moves the phone slider within ~1 s. Tap the speaker icon: mutes/unmutes.
- [ ] L8. Brightness slider on a laptop: the screen brightness changes. On a desktop with an external monitor: works if the monitor has DDC/CI on; otherwise the phone says *PC brightness not adjustable*.
- [ ] L9. Swipe left: your tile pages, with a small clock at the top.

## M. New Windows window
- [ ] M1. The window shows the new dark design (sidebar, glass cards). Home shows the same now-playing card with volume and brightness sliders, the three connections and the activity list.
- [ ] M2. Pair a phone: before you click *Start pairing* the QR area is a dashed placeholder (not a white box). After clicking, the QR code and countdown appear.
- [ ] M3. Shortcuts: icons no longer overlap the titles; the phone picker (with 2+ phones) and page tabs match the dark theme. Edit a tile in the dialog and save: the phone updates.
- [ ] M4. Settings switches, Apps add/remove, and Revoke (click twice) work.
- [ ] M5. If the window is blank or shows a WebView2 message, tell me your Windows version.

## N. Black theme and staying connected (1.4)
- [ ] N1. Phone: background is black; tiles are black glass with a small yellow icon (PC tiles) or green icon (phone tiles). No blue, purple or other colours anywhere (album art excepted).
- [ ] N2. Phone Home: the play button is yellow, the volume and brightness bars are yellow, the status dot is green when connected and yellow while connecting or disconnected.
- [ ] N3. Windows window: black, yellow for the selected menu item, buttons and sliders; green for "connected"; tiles match the phone.
- [ ] N4. Pair, then press the phone's Home button. A "DeskDeck: Connected to <PC>" notification appears. Wait 2 minutes: the PC's Home page still shows the phone connected. Reopen DeskDeck: it's connected straight away, without showing *Connecting…*.
- [ ] N5. With DeskDeck minimised, turn the phone screen off for 5 minutes (phone on its charger). Turn it on and open DeskDeck: it's still connected (no reconnect message on the PC's activity list).
- [ ] N6. Tap **Disconnect** in the notification: the notification goes away and the PC shows the phone disconnected. Open DeskDeck: it reconnects and the notification comes back when you minimise.
- [ ] N7. Phone → pill → **Forget this PC**: the notification disappears.

## O. PC stats, clipboard and files (1.5)
- [ ] O1. The app opens on Home. Swipe right: **PC stats** shows CPU %, RAM, GPU (name, %, VRAM), disks, network and up time; numbers change every 1–2 s and roughly match Task Manager.
- [ ] O2. On a PC with two GPUs (laptop), both the load and the name are for the right GPU. Write down what you see if not.
- [ ] O3. Swipe back to Home, then check Task Manager: DeskDeck Companion's CPU use drops to ~0 (stats stop when the page isn't showing).
- [ ] O4. Clipboard → switch on. Copy text on the PC, long-press a text box on the phone → Paste: it's there (also with DeskDeck minimised).
- [ ] O5. Copy text in another phone app, switch back to DeskDeck, press Ctrl+V on the PC: it's there. Copy a password from a Windows password manager: it does **not** reach the phone.
- [ ] O6. Switch clipboard sync off: copying on either side no longer reaches the other.
- [ ] O7. Files → **+** → pick 3 photos and a PDF: progress and speed show; they appear in Downloads\DeskDeck on the PC. Note the speed for a large video and your Wi-Fi type.
- [ ] O8. On the PC, drag 2 files onto the DeskDeck window: the phone shows them arriving and they open from **Open …** and appear in the phone's Downloads/DeskDeck.
- [ ] O9. In the phone's Gallery or Files app, share a picture → **Send to PC**: it arrives on the PC. Share selected text → **Send to PC**: it lands on the PC clipboard.
- [ ] O10. Connect over the USB cable instead of Wi-Fi: Files says it needs Wi-Fi; nothing is sent.
- [ ] O11. Close the DeskDeck window (X) and check Task Manager: the "msedgewebview2" processes under DeskDeck go away and memory drops; reopening from the tray works.

## S. Drag shortcuts to move them (1.9)
Install **both** 1.9 builds (S1–S6 are the phone, S7–S12 Windows).
- [ ] S1. Outside Edit mode, press and hold a tile: nothing lifts, and a tap runs the shortcut as before.
- [ ] S2. Tap **Edit**. Press and hold a tile: the phone buzzes and the tile lifts under your finger. Drag it over another tile: that tile gets a yellow outline. Let go: the two have swapped.
- [ ] S3. Drag a shortcut onto an empty tile: it moves there and its old spot is empty.
- [ ] S4. Add a page if you have only one. Drag a tile to the right edge and hold: a yellow arrow shows, and after about half a second the next page slides in. Drop it on a spot there: it's on that page now and the bar says "Moved to <page name>". Try the left edge too.
- [ ] S5. A quick tap on a tile in Edit mode still opens the editor. Scrolling between pages by swiping still works when you're not dragging.
- [ ] S6. Restart the app: the moved tiles stay where you put them.
- [ ] S7. Windows: open **Shortcuts** with the phone connected. Click a tile: the editor opens (no drag).
- [ ] S8. Drag a tile onto another tile: a yellow-edged copy follows the mouse, the tile under it is outlined. Drop: "Moving it on the phone…" then "Moved on the phone.", and the phone shows the swap at the same moment.
- [ ] S9. Drag a tile onto an empty tile: it moves there, on the PC and on the phone.
- [ ] S10. Drag a tile over another page's name and hold: that page opens. Drop it on a spot there. Then drag one and drop it straight on a page name: it goes to that page's first empty spot (a full page says so and nothing moves).
- [ ] S11. Start a drag and press Escape: nothing moves.
- [ ] S12. With a 1.8 phone (if you still have one), drag a tile on the PC: after about 6 seconds the window says the phone needs DeskDeck 1.9 or newer, and nothing changes.

## R. New clock styles, fonts and editor (1.8)
Install both 1.8 builds (R1–R11 are the phone, R12–R14 Windows).
- [ ] R1. Without Edit mode, tap the clock: nothing happens and there is no "Clock style" button.
- [ ] R2. Tap **Edit**: a yellow **Clock style** button appears on the clock. Tap it: the clock editor opens full screen with a live preview and samples of all six styles.
- [ ] R3. Try each style: Classic, Bold, Flip, LED, Analog, Stacked. The preview and the samples show the current time; the home clock matches after **Done**.
- [ ] R4. Try each font. Digits stay sharp and don't jump sideways when a minute changes. (Serif and Tech have digits of different widths, so they get even spacing instead.)
- [ ] R5. Try white, yellow and green. Bold shows two colours; LED's unlit segments are faint, not missing.
- [ ] R6. Leave it on Classic with **Fade** and watch a minute change: only the changed digits fade, calmly. Try **Slide** and **None**. Then Flip: the top flap falls and the new bottom lands, about 0.8 s.
- [ ] R7. Turn on **Show seconds** on each style. Turn off **Motion effects**: numbers change without animation, the LED colon stops blinking and the analog second hand ticks instead of sweeping.
- [ ] R8. Turn the phone upright (rotate button) and open the editor again: preview on top, choices below, everything reachable by scrolling.
- [ ] R9. Restart the app: style, font, colour, number change and seconds are kept. A phone that had "Digital" in 1.7 now shows Classic.
- [ ] R10. Leave it on Flip or LED with seconds on for an hour: the phone doesn't get hot or laggy. (Tell me if it does; seconds redraw every second.)
- [ ] R11. Memory: Settings → Apps → DeskDeck → Memory (or Developer options → Memory), note the average. Leave the Home page on for a few hours with the sky on: the number stays about the same instead of creeping up. Please send me the figure.
- [ ] R12. Windows: install the 1.8 exe (Exit the old one from the tray first). Task Manager → Details, add the "Memory (private working set)" column if needed. With the window closed and the phone connected, note DeskDeckCompanion.exe's memory. Please send me the 1.7 and 1.8 figures if you still have 1.7 noted.
- [ ] R13. Send a big file (1 GB) and run the speed test. About 5 seconds after both finish, DeskDeckCompanion.exe's memory drops back close to where it was in R12.
- [ ] R14. Open the window, then click another app: the "msedgewebview2" processes under DeskDeck shrink a little after a few seconds. Click DeskDeck again: it works normally. Close the window: they disappear.

## Q. Speed test, logo, live tiles, clock (1.7)
Install **both** 1.7 builds first.
- [ ] Q1. Phone → Files → **Test speed**. It runs about 20 s and shows Phone → PC and PC → phone in MB/s, and which connection count it will use. Please send me a screenshot of that card (it also shows your Wi-Fi line).
- [ ] Q2. Send the same 1 GB video as before. Compare its MB/s with the test result. Much slower than the test = the phone's storage is the limit.
- [ ] Q3. Windows: `DeskDeckCompanion.exe` shows the DeskDeck icon in Explorer, the taskbar and the tray (not the generic window icon). If Explorer still shows the old one, it's Windows' icon cache: rename the file or restart Explorer.
- [ ] Q4. Tap **Mute PC mic**: the tile switches between *Mic on* and *Mic muted*. Mute the mic another way (Teams, keyboard key, Windows sound settings): the tile follows within a second or two.
- [ ] Q5. Play something on the PC. **Play / Pause** shows *Playing* / *Paused* and its icon changes. **Next track** shows the new song name after a tap.
- [ ] Q6. A keyboard-shortcut tile shows *Sent* for a few seconds after a tap.
- [ ] Q7. Home: the sky (sun/clouds by day, moon/stars at night) sits behind the clock with no grey box. Check at night too.
- [ ] Q8. Tap the clock: nothing happens. Tap **Edit**: the clock gets a dashed outline and "Clock style"; tap it to change the style. Tap **Done**: tapping the clock does nothing again.

## P. RAM, faster transfers, rotate, smooth sliders (1.6)
Install **both** 1.6 builds first.
- [ ] P1. PC stats: the RAM card shows "X GB used", "of Y GB", "Z GB free" and a %, close to Task Manager → Memory. Tap it: the details list (available, cached, committed, processes, DDR type/speed/slots) and the top apps roughly match Task Manager.
- [ ] P2. Files: the phone shows its Wi-Fi line (Wi-Fi standard, band, link Mbps). Write it down, and the PC's link line on Send files (Ethernet or Wi-Fi + link speed).
- [ ] P3. Send one large video (1 GB or more) phone → PC. Note the speed in MB/s (and Mbps) shown while it runs and the average at the end. Compare with your 1.5 result (about 13 MB/s / 105 Mbps).
- [ ] P4. Same file PC → phone (drag onto the PC window). Note the speed.
- [ ] P5. If the speed is far below the "up to about … MB/s on this link" line: try with the phone near the router on 5 GHz and the PC on an Ethernet cable, and tell me both results.
- [ ] P6. During a big transfer tap ⏸ on the phone: both sides show Paused; ▶ continues from where it stopped. Do the same from the PC window.
- [ ] P7. Tap ✕ during a 3-file transfer: both sides show "Cancelled on … · k of 3 saved"; the finished files are kept, no half file is left in Downloads\DeskDeck (or the phone's Downloads/DeskDeck).
- [ ] P8. Windows Home → Clipboard sync switch, and tray icon → Clipboard sync: turning either off stops sync (O4/O5); the other one follows when you reopen it.
- [ ] P9. Phone top bar → rotate button: the app turns upright; Home, tiles, PC stats and Files all fit with nothing cut off. Tap again for sideways. Close and reopen the app: it remembers.
- [ ] P10. Drag the volume and brightness sliders slowly and quickly, on the phone and in the PC window: the thumb follows your finger without jumping back, and the PC ends on the value you let go at.
- [ ] P11. Play/pause from the phone: the button changes at once; the song position moves smoothly without jumping.

## F. Old hardware feel
- [ ] F1. On your oldest phone, tap tiles quickly: each press reacts at once, no stutter when the message bar appears.
- [ ] F2. Leave it on the desk for an hour on the charger: screen stays on, clock keeps the right time.

---

## What I actually tested (in the build environment, Linux cloud machine)

| Check | Result |
|---|---|
| Android release APK builds (minSdk 26, targetSdk 37, R8 minified, 2.9 MB with the clock fonts) and Android lint has no errors (warnings only) | Passed (1.9) |
| Windows companion builds as a self-contained win-x64 exe | Passed (built on Linux; **not run on Windows**) |
| 39 server tests (xUnit), including website address rules and the new action types,: pairing, wrong/expired code, auth, replay/tamper, duplicate tap ids, revoke, forget, hotkey parsing | Passed |
| Phone connection code vs. the real Windows server code (TestHost records actions instead of pressing keys): wrong code, pair, connect, hotkey/media/launch, PC drops link, PC website, mic toggle, offline taps not sent, reconnect with no replay, pause/resume, revoke, re-pair, forget | Passed |
| Phone model tests (shortcut grammar, link rules, QR payload, layout save format, old-layout migration, grid shrink keeps every shortcut, page add/rename/delete limits, PC tile edits checked like the phone editor, HKDF vector) | Passed |
| Phone code vs. real Windows server code, new in 1.2: phone sends its layout, PC edits a tile and the phone saves it keeping its own id, a Win+L edit is refused with the reason, reconnect over the USB path (localhost, as adb reverse provides) | Passed |
| Windows app new screens (Shortcuts editor dialog, Settings, Home connections card, close-to-tray) | Builds; **not run on Windows**. I couldn't reproduce the blank screen you saw, so the fixes target the likely causes (window fade, slide animation, fixed pixel positions at high display scaling, card painting); please re-check H1–H2 |
| 1.3: PC reports what's playing, volume and album art to the phone; phone's volume, brightness and seek commands reach the PC (phone code vs. real server code), plus 2 new server tests | Passed |
| 1.3: phone Home page rendered in landscape (playing, no artwork, not connected, analog clock) and the new Windows window rendered in Chrome with sample data | Looked right in the rendered previews; **not run** on a real phone or Windows |
| 1.3: Windows media session (YouTube/Spotify control), volume and brightness APIs, WebView2 window | **Untested**: needs real Windows |
| 1.4: black/yellow/green theme on both apps, rendered (phone with Paparazzi: Home playing/no artwork/not connected/analog, tiles connected/offline; Windows in Chrome with sample data) | Looked right in the rendered previews; **not run** on a real phone or Windows |
| 1.4: background connection service (foreground service, notification, Disconnect button). APK builds and lint passes; connection code unchanged and the interop test still passes | **Untested** on a real phone: needs N4–N7 |
| 1.5: PC stats (only measured while subscribed), clipboard sync (only with phones that turned it on, size limit), file upload with unsafe names cleaned and duplicate names numbered, download of offered files once only, transfers refused without the normal connection: 11 new server tests | Passed |
| 1.5: phone code vs. real server code: stats page on/off, clipboard both ways and off again, 300 MB + photo upload with matching SHA-256, PC sends two files to the phone with matching SHA-256, refused over the USB path | Passed. Upload measured 78 MB/s (0.65 Gbps) on localhost in this cloud machine, limited by its desktop Java encryption speed, not the protocol; the phone uses Android's hardware-accelerated crypto, so real speed depends on your Wi-Fi |
| 1.5: stats page, Clipboard and Files screens, Windows Send files page, rendered as previews | Looked right; **not run** on a real phone or Windows |
| 1.5: Windows stats readers (CPU times, memory, GPU performance counters, DXGI adapter names), clipboard listener, WebView2 drag and drop, window memory release | **Untested**: needs real Windows |
| 1.6: RAM details and top apps, 4-connection transfers (upload and download, files with matching contents, an empty file included), pause/resume from either side, stop from either side with "k of n saved" and the half file removed, cancel an offered file, only the same phone can join a transfer, a 1.5 phone app is told to update: 57 server tests in total | Passed |
| 1.6: phone code vs. real server code: 4-connection upload and download, pause/resume and stop from each side, a 300 MB download the PC pauses, the phone resumes and then stops, then a full run | Passed |
| 1.6: speed on this cloud machine (both ends on one computer, no Wi-Fi, phone code running on desktop Java): 1 connection about 0.7–1.0 GB/s, 4 connections about 1.6–2.1 GB/s; download about 1.2 GB/s | Passed. Shows the software is no longer the limit. It says **nothing** about your Wi-Fi |
| 1.6: real speed over Wi-Fi from a phone | **Untested**: needs P3–P5 |
| 1.6: phone previews (RAM card and details, Files with pause/stop and Wi-Fi line, portrait Home, tiles, stats and Files) and Windows window (Clipboard sync card, Files with controls) rendered | Looked right; **not run** on a real phone or Windows |
| 1.6: Windows RAM details (memory type/speed via WMI, top apps), link speed detection, tray clipboard item, brightness worker | **Untested**: needs real Windows |
| 1.6: slider smoothness and rotate button on a real touch screen | **Untested**: needs P9–P11 |
| 1.7: speed test sessions on the PC: generated data is neither saved nor listed, a long run can be stopped (2 new server tests, 59 in total) | Passed |
| 1.7: phone code vs. real server code: the speed test runs all four measurements, saves nothing on either side, adds nothing to the transfer list, and the next upload uses the connection count it picked; mic state from the PC reaches the phone | Passed. On this machine (localhost) it measured about 1.4–1.7 GB/s with 1 connection and 2.8–3.5 GB/s with 4. That only shows the test works; it says nothing about your Wi-Fi |
| 1.7: tile states (mic, play/pause, track, volume, "Sent"/"Didn't work", nothing for offline tiles) and the connection-count choice: model tests | Passed |
| 1.7: Windows icon is inside the built exe (9 sizes, checked by reading the exe's resources) and drawn on a light background without see-through holes | Passed; **not seen** in real Explorer |
| 1.7: phone previews (merged clock and sky, Edit mode clock outline, live tiles, Files with the speed card in its three states) and the Windows sidebar logo | Looked right; **not run** on a real phone or Windows |
| 1.7: real Wi-Fi speed test, Windows mic state reading (Core Audio), tray icon at 125–150% scaling | **Untested**: needs Q1–Q4 |
| USB cable on real hardware (adb reverse) | **Untested** with a real phone; the phone side of it is the localhost path tested above |
| Bluetooth (phone RFCOMM and the PC listener) | **Untested**: needs real Bluetooth hardware |
| 1.8: clock settings read back old and unknown saved names safely; LED hours (blank leading digit in 12-hour mode) and seven-segment patterns: model tests | Passed |
| 1.8: all six styles, the fonts, colours, seconds, Edit mode button, and the clock editor in landscape and portrait, rendered on a desktop with the real app code (Paparazzi) | Looked right; **not run** on a real phone |
| 1.8: memory: per-frame drawing (sky, background glow, analog second hand, LED) reuses shapes and gradients built once per size; checked by reading the code and by re-rendering every sky phase and face after the change | Looked the same as before the change; actual RAM on a phone **not measured** (no phone here): needs R11 |
| 1.8 Windows: server part of the app on Linux, phone code doing a file transfer and speed test: memory kept afterwards 109 MB (1.7) → 82 MB; .NET objects held 54 MB → 8 MB; peak 110 → 93 MB. Single-file build at start: private memory 28 MB compressed → 6 MB uncompressed | Measured here; **not measured on Windows** (needs R12–R14) |
| 1.8 Windows: 59 server tests, Windows exe builds (1.8.0, icon present, memory setting inside) | Passed; exe **not run** on Windows |
| 1.8: Flip, Fade and Slide number changes, rendered frame by frame on a desktop | Looked right (frames in `preview-1.8/`); smoothness on a real (old) phone **untested**: needs R6–R7, R10 |
| 1.9: tile swap and move rules (same page, across pages, onto an empty spot, out-of-range and same-spot do nothing, moves from the PC refused when the tile ids don't match): model tests | Passed |
| 1.9: phone code vs. real Windows server code: the PC asks the phone to swap two tiles, the phone does it, answers "ok" and saves it; a move with out-of-date tile ids is refused with the reason and nothing changes | Passed |
| 1.9: Windows Shortcuts page driven with a real mouse in Chrome with sample data and a stand-in phone (24 checks): click still opens the editor, drag shows the copy and outlines the target, the right move is sent with both tile ids, swap shows after the phone answers, hover a page name opens it, drop on a page name uses its first empty spot, full page message, Escape cancels, refused move shows the reason, no answer for 6 s asks to update the phone, updates mid-drag wait, file-drop overlay unaffected, no script errors | Passed; **not run** in the real WebView2 window on Windows |
| 1.9: phone drag rendered frame by frame with the real app code (Paparazzi): lift, target outline, edge arrow, page turn, drop spot on the next page | Looked right (`preview-1.9/`); with a real finger on a real phone **untested**: needs S2–S5 |
| Android UI tests in Robolectric for API 26 and 37 (clock, 24-hour switch, tiles, phone app opens, missing app error, offline PC tile, edit + persistence, reorder/clear, grid size and pages, empty tile opens editor, 1.6 rotate button, 1.7 clock changes only in Edit mode, 1.8 clock editor: style, font, colour, number change, seconds, sky, saved after restart, 1.9 hold-and-drag swap and a short tap still opening the editor) | **Not run**: tests are written (`android/app/src/test/.../DashboardTest.kt`), but Maven Central kept refusing a 165 MB Robolectric download here (HTTP 429). Run `./gradlew :app:testDebugUnitTest` on your machine |
| On a real phone or emulator (any Android version) | **Untested**: no emulator acceleration in this environment |
| On real Windows (SendInput, mic mute via Windows audio API, browser opening, DPAPI, tray, new dark UI, QR display) | **Untested** |
| New phone visuals (clock styles, sky, animations) on a screen | **Untested**: compiled only, no emulator or screenshot tool here |
| Responsiveness on old hardware | **Untested** |
