# Wire protocol (call rooms)

What a client that does not run the Kotlin code (the home audio station: ESP-IDF, mbedTLS, a TLS WebSocket client,
a CBOR library) implements to join a **call room**. Monitoring rooms use the same transport with other roles and
messages; they are out of scope here. Every byte below is pinned by
`components/shared/src/commonTest/kotlin/fr/crntech/babyphone/shared/ProtocolVectorsTest.kt`, and reproduced
outside Kotlin by [`protocol-vectors.py`](protocol-vectors.py).

`PROTOCOL_VERSION` = **1**. Any change to what this page describes bumps it.

## 1. Secret and link

- The secret is 32 random bytes, written as base64url **without padding** (43 characters).
- Call link: `https://<host>/call#s=<secret>`. The secret sits in the fragment: browsers never send it to the server.
  On Android the hand-off page reopens it as `intent://<host>/call?s=<secret>#Intent;…;end`, handled on-device.
- The station gets the secret from its firmware secrets, Home Assistant from its private configuration.

## 2. Derivations

With `HMAC = HMAC-SHA256(key = secret, message = ASCII label)`:

| Value | Derivation | Form |
|---|---|---|
| room id | `HMAC(secret, "babyphone:room")` | 64 lowercase hex characters; the only thing the server sees |
| frame key | `HMAC(secret, "babyphone:aes-gcm")` | 32 raw bytes, the AES-256-GCM key |

## 3. Connection

```
wss://<host>/ws/<room id>?device=<id>&name=<name>&role=PARTICIPANT&protocol=1&version=<app version>
```

| Parameter | Rule |
|---|---|
| `device` | required, not blank, at most 64 characters: a stable id for the device (`station-<mac>`…) |
| `name` | shown to the other participants (`Maison`), at most 64 characters |
| `role` | `PARTICIPANT` |
| `protocol` | `1`; read as 0 when absent |
| `version` | optional, the firmware or app version, only shown to tell which device to update |

- Values are UTF-8, percent-encoded except `A-Z a-z 0-9 - . _ ~`; the order of parameters is free.
- A device joining with the `device` of a live session replaces it (the old socket is closed).
- The server closes with `1008` (policy) for an invalid room id or peer, or when the room already holds monitoring
  roles; with `1013` (try again later) when the room is full (8 devices).
- Keep-alive: the server pings every 5 s and closes a socket that has not answered for 15 s. Answer pings with pongs
  (most WebSocket clients do it on their own). The reverse proxy allows 1 h of silence; the pings keep it busy.
- Reconnect forever: rooms live in memory and a server restart drops every socket. Phones retry every 2 s; the
  station should retry after 2 s, then back off up to 30 s with jitter.
- Frames are at most 64 KiB. The client sends **binary** frames only; text frames come from the server.

## 4. Presence (server → client, text frame, JSON)

Sent to every device in the room each time one joins or leaves, including to the one that just joined:

```json
{"type":"presence","peers":[{"deviceId":"station","name":"Maison","role":"PARTICIPANT","protocol":1,"version":"1.0.0"}]}
```

- `peers` lists every connected device, **the receiving device included**.
- `protocol` and `version` may be absent (read as 0 and unknown). Ignore unknown keys and unknown `type` values.
- `protocol` lower than yours: that device must be updated; higher: you must be.

## 5. Peer frames (client ↔ client, binary frame)

```
nonce (12 bytes, random per frame) || AES-256-GCM ciphertext || tag (16 bytes)
```

- No associated data. The nonce must never repeat for a key: take it from the hardware RNG.
- The server relays the frame, unchanged, to **every other participant** of the room; it never echoes it.
- Drop silently any frame that is shorter than 28 bytes, fails authentication or does not decode.

## 6. Envelope (the plaintext, CBOR)

A map with text keys:

| Key | Type | Meaning |
|---|---|---|
| `from` | text | `device` of the sender |
| `to` | text, optional | absent: for everyone; present: ignore the frame unless it is your `device`. Calls never set it |
| `message` | array of 2 | `[type (text), fields (map)]` |

