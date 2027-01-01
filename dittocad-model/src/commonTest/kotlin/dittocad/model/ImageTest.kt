package dittocad.model

import dittocad.exchange.picture.Picture
import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ImageFeature
import dittocad.model.document.Parameter
import dittocad.model.document.Part
import dittocad.model.document.renumbered
import dittocad.model.evaluation.DatumGeometry
import dittocad.model.evaluation.Evaluator
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An image is a thing with a location, a rotation and a size (Model: things): it lies in its plane and makes no volume. */
class ImageTest {
    private val picture = assertNotNull(Picture.of(Base64.decode(PNG)))

    private fun lying(
        image: ImageFeature,
        location: List<String> = listOf("0 mm", "0 mm", "0 mm"),
        rotation: List<String> = STRAIGHT,
    ): DatumGeometry.Plane {
        val (part, id) = Part(parameters = listOf(Parameter("side", "50 mm"))).adding("plan", image)
        val made = Evaluator().evaluate(part.updating(id) { it.copy(location = location, rotation = rotation) })
        assertEquals(emptyList(), made.problems)
        assertTrue(made.solids.isEmpty())
        return assertIs<DatumGeometry.Plane>(made.datums.getValue(id))
    }

    @Test
    fun itsPixelsGiveTheSizeThatIsNotWritten() {
        assertEquals(70.0 to 50.0, assertNotNull(lying(ImageFeature(picture, width = "70 mm")).image).let { it.width to it.height })
        assertEquals(70.0 to 50.0, assertNotNull(lying(ImageFeature(picture, height = "side")).image).let { it.width to it.height })
    }

    @Test
    fun itsMiddleStandsAtItsLocationTurnedByItsRotation() {
        val plane = lying(ImageFeature(picture, width = "70 mm"), listOf("10 mm", "0 mm", "5 mm"), listOf("90 deg", "0 deg", "0 deg"))
        assertTrue((plane.frame.origin - Vec3(10.0, 0.0, 5.0)).length < NEAR)
        assertTrue((plane.frame.y - Vec3.Z).length < NEAR, "its top points up")
        assertEquals(70.0, plane.image?.width)
    }

    @Test
    fun oneWithoutASizeSaysSo() {
        val (part, id) = Part().adding("plan", ImageFeature(picture, width = "0 mm"))
        val made = Evaluator().evaluate(part)
        assertEquals(listOf("the image has no size" to id), made.problems.map { it.message to it.feature })
        assertNull(made.datums[id])
    }

    @Test
    fun itsFileIsKeptByteForByte() {
        val document = Document.of(Part().adding("plan", ImageFeature(picture, height = "side / 2")).first)
        val read = DocumentFormat.decode(DocumentFormat.encode(document))
        assertEquals(document, read)
        val image = assertIs<ImageFeature>(read.parts.single().features.single().definition)
        assertTrue(image.picture.bytes.contentEquals(Base64.decode(PNG)))
    }

    @Test
    fun aLargeOneIsWrittenInShortLines() {
        val large = assertNotNull(Picture.of(Base64.decode(PNG) + ByteArray(LARGE)))
        val text = DocumentFormat.encode(Document.of(Part().adding("scan", ImageFeature(large, width = "70 mm")).first))
        assertTrue(text.lineSequence().all { it.length < SHORT }, "a line as long as the picture is copied again at each step of reading")
        val read = DocumentFormat.decode(text).parts.single().features.single().definition
        assertEquals(large, assertIs<ImageFeature>(read).picture)
    }

    @Test
    fun aCopyKeepsItsPicture() {
        val part = Part().adding("plan", ImageFeature(picture, width = "70 mm")).first
        val (copy) = part.renumbered(part)
        assertEquals(part.features.single().definition, copy.features.single().definition)
    }

    private companion object {
        val STRAIGHT = listOf("0 deg", "0 deg", "0 deg")
        const val NEAR = 1e-9
        const val LARGE = 2_000_000
        const val SHORT = 200

        // Seven pixels wide and five high.
        const val PNG = "iVBORw0KGgoAAAANSUhEUgAAAAcAAAAFCAIAAAAG+GGPAAAAFElEQVR4nGM8ISfHgAGYMIWoIgoAcO4BDp5SBC0AAAAASUVORK5CYII="
    }
}
