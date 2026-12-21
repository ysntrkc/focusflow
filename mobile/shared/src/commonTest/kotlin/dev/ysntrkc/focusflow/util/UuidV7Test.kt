package dev.ysntrkc.focusflow.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UuidV7Test {
    @Test
    fun should_produce_version_7_ids_with_the_rfc_variant() {
        val id = UuidV7 { 0x0190_0000_0000L }.next()
        assertTrue(Regex("^[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(id), id)
        assertTrue(id.startsWith("01900000-0000-7"), id)
    }

    @Test
    fun should_sort_in_creation_order_when_made_in_the_same_millisecond() {
        val generator = UuidV7 { 1_766_000_000_000L }
        val ids = List(5_000) { generator.next() }
        assertEquals(ids.sorted(), ids)
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun should_not_go_backwards_when_the_clock_does() {
        var now = 1_766_000_000_000L
        val generator = UuidV7 { now }
        val first = generator.next()
        now -= 10_000
        val second = generator.next()
        assertTrue(second > first)
    }
}