Encoding rules (kotlinx-serialization CBOR):

- The Kotlin apps write **indefinite-length** maps (`0xbf … 0xff`) and arrays (`0x9f … 0xff`). Decoders must accept
  them; a station may write ordinary definite-length containers, which the apps accept.
- Map keys may come in any order; ignore unknown keys.
- A **byte array is not a CBOR byte string**: it is an array of **signed** integers, one per byte (`b - 256` for
  bytes ≥ `0x80`): `0x00 → 00`, `0x01 → 01`, `0xff → 20` (-1), `0x80 → 38 7f` (-128), `0x7f → 18 7f`, `0x18 → 18 18`.
- An unknown `type` makes the whole frame undecodable for the apps; the station should ignore such frames too.

## 7. Messages used in a call

| `type` | Fields | Meaning |
|---|---|---|
| `audio` | `pcm`: byte array | 20 ms of 16 kHz mono PCM, signed 16-bit little-endian: 320 samples, 640 bytes |
| `leaving` | none (empty map) | the sender hangs up on purpose, right before closing its socket |

The other message types (`status`, `intercom`, `threshold`, `force`) belong to monitoring and never appear in a
call: ignore them. A frame of 640 PCM bytes takes 1 to 1.3 KB on the wire (400 to 500 kbit/s per speaking
participant); Opus and byte strings will come together, with a protocol bump.

## 8. Behaviour of a participant

- **A call is running** while the presence holds at least one other `PARTICIPANT`.
- **The station** stays connected and sends nothing while alone. Once another participant is present it plays its
  chime, lights its LED and starts sending audio; it plays the closing chime when the call ends.
- **End of a call**: drop a participant at once when it sends `leaving`. A participant that leaves the presence
  without `leaving` may only be switching networks: keep the call 5 s before ending it.
- **Mixing**: audio comes from several senders (`from`). Keep one small jitter buffer per sender (60 to 100 ms),
  sum the samples and clamp to 16 bits.
- **Station half-duplex** (first version): no microphone audio is sent while the speaker plays, plus 300 ms.
- **Muted** means sending no audio. **Speaking** is shown for a participant whose audio arrived in the last 300 ms.
  There is no status message.

## 9. Test vectors

Fictitious secret `000102…1f` (bytes 0 to 31), nonce `000102…0b` (bytes 0 to 11), PCM bytes `00 01 ff 80 7f 18`.

| Vector | Hex |
|---|---|
| room id | `c50366259f86b8c66233e620bb50f4547132c0ce3e2b8267e741d7fd4a7cb450` |
| frame key | `35de54a3ee7fcb5bbf44cdf5df79349ba40e059cc0a1b7aa787bec8d2e0db183` |
| `audio` from `station`, as the apps write it | `bf6466726f6d6773746174696f6e676d6573736167659f65617564696fbf6370636d9f000120387f187f1818ffffffff` |
| `leaving` from `phone`, as the apps write it | `bf6466726f6d6570686f6e65676d6573736167659f676c656176696e67bfffffff` |
| `audio` from `station`, definite-length | `a26466726f6d6773746174696f6e676d6573736167658265617564696fa16370636d86000120387f187f1818` |
| sealed frame of the definite-length `audio` | `000102030405060708090a0b55e6b4399c1a21a9bc03c87928b9ecfea85c1ac95f697fd85bcb3052876f15612e6b605287680fedd2e6c052067435449f4128d264e16784e530e69a` |
| sealed frame of the `leaving` above | `000102030405060708090a0b48e6b4399c1a23aaa00dd27520baeee0be4e0ecda76b91d85bc83d558f7189eeb254006513b69ea0d4dca109e3a0dcf3df` |

Socket URL for host `babyphone.example.com` and peer `station` / `Maison` / version `1.0.0`:

```
wss://babyphone.example.com/ws/c50366259f86b8c66233e620bb50f4547132c0ce3e2b8267e741d7fd4a7cb450?device=station&name=Maison&role=PARTICIPANT&protocol=1&version=1.0.0
```
