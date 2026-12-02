package fr.crntech.babyphone.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CompatibilityTest {
    private fun peer(protocol: Int) = Peer("id", "name", Role.RECEIVER, protocol)

    @Test
    fun `same protocol understands each other`() = assertNull(peer(PROTOCOL_VERSION).outdated)

    @Test
    fun `older or unversioned peers must be updated`() {
        assertEquals(Outdated.PEER, peer(PROTOCOL_VERSION - 1).outdated)
        assertEquals(Outdated.PEER, Peer("id", "name", Role.EMITTER).outdated)
    }

    @Test
    fun `a newer peer means this device must be updated`() = assertEquals(Outdated.SELF, peer(PROTOCOL_VERSION + 1).outdated)

    /** What an app sees when a newer one announces a role it does not know: no crash, the presence is skipped. */
    @Test
    fun `presence with an unknown role is ignored`() =
        assertNull(Wire.decode("""{"type":"presence","peers":[{"deviceId":"x","name":"x","role":"FUTURE"}]}"""))
}
