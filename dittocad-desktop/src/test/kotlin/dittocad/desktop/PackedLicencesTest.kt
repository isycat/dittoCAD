package dittocad.desktop

import dittocad.ui.licencesIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** About's licences are those of what the app is packed with. The build itself fails where a library has none. */
class PackedLicencesTest {
    private val licences = licencesIn(packedLicences())

    @Test
    fun `each has a name of its own and a text`() {
        assertEquals(licences.size, licences.distinctBy { it.name }.size)
        assertEquals(emptyList(), licences.filter { it.name.isBlank() || it.text.lines().size < 5 }.map { it.name })
    }

    @Test
    fun `the libraries, the fonts, the Java runtime and the Rust libraries are all there`() {
        for (made in listOf("Skiko", "LWJGL", "JetBrains Mono", "Java runtime", "wgpu, with", "kool", "kotl", "compose-lib")) {
            assertTrue(licences.any { it.name.startsWith(made) }, "no $made among ${licences.map { it.name }}")
        }
    }
}
