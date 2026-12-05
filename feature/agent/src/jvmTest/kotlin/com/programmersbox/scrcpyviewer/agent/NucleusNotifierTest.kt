package com.programmersbox.scrcpyviewer.agent

import dev.nucleusframework.notification.ActionOption
import dev.nucleusframework.notification.CategoryOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NucleusNotifierTest {
    private val a = listOf("Show window", "Take back")
    private val b = listOf("Don't allow", "Allow")

    @Test
    fun ledgerRestoresOnlyForANewSetInFirstSendOrder() {
        val restores = mutableListOf<List<List<String>>>()
        val ledger = ButtonSetLedger { restores += it }
        ledger.send(a) {}
        ledger.send(a) {}
        ledger.send(emptyList()) {}
        ledger.send(b) {}
        ledger.send(a) {}
        assertEquals(listOf(listOf(a), listOf(a, b)), restores)
    }

    @Test
    fun ledgerRecordsNothingWhenSendThrows() {
        val restores = mutableListOf<List<List<String>>>()
        val ledger = ButtonSetLedger { restores += it }
        assertFailsWith<IllegalStateException> { ledger.send(a) { error("boom") } }
        assertEquals(emptyList(), restores)
        ledger.send(b) {}
        assertEquals(listOf(listOf(b)), restores)
    }

    @Test
    fun everyButtonSetKeepsItsActions() {
        val categories = macCategories(listOf(listOf("Show window", "Take back"), listOf("Don't allow", "Allow"))).toList()
        assertEquals(listOf("ncm_0", "ncm_1"), categories.map { it.identifier })
        assertEquals(listOf(listOf("Show window", "Take back"), listOf("Don't allow", "Allow")), categories.map { c -> c.actions.map { it.title } })
        assertEquals(listOf(listOf("btn_0", "btn_1"), listOf("btn_0", "btn_1")), categories.map { c -> c.actions.map { it.identifier } })
        categories.forEach { c ->
            assertEquals(setOf(CategoryOption.CUSTOM_DISMISS_ACTION), c.options)
            c.actions.forEach { assertEquals(setOf(ActionOption.FOREGROUND), it.options) }
        }
    }
}
