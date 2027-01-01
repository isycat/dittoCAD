package dittocad.model

import dittocad.model.document.Element
import dittocad.model.document.FeatureDefinition
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.elementNames
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The object model is closed: the kinds of
 * feature are these and no more, and an element is one kind, whatever it holds or links to. A new kind is the reference
 * call, made here on purpose, never a side effect of a tool.
 */
@OptIn(ExperimentalSerializationApi::class)
class ObjectModelTest {
    @Test
    fun theKindsOfFeatureAreClosed() {
        val kinds = FeatureDefinition.serializer().descriptor.getElementDescriptor(1).elementNames.toSet()
        assertEquals(KINDS, kinds, "a kind of feature added or taken away: that needs the reference explicit approval first")
        assertTrue("instance" !in kinds, "an instance is an element linked to its source, never a kind of its own")
    }

    @Test
    fun anElementIsOneKindAndAnInstanceIsAnElementWithALink() {
        val fields = Element.serializer().descriptor.elementNames.toList()
        assertEquals(
            listOf(
                "id", "name", "parent", "priority", "location", "rotation", "origin", "joined", "link", "locked",
                "contentsLocked", "operation",
            ),
            fields,
        )
    }

    private companion object {
        val KINDS = setOf(
            "blend", "code", "construction", "draft", "extrude", "face-constraint", "delete-faces", "press-pull",
            "image", "imported", "loft", "mirror", "pattern", "plane-cut", "revolve", "shell", "sketch", "sweep",
        )
    }
}
