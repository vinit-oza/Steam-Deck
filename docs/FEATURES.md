# DeskDeck features in detail

Legend: ✅ tested here (code level) · 🟡 rendered/built here, **not run on real hardware** · ⛔ untested.

## Phone app
| Area | Feature | Status |
|---|---|---|
| Clock | 6 styles, 6 fonts, 3 colours, 3 digit motions, seconds, sky scene, burn-in drift, follows 12/24 h | 🟡 |
| Clock | Per-frame work reuses shapes (memory friendly) | 🟡 |
| Home | Media controller: track, art, progress, play/pause/next/previous, seek; volume and brightness sliders | ✅ protocol, 🟡 UI |
| Tiles | 2×2 to 3×4 grid, up to 8 pages, 7 action types, live state labels, offline dimming | ✅ model, 🟡 UI |
| Editing | Edit actions, icon, name; grid; pages; starter tiles; shrinking never deletes tiles | ✅ model |
| Drag | Hold and drag to swap or move, across pages via screen edges (1.9) | ✅ model, 🟡 UI, ⛔ real finger |
| Stats | CPU, RAM (+details, top apps), GPU, disks, network, up time | ✅ protocol, 🟡 UI |
| Files | Up to 4 encrypted connections, pause/resume/stop, speed test, share menu "Send to PC" | ✅ protocol, ⛔ real Wi-Fi |
| Clipboard | Optional text sync, private text never sent | ✅ protocol |
| Layout | Landscape/portrait button | 🟡 |
| Background | Foreground service keeps the connection | ⛔ |
| Links | Wi-Fi ✅, USB (adb reverse) ⛔, Bluetooth RFCOMM ⛔ | |

## Windows companion
| Area | Feature | Status |
|---|---|---|
| Actions | Hotkeys (SendInput), media keys, start allowed apps, open websites, mic mute | ⛔ needs Windows |
| Window | Home, Shortcuts (edit and drag), Send files, Pair, Paired phones, Apps, Settings | 🟡 rendered in Chrome |
| Tray | Closing keeps running; Exit; start with Windows; clipboard toggle | ⛔ |
| Media | Reads the Windows media session, volume, brightness, mic state | ⛔ |
| Pairing | QR + one-time code, expires in 3 minutes, throttled | ✅ |
| Storage | Pairing keys with DPAPI | ⛔ |
| Memory | Uncompressed single exe, buffers freed after transfers, polling only when needed | measured on Linux; ⛔ Windows |

## Protocol (short)
Pairing: P-256 ECDH + one-time code proof. Connection: fresh ECDH, mutual HMAC proof of the pairing key, AES-256-GCM
records with per-direction counters. Messages include `tap` (unique id), `layout`, `set_tile` / `set_tile_result`,
`move_tile` (1.9), media, stats, clipboard and file-transfer lanes.

## Limits
Up to 8 pages; 48 KB clipboard text; no temperatures in stats (Windows needs admin or drivers); phone-app tiles can only be
chosen on the phone; shortcuts show *Sent*, not *done*.

Version history: [RELEASE-NOTES.md](RELEASE-NOTES.md).
