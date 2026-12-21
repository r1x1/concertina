package io.github.r1x1.concertina

import org.junit.Assert.assertEquals
import org.junit.Test

class AppBuildInfoTest {
    @Test fun bothChannelsIdentifyTheReleaseInTheVersion() {
        for ((type, channel) in listOf("release" to "development", "stable" to "stable")) {
            val info = AppBuildInfo("2026.12.21-$channel", 12, type, "1234567890", false)
            assertEquals("Concertina 2026.12.21-$channel (build 12)\nRevision 1234567890", info.description)
        }
    }

    @Test fun debugBuildsKeepTheirBuildTypeAndLocalChanges() {
        val info = AppBuildInfo("2026.12.21", 12, "debug", "1234567890", true)
        assertEquals("Concertina 2026.12.21 (build 12)\ndebug · 1234567890 (local changes)", info.description)
    }
}
