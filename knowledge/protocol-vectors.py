#!/usr/bin/env python3
"""Reference implementation of the wire format, independent of Kotlin: prints the vectors pinned in
components/shared/src/commonTest/.../ProtocolVectorsTest.kt and quoted in protocol.md.

    python3 -m venv .venv && .venv/bin/pip install cryptography cbor2 && .venv/bin/python knowledge/protocol-vectors.py
"""
import hashlib
import hmac

import cbor2
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

SECRET = bytes(range(32))
NONCE = bytes(range(12))
PCM = bytes([0x00, 0x01, 0xFF, 0x80, 0x7F, 0x18])


def derive(label: str) -> bytes:
    return hmac.new(SECRET, f"babyphone:{label}".encode(), hashlib.sha256).digest()


def signed(data: bytes) -> list[int]:
    """A ByteArray is a CBOR array of signed integers (-128..127), not a byte string."""
    return [b - 256 if b > 127 else b for b in data]


# What the Kotlin apps send: indefinite-length maps (0xbf) and arrays (0x9f), each closed by 0xff.
def text(value: str) -> bytes:
    return cbor2.dumps(value)


def indefinite_map(*pairs: tuple[str, bytes]) -> bytes:
    return b"\xbf" + b"".join(text(k) + v for k, v in pairs) + b"\xff"


def indefinite_array(*items: bytes) -> bytes:
    return b"\x9f" + b"".join(items) + b"\xff"


def kotlin_envelope(sender: str, message_type: str, *fields: tuple[str, bytes]) -> bytes:
    return indefinite_map(("from", text(sender)), ("message", indefinite_array(text(message_type), indefinite_map(*fields))))


def seal(plaintext: bytes) -> bytes:
    return NONCE + AESGCM(derive("aes-gcm")).encrypt(NONCE, plaintext, None)


kotlin_audio = kotlin_envelope("station", "audio", ("pcm", indefinite_array(*(cbor2.dumps(b) for b in signed(PCM)))))
kotlin_leaving = kotlin_envelope("phone", "leaving")
# What a station may send instead: ordinary definite-length containers, as most CBOR libraries write them.
station_audio = cbor2.dumps({"from": "station", "message": ["audio", {"pcm": signed(PCM)}]})

for name, value in {
    "room id": derive("room"),
    "aes key": derive("aes-gcm"),
    "audio envelope (kotlin)": kotlin_audio,
    "leaving envelope (kotlin)": kotlin_leaving,
    "audio envelope (station)": station_audio,
    "audio frame (station)": seal(station_audio),
    "leaving frame (kotlin)": seal(kotlin_leaving),
}.items():
    print(f"{name:26} {value.hex()}")
