package fr.crntech.babyphone.shared

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Frozen wire format, computed outside Kotlin by knowledge/protocol-vectors.py and quoted in knowledge/protocol.md.
 * Devices that do not run this code (the home audio station) are built against these bytes: never update one
 * without bumping [PROTOCOL_VERSION].
 */
class ProtocolVectorsTest {
    private val secret = PairingSecret(ByteArray(PairingSecret.SIZE) { it.toByte() })
    private val pcm = "0001ff807f18".hexToByteArray()

    @Test
    fun `key derivation`() = runTest {
        assertEquals("c50366259f86b8c66233e620bb50f4547132c0ce3e2b8267e741d7fd4a7cb450", secret.roomId())
        assertEquals("35de54a3ee7fcb5bbf44cdf5df79349ba40e059cc0a1b7aa787bec8d2e0db183", secret.encryptionKey().toHexString())
    }

    @Test
    fun `envelopes are encoded as the specification says`() {
        assertEquals(
            "bf6466726f6d6773746174696f6e676d6573736167659f65617564696fbf6370636d9f000120387f187f1818ffffffff",
            PeerCodec.serialize(Envelope("station", message = PeerMessage.Audio(pcm))).toHexString(),
        )
        assertEquals(
            "bf6466726f6d6570686f6e65676d6573736167659f676c656176696e67bfffffff",
            PeerCodec.serialize(Envelope("phone", message = PeerMessage.Leaving)).toHexString(),
        )
    }

    @Test
    fun `a station frame with definite-length CBOR is understood`() = runTest {
        val frame = "000102030405060708090a0b55e6b4399c1a21a9bc03c87928b9ecfea85c1ac95f697fd85bcb3052876f15612e6b605287680fedd2e6c052067435449f4128d264e16784e530e69a"
        val envelope = PeerCodec.create(secret).decode(frame.hexToByteArray())
        assertEquals("station", envelope?.from)
        assertContentEquals(pcm, assertIs<PeerMessage.Audio>(envelope?.message).pcm)
    }

    @Test
    fun `a sealed leaving frame is understood`() = runTest {
        val frame = "000102030405060708090a0b48e6b4399c1a23aaa00dd27520baeee0be4e0ecda76b91d85bc83d558f7189eeb254006513b69ea0d4dca109e3a0dcf3df"
        assertEquals(Envelope("phone", message = PeerMessage.Leaving), PeerCodec.create(secret).decode(frame.hexToByteArray()))
    }

    @Test
    fun `presence and socket url`() {
        val station = Peer("station", "Maison", Role.PARTICIPANT, 1, "1.0.0")
        assertEquals(
            """{"type":"presence","peers":[{"deviceId":"station","name":"Maison","role":"PARTICIPANT","protocol":1,"version":"1.0.0"}]}""",
            Wire.encode(ServerEvent.Presence(listOf(station))),
        )
        assertEquals(
            "wss://babyphone.example.com/ws/c50366259f86b8c66233e620bb50f4547132c0ce3e2b8267e741d7fd4a7cb450" +
                "?device=station&name=Maison&role=PARTICIPANT&protocol=1&version=1.0.0",
            Endpoints.roomSocket("https://babyphone.example.com", "c50366259f86b8c66233e620bb50f4547132c0ce3e2b8267e741d7fd4a7cb450", station),
        )
    }
}
