# DeskDeck Part 1: test it yourself

Tick each line on your own phone and PC. Write down the phone model + Android version and the
Windows version you used.

## A. Phone on its own (PC companion not running)
- [ ] A1. Install `DeskDeck-part1.apk`, open DeskDeck. Big clock, date, six tiles, pill says `PC: not paired`.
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
- [ ] G1. Tap the clock → try Digital, Analog and Stacked. The choice is kept after restarting the app.
- [ ] G2. Sky: by day a glowing sun with turning rays and drifting clouds; around 5–7 am / 5–8 pm a low orange sun; at night a moon with twinkling stars. (Change the phone's time to check quickly, then set it back.)
- [ ] G3. Tiles: press bounces, the icon pops, a light sweeps across, and a green/red ring fades after the result. In Edit mode the tiles wiggle gently.
- [ ] G4. Turn *Motion effects* off: the screen becomes still (sky stays as a picture, no wiggle) and taps still work.
- [ ] G5. Windows companion: dark window with a left menu; the status dot breathes; the pairing page shows a countdown ring around the remaining time.

## F. Old hardware feel
- [ ] F1. On your oldest phone, tap tiles quickly: each press reacts at once, no stutter when the message bar appears.
- [ ] F2. Leave it on the desk for an hour on the charger: screen stays on, clock keeps the right time.

---

## What I actually tested (in the build environment, Linux cloud machine)

| Check | Result |
|---|---|
| Android release APK builds (minSdk 26, targetSdk 37, R8 minified, 2.5 MB) | Passed |
| Windows companion builds as a self-contained win-x64 exe | Passed (built on Linux; **not run on Windows**) |
| 37 server tests (xUnit), including website address rules and the new action types,: pairing, wrong/expired code, auth, replay/tamper, duplicate tap ids, revoke, forget, hotkey parsing | Passed |
| Phone connection code vs. the real Windows server code (TestHost records actions instead of pressing keys): wrong code, pair, connect, hotkey/media/launch, PC drops link, PC website, mic toggle, offline taps not sent, reconnect with no replay, pause/resume, revoke, re-pair, forget | Passed |
| Phone model tests (shortcut grammar, link rules, QR payload, layout save format, HKDF vector) | Passed |
| Android UI tests in Robolectric for API 26 and 37 (clock, 24-hour switch, tiles, phone app opens, missing app error, offline PC tile, edit + persistence, reorder/clear) | **Not run**: tests are written (`android/app/src/test/.../DashboardTest.kt`), but Maven Central kept refusing a 165 MB Robolectric download here (HTTP 429). Run `./gradlew :app:testDebugUnitTest` on your machine |
| On a real phone or emulator (any Android version) | **Untested**: no emulator acceleration in this environment |
| On real Windows (SendInput, mic mute via Windows audio API, browser opening, DPAPI, tray, new dark UI, QR display) | **Untested** |
| New phone visuals (clock styles, sky, animations) on a screen | **Untested**: compiled only, no emulator or screenshot tool here |
| Responsiveness on old hardware | **Untested** |
