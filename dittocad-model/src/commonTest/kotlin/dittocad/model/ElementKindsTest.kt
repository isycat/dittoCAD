package dittocad.model

import dittocad.model.document.FeatureDefinition
import kotlinx.serialization.ExperimentalSerializationApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §0, Object model: the elements list holds stuff, not operations, and the set of element kinds is
 * closed. A kind added without being listed there, with the reason it is a thing a person would point at, fails here.
 */
class ElementKindsTest {
    @OptIn(ExperimentalSerializationApi::class)
    private val kinds: Set<String> = FeatureDefinition.serializer().descriptor.getElementDescriptor(1).let { subclasses ->
        (0 until subclasses.elementsCount).map(subclasses::getElementName).toSet()
    }

    @Test
    fun everyElementKindIsListedAsStuffWithItsReason() {
        val unlisted = kinds - STUFF.keys - NOT_KINDS
        assertTrue(
            unlisted.isEmpty(),
            "element kinds $unlisted are not in docs/ux-standards.md §0 Element kinds: is each a thing a person would " +
                "point at, or an operation that should change parameters of existing elements instead?",
        )
    }

    @Test
    fun yesterdaysKindsAreAllStillThere() {
        assertEquals(emptySet(), BASELINE - kinds, "kinds of 2026-11-15 gone without the doc saying so")
    }

    private companion object {
        // The kinds of 2026-11-15, which the owner confirmed were all fine.
        val BASELINE = setOf(
            "blend", "code", "construction", "delete-faces", "draft", "extrude", "face-constraint", "imported", "mirror",
            "pattern", "plane-cut", "press-pull", "revolve", "shell", "sketch", "sweep", "turn-face",
        )

        // Each kind, with why a person would call it a thing (docs/ux-standards.md §0).
        val STUFF: Map<String, String> = BASELINE.associateWith { "in the set of 2026-11-15" }

        // Kinds added since 2026-11-15 and not yet taken out; none now. (Move went in format 82, the sphere kind in 84,
        // a sphere being a solid, and the instance kind in 85, an instance being an element linked to its source.)
        val NOT_KINDS = emptySet<String>()
    }
}
