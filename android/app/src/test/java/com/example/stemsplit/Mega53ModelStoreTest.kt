package com.example.stemsplit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Mega53ModelStoreTest {
    @Test
    fun catalogContainsFiftyThreeOrderedOutputs() {
        assertEquals(53, Mega53ModelStore.OUTPUT_NAMES.size)
        assertEquals(0, Mega53ModelStore.outputIndex("accordion"))
        assertTrue(
            Mega53ModelStore.outputIndex("saxophone") <
                Mega53ModelStore.outputIndex("sitar")
        )
    }

    @Test
    fun defaultSelectionContainsTwelveInstrumentOnlyOutputs() {
        val indices = Mega53ModelStore.selectedOutputIndices()
        assertEquals(12, indices.size)
        assertEquals(12, Mega53ModelStore.DEFAULT_INSTRUMENTS.distinct().size)
        assertFalse(
            Mega53ModelStore.DEFAULT_INSTRUMENTS.any {
                it in setOf("back-vocal", "lead-vocal", "vocal")
            }
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun vocalOutputCannotBeSelected() {
        Mega53ModelStore.selectedOutputIndices(listOf("vocal"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateOutputsAreRejected() {
        Mega53ModelStore.selectedOutputIndices(listOf("kick", "kick"))
    }
}
