# Backlog

## Calls (home station ↔ phones)

Decisions: [architecture.md § Calls](architecture.md#calls-home-station--phones). Wire format: [protocol.md](protocol.md).
One PR each, in this order: the first one unblocks the station firmware.

| # | PR | Content | State |
|---|---|---|---|
| 1 | `feat: call rooms for the home station, with a frozen wire specification` | `Role.PARTICIPANT` (audience: the other participants); the server refuses to mix call and monitoring roles in a room; `CallLink` (`/call#s=…`); `/call` serves the hand-off page on every device (Android → `intent://…/call?s=…`, elsewhere "calls are joined from the Android app", never `/web/`); `protocol.md` and `ProtocolVectorsTest` (key derivation, CBOR envelopes as the apps write them, a definite-length station frame, sealed frames with a fixed nonce, presence, socket URL), the same vectors computed outside Kotlin by `protocol-vectors.py`; these decisions | in review |
| 2 | `feat(android): join a call from its link` | intent filter on `/call`; `CallLink.parse` in `MainActivity` → `CallSession` (client `commonMain`: role `PARTICIPANT`, device name, per-sender jitter buffer and mix, mute, `Leaving` on hang-up, 5 s grace); hidden call screen (participants from the presence, speaking dots, mute, hang up, earpiece / loudspeaker); foreground service (microphone + media playback) with an "Appel en cours" notification and a Raccrocher action; `VOICE_COMMUNICATION` + `MODE_IN_COMMUNICATION` + `AcousticEchoCanceler` / `NoiseSuppressor`; a link opened during monitoring asks before stopping it | to do |
| 3 | `feat(web): join a call from a computer` | optional: `/call` on desktop opens a call screen of the web client instead of the notice | later |
| 4 | `feat!: opus audio` | Opus (`MediaCodec` on Android, WebCodecs in browsers, libopus on the station) and byte-string audio, monitoring and calls alike; `PROTOCOL_VERSION` 2 | later |

Outside this repository, for the record:

- **Station** (A1S firmware repository): ESPHome component, client of the call room (protocol.md), connected for good;
  chime and LED at start and end; half-duplex (microphone muted while the speaker plays + 300 ms), ESP-SR echo
  cancellation later; exposes the call state and the participants to HA; its "call" button is an HA event.
- **Home Assistant** (home-assistant repository): an automation (station button → notification to the phones with a
  `clickAction` to the "Appel" view); that view with a "Rejoindre" button (the `/call#s=…` link) in a conditional card
  shown while a call is running. The secret stays in the private HA configuration and the firmware secrets.
