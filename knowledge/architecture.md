# Architecture & decisions

## Flow

```
 Emitter (baby room)                     Server (Ktor)                     Receivers (parents)
 mic → dBFS → SoundGate ──E2E frame──▶  /ws/{roomId}  relay by role ──▶  speaker + level meter
      ▲                                  (memory only)                        │
      └──────── talk-back audio, SetThreshold, ForceListen ◀──────────────────┘
```

## Modules

```
shared (KMP: jvm, wasmJs) ◀── server (JVM)
   ▲
client (KMP: android, wasmJs)   commonMain only: no expect/actual
   ▲
android (app shell)             implements client.platform.* (mic, speaker, battery, alarm, storage, UI hooks)
web (Wasm shell)                same contracts with Web Audio, localStorage, Wake Lock, webcam scanner
```
Everything a device does (sessions, transport, settings, screens) lives once in `client`.
A platform only provides a `Platform` (hardware + storage + HTTP client), a `PlatformUi`
(scanner, permissions, night screen) and a `MonitorController` (foreground service on Android).

Crypto goes through `cryptography-kotlin` (JDK provider on JVM/Android, Web Crypto in browsers),
hence the suspending `PeerCodec` / `PairingSecret.roomId()`. The frame format is unchanged
(`nonce(12) || ciphertext+tag`) and a reference vector pins the room id derivation.

## Web client (PC)
- Served by the relay under `/web/` (bundle embedded in the jar, gzip, content-hashed `.wasm` cached for a year).
- A full device: emitter or receiver. Mic through an AudioWorklet resampling to 16 kHz (`pcm-capture.js`),
  playback by scheduling AudioBuffers (latency capped at 0.5 s), alarm = beeps + system notification.
- Scans with `BarcodeDetector` when the browser has it, else jsQR on webcam frames.
- Limits: the tab must stay open; a screen Wake Lock keeps the computer awake.
- Routing by device (`User-Agent`, `Sec-CH-UA-Mobile`, `Sec-Fetch-Mode`):
  - `/pair` on desktop → 302 `/web/` (the `#s=` fragment survives redirects, so the PC pairs itself);
  - `/pair` on Android → `intent://…/pair?s=…` opening the app, else `PLAY_STORE_URL` or an install notice;
  - `/pair` on iOS → message; `/web` on mobile → back to `/pair`.

## Pairing & security
- QR = `https://<host>/pair#s=<32-byte secret>`. The secret sits in the URL **fragment**:
  a browser opening the link never sends it to the server.
- `roomId = HMAC(secret, "room")` is all the server sees. `key = HMAC(secret, "aes-gcm")`.
- Every peer message is CBOR + AES-256-GCM with a random nonce. The server relays opaque bytes;
  it cannot listen, and it cannot forge messages (GCM tag).
- Presence (who is connected, which role, protocol and app version) is the only plaintext the server produces.
- `PROTOCOL_VERSION` is bumped whenever devices of different versions can no longer understand each other.
  Each device compares it with the presence: an older peer (or one announcing nothing, up to 1.0.0) is asked
  to update, a newer one means this device must be. Older apps ignore the extra presence fields.
- Anyone can re-scan the QR to add a receiver. "Réinitialiser l'appairage" rotates the secret.

## Routing (server)
- `EMITTER → RECEIVER`, `RECEIVER → EMITTER`, `IDLE → nobody`, `PARTICIPANT → PARTICIPANT` (`Role.audience`).
- A room is either a monitoring room or a call room: the server refuses a `PARTICIPANT` in a room holding
  other roles, and the other roles in a room holding participants (close `1008`).
- Each member has a 64-frame outbox dropping the oldest frames: a slow phone never delays the others.

## Audio
- 16 kHz mono PCM16, 20 ms frames (~256 kbit/s while transmitting, nothing when quiet).
- `SoundGate`: 2 s pre-roll (the start of a cry is not lost) + 5 s hangover.
- Trigger: `NoiseFloor` + margin (20 dB by default). A phone hears a voice at 1 m around -55 dBFS, a computer
  around -30: an absolute threshold could not suit both. The floor is the median of each second, falls at once
  and rises 1 dB per minute so a long cry never becomes the background. Parents drag an absolute handle; the
  child turns it into a margin (`SetThreshold` and the status stay absolute).
- `AutoGain` on the sent stream only (detection and meters keep the raw level): up to +40 dB, reduced at once on
  a louder frame so nothing clips, recovering ~12 dB/s.
- Status every 250 ms (peak level, threshold, battery, do-not-disturb), even when quiet → heartbeat.
- CBOR decoding ignores unknown fields, so newer apps can add status fields without breaking older ones.
- **Hold to listen**: the receiver sends `ForceListen` every 500 ms while pressed;
  the emitter opens the gate for 1.5 s after each one, so a lost finger/connection closes it.
- **Talk-back**: toggle, whole screen turns red, auto-off after 60 s.
  Half-duplex on the emitter: while parent audio plays (+300 ms) it does not transmit, to avoid echo.

