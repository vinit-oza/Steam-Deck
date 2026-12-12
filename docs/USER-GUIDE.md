# DeskDeck user guide

Screenshots are in the [README](../README.md#feature-tour). This guide walks through use and fixes.

## 1. First run
1. Install both apps ([README → Install](../README.md#install)).
2. Open DeskDeck on the phone. Without a PC it is a clock and phone-only tiles (open an app or a link).
3. Pair with the PC ([README → Pair](../README.md#pair-your-phone-and-pc)).

## 2. The phone's three screens
Swipe left and right. **PC stats** is on the left, **Home** in the middle (the first screen), **tile pages** to the right.
The dots under the screen show where you are.

## 3. Change the clock
Tap **Edit** → the clock gets a dashed outline and a yellow **Clock style** button → tap it. Pick a style, font, colour,
digit motion, seconds, and whether the sky and motion effects are on. Changes show at once; tap **Done**.
Turning **Motion effects** off makes every change instant (useful on a very old phone).

## 4. Make and change tiles
* Tap an empty tile (works even outside Edit mode), or tap **Edit** then a tile.
* Choose what it does, give it a name and icon, then **Save**. Use **Clear** to empty it.
* A keyboard shortcut is typed like `Ctrl+Shift+Esc`. Ctrl+Alt+Delete and Win+L are refused because Windows reserves them.
* A website tile opens the address on the PC. A phone link tile opens it on the phone.
* PC apps must be added on the PC first (**Apps → Add app…**); the phone can only start apps on that list.

## 5. Move tiles by dragging (1.9)
**Phone:** Edit → press and hold a tile until it buzzes → drag. Drop on another tile to swap, or on an empty tile to move.
Hold at the left or right screen edge to turn the page, then drop.
**Windows:** Shortcuts → drag a tile. Drop on a tile or an empty tile; hover a page name to open it, or drop on the
page name for its first empty spot. Esc cancels. Needs 1.9 on both.

## 6. Pages and grid
Edit → **Grid** (2×2, 2×3, 3×3, 3×4), **+ Page** (up to 8), **Rename**, **Delete page**, **Starter tiles**.

## 7. Files, clipboard, speed test
* **Files** (top bar) → **+** to send files to the PC. On the PC, drag files onto the window. Pause, resume or stop with the buttons.
* **Test speed** measures the network alone for about 20 seconds and picks 1 or 4 connections.
* **Clipboard** → switch on. Also switch it on in the PC's Settings or Home page.
* Files need a Wi-Fi connection (not USB or Bluetooth).

## 8. Troubleshooting
| Problem | Try |
|---|---|
| "Local network access" prompt or no connection on Android 17 | Allow *Nearby devices / local network* in the phone's app settings. |
| Can't find the PC | Same Wi-Fi? Guest networks with client isolation block it. Allow DeskDeckCompanion on **Private** networks in Windows Firewall. |
| Pill says "needs attention" | The PC revoked this phone, or local-network access is missing. Pair again. |
| Tiles say Offline | The PC isn't connected. Tap the pill → Retry now. Taps are never replayed after reconnecting. |
| A shortcut says Sent but nothing happened | Windows accepted the keys; the app in front may not use that shortcut, or it runs with higher rights than DeskDeck (Windows blocks that). |
| Windows window is blank | WebView2 is missing or old; install the Microsoft Edge WebView2 Runtime. The phone connection keeps working from the tray. |
| Slow file transfer | Check the speed test. 2.4 GHz Wi-Fi, a PC on Wi-Fi, or a slow phone disk are the usual limits. 900 Mbps needs Wi-Fi 6 at 5 GHz and a PC on gigabit Ethernet. |
| Moving a tile from the PC says the phone needs 1.9 | Update the phone app to 1.9 or newer. |
| Can't install an update | The test APK uses a debug key; uninstall the old copy first if you built your own. |

## 9. Forget and revoke
Phone: status pill → **Forget this PC**. PC: **Paired phones** → **Revoke**. Both stop the connection at once.
