package dittocad.model

import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.Part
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
                "point at, or an operation that should change parameters of existing elements instead? $APPROVAL",
        )
    }

    @Test
    fun yesterdaysKindsAreAllStillThere() {
        assertEquals(emptySet(), BASELINE - kinds - REMOVED.keys, "kinds of 2026-11-15 gone without the doc saying so. $APPROVAL")
    }

    /**
     * Construction geometry is one kind, construction: a point midway between corners (report 532, format 94) is a
     * construction point as any is, a thing a person points at, not a kind of its own.
     */
    @Test
    fun aLinkedMidpointIsAConstructionPointNotANewKind() {
        val point = ConstructionFeature(Datum.Between(emptyList()))
        val document = Document(parts = listOf(Part().adding("point", point).first))
        val written = jsonOf(document)
        assertTrue(written.contains("\"construction\""), "a linked midpoint is written as construction: $written")
        assertEquals(document.parts.single().features, DocumentFormat.decode(written).parts.single().features, "and read back")
        assertEquals(STUFF.keys, kinds, "the element kinds stay those the owner approved. $APPROVAL")
    }

    /** A line or plane through places on the model (format 97) is construction too, a line or a plane as any is. */
    @Test
    fun aLineOrPlaneThroughPlacesIsConstructionNotANewKind() {
        val line = ConstructionFeature(Datum.Through(emptyList()))
        val document = Document(parts = listOf(Part().adding("line", line).first))
        val written = jsonOf(document)
        assertTrue(written.contains("\"construction\""), "written as construction: $written")
        assertEquals(document.parts.single().features, DocumentFormat.decode(written).parts.single().features, "and read back")
        assertEquals(STUFF.keys, kinds, "the element kinds stay those the owner approved. $APPROVAL")
    }

    private companion object {
        // The kinds of 2026-11-15, which the owner confirmed were all fine.
        val BASELINE = setOf(
            "blend", "code", "construction", "delete-faces", "draft", "extrude", "face-constraint", "imported", "mirror",
            "pattern", "plane-cut", "press-pull", "revolve", "shell", "sketch", "sweep", "turn-face",
        )

        // Kinds taken out, each an operation or an attribute dressed up as an element, with where it went.
        val REMOVED = mapOf(
            "turn-face" to "format 123: a face's rotation is an attribute of what made the face, or of its extension or cut",
        )

        // Each kind, with why a person would call it a thing (docs/ux-standards.md §0).
        val STUFF: Map<String, String> = (BASELINE - REMOVED.keys).associateWith { "in the set of 2026-11-15" } + mapOf(
            "loft" to "a volume through several profiles, pointed at as an extrusion is; approved in docs/decisions.md, " +
                "Decided by the owner, 2026-11-30: Loft is a new element kind",
        )

        const val APPROVAL = "Adding, removing or renaming a kind of element needs the reference explicit approval first " +
            "(docs/ux-standards.md, Object model): an element is a thing; a move, a rotation or a dependency is an attribute or a link."

        // Kinds added since 2026-11-15 with no approval and not yet taken out; none now. (Move went in format 82, the sphere kind in 84,
        // a sphere being a solid, and the instance kind in 85, an instance being an element linked to its source.)
        val NOT_KINDS = emptySet<String>()
    }
}