## Reliability
- Receiver alarm (looping alarm sound + vibration + notification) when no emitter status for 10 s,
  armed once the emitter has been heard at least once.
- Foreground service (microphone / mediaPlayback) + partial wake lock + low-latency Wi-Fi lock.
- Transport reconnects forever (2 s delay), WebSocket ping every 5 s.

## Sound safety
- **Emitter**: turns do-not-disturb on when monitoring starts and restores it on stop, with an in-app switch.
  Android needs the one-time "Do Not Disturb access" (the switch opens that system screen). The app uses the
  `ALARMS` filter: `NONE` (total silence) would also mute the parents talking back. The state travels in
  `EmitterStatus.quiet` and the receiver warns when the baby's phone is not silenced.
- **Receiver**: watches media + alarm volumes (baby audio, lost-link alert), total-silence DND and disabled
  notifications; raises volumes at start and offers "Monter le volume" / "Tester le son".
- **Browsers** cannot read the system volume nor touch DND: only "audio blocked until a click" and
  "notifications denied" are detected, plus a test chime.

## Calls (home station ↔ phones)

A voice call between the home audio station (ESP32-A1S on ESPHome, in Home Assistant) and the family's phones,
for instance to talk to a child home alone without a phone. A call is not monitoring: no threshold, no emitter,
no receiver, only **participants** who all hear each other. The wire format a non-Kotlin client implements is
[`protocol.md`](protocol.md); the delivery plan is in [`backlog.md`](backlog.md).

```
 Station button ─▶ HA event ─▶ push to phones ─▶ HA "Call" view ─▶ "Rejoindre" = https://<host>/call#s=<secret>
                                                                         │ intent://…/call?s=… (on-device)
 Station (C++ client, always connected)  ◀── /ws/{roomId} ──▶  phones (role PARTICIPANT, full duplex)
```

Decisions:
- **DÉCIDÉ** Same relay, same security (`roomId`/key derived from a 32-byte secret, CBOR + AES-256-GCM, plaintext
  presence), but a **separate call room**. The baby/parents rooms get no "station" role.
- **DÉCIDÉ** A role `PARTICIPANT` whose audience is the other participants, rather than a room type: routing stays
  one rule (`Role.audience`). The server refuses to mix participants with monitoring roles in one room.
- **DÉCIDÉ** Nothing to do at home: the station stays connected to its call room for good, silent while alone.
  The call starts when a phone joins and ends when the last phone leaves (`Leaving`, or 5 s after it disappears
  from the presence, so a network switch does not hang up). Chime and LED at start and end, for privacy.
- **DÉCIDÉ** Several phones can share a call; a phone joins a running call through the same link, notified or not.
- **DÉCIDÉ** Hidden in the app: no "Call" mode in the interface. A call is only entered through a `/call#s=…` link,
  which Home Assistant hands out. The app stores nothing about calls: the link is the identifier.
- **DÉCIDÉ** Home Assistant is the control surface. The station button is an HA event; HA notifies the phones with a
  `clickAction` to an HA dashboard view holding the "Rejoindre" button. **The secret never travels in a push
  notification** (FCM would see the fragment). It lives in the private HA configuration and the firmware secrets,
  never in a public repository.
- **DÉCIDÉ** `PROTOCOL_VERSION` stays at 1: monitoring messages do not change and older apps never meet a participant
  (they cannot join a call room). An app that does see an unknown role drops that presence update instead of crashing.
- **DÉCIDÉ** Uncompressed PCM at first (same `Audio` message as monitoring), for the station's sake. Opus comes later,
  with byte strings for audio, as one `PROTOCOL_VERSION` bump.
- **DÉCIDÉ** No web client for calls for now: `/call` on a computer or an iPhone says calls are joined from the
  Android app, and never redirects to `/web/` (which would take the call secret for a pairing).
- **DÉCIDÉ** No participant status message: a muted phone sends no audio, and "speaking" is derived from the audio
  frames received from each participant.
- **DÉCIDÉ** Android: microphone + media playback foreground service (as monitoring), not `phoneCall`, which would
  require a Telecom `ConnectionService`. Voice path: `VOICE_COMMUNICATION` source, `MODE_IN_COMMUNICATION`,
  `AcousticEchoCanceler`/`NoiseSuppressor` when available, earpiece or loudspeaker.
- The station is half-duplex at first (microphone muted while its speaker plays, plus 300 ms), echo cancellation
  (ESP-SR) later.

## Extension points / roadmap
- `net/Transport` is the seam for a **LAN mode** (NSD discovery, emitter hosts a local WebSocket):
  `PeerLink`, sessions and UI stay unchanged. Pick the transport in `AppContainer.peerLink`.
- Opus via `MediaCodec` (API 29+) would cut bandwidth ~10×; plug it between `Microphone` and `PeerMessage.Audio`.
  Bundled with byte-string audio and a `PROTOCOL_VERSION` bump, for monitoring and calls alike.
- Acoustic echo cancellation for full-duplex talk-back.
- Cry detection (TFLite YAMNet) as an alternative trigger to the dB threshold.
- Push (FCM) wake-up of receivers when the app is killed.
