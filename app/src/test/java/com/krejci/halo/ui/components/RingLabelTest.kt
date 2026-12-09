package com.krejci.halo.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class RingLabelTest {
    @Test
    fun savedNameWins() = assertEquals("Left hand", ringLabel("AA:BB:CC:DD:EE:01", "Left hand"))

    @Test
    fun addressWhenTheRingHasNoName() = assertEquals("AA:BB:CC:DD:EE:01", ringLabel("AA:BB:CC:DD:EE:01", null))

    @Test
    fun noRingWhenNoneIsSetUp() {
        assertEquals("No ring", ringLabel("", null))
        assertEquals("No ring", ringLabel("", " "))
    }
}
