# DeskDeck security design

This is the design as built. It has been tested against the real server code, but **not audited**.

Constraints: no remote shell, no privilege elevation, no login-screen control, no unauthenticated listener, no arbitrary shell commands, pairing secrets stored securely, no account or cloud for core controls. Keyboard shortcuts go to the active Windows app and respect Windows permission boundaries; DeskDeck shows when a shortcut was *sent* and never claims the target app acted.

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

* Moving tiles (1.9): the PC sends `move_tile` with both spots and tile ids over the authenticated connection. The phone refuses it if the ids no longer match, and answers with the result.
