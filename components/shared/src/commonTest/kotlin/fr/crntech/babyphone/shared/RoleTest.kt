package fr.crntech.babyphone.shared

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoleTest {
    @Test
    fun `call participants only reach each other`() {
        assertEquals(setOf(Role.PARTICIPANT), Role.PARTICIPANT.audience)
        assertTrue(Role.entries.filter { it != Role.PARTICIPANT }.none { Role.PARTICIPANT in it.audience })
    }
}
