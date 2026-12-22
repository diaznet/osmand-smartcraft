package com.diaznet.osmandsmartcraft

import org.junit.Assert.*
import org.junit.Test

class OsmAndBridgeFormattingTest {

    @Test
    fun `derived title gets est suffix`() {
        assertEquals("Range (est.)", OsmAndBridge.menuTitle("Range", true))
    }

    @Test
    fun `non-derived title is unchanged`() {
        assertEquals("RPM", OsmAndBridge.menuTitle("RPM", false))
    }

    @Test
    fun `derived value gets tilde prefix`() {
        assertEquals("·12.3", OsmAndBridge.displayText("12.3", true))
    }

    @Test
    fun `non-derived value is unchanged`() {
        assertEquals("3200", OsmAndBridge.displayText("3200", false))
    }

    @Test
    fun `placeholder is never prefixed`() {
        assertEquals("--", OsmAndBridge.displayText("--", true))
        assertEquals("--", OsmAndBridge.displayText("--", false))
    }

    @Test
    fun `empty or blank text is not prefixed`() {
        assertEquals("", OsmAndBridge.displayText("", true))
        assertEquals("  ", OsmAndBridge.displayText("  ", true))
        assertEquals("", OsmAndBridge.displayText("", false))
    }
}
