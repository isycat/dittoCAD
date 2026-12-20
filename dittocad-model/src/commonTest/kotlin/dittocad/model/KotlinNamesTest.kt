package dittocad.model

import dittocad.model.document.kotlinValueName
import kotlin.test.Test
import kotlin.test.assertEquals

/** Regression case 604: a name made a script's value follows Kotlin's naming, "through hole" as `throughHole`. */
class KotlinNamesTest {
    @Test
    fun namesBecomeLowerCamelCaseValues() {
        val made = listOf(
            "through hole", "plate", "Fillet 2", "STEP part", "M6 bolt-hole", "  spaced   out  ", "2 holes", "class", "%%", "iPhone case",
        ).map(::kotlinValueName)
        assertEquals(
            listOf(
                "throughHole", "plate", "fillet2", "stepPart", "m6BoltHole",
                "spacedOut", "volume2Holes", "classVolume", "volume", "iPhoneCase",
            ),
            made,
        )
    }
}
