package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.numbers.LengthUnit
import dittocad.numbers.Notation
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Lengths to the micrometre, end to end (owner report 317): typed values are kept exactly through saving and opening,
 * shown values are the micrometre nearest the exact one, values a drag or a new dimension writes are written to the
 * micrometre and never past a limit, and angles to the thousandth of a degree.
 */
class MicronsTest {
    private fun block(distance: String): Part = Part().adding(
        "block",
        FeatureDefinition.Extrude(ProfileDefinition.Rectangle("20.001 mm", "0.007 mm"), distance),
    ).first

    private fun distanceOf(part: Part) = (part.feature(FeatureId("F1")).definition as FeatureDefinition.Extrude).distance

    @Test
    fun aDocumentSetsThePlacesItsSizesShowToAndKeepsThem() {
        val session = Session(Document.of(block("12.3456789 mm")), "block")
        session.showDecimals(5)
        assertEquals(5, session.document.decimals)
        val opened = DocumentFormat.decode(DocumentFormat.encode(session.document))
        assertEquals(5, opened.decimals, "saved with the document")
        try {
            Units.decimals = opened.decimals
            assertEquals("12.34568 mm", Units.shown.length(12.3456789))
            assertEquals("0.00002 mm", Units.shown.length(0.00002))
            Units.decimals = Document.DECIMALS
            assertEquals("12.346 mm", Units.shown.length(12.3456789))
        } finally {
            Units.decimals = Document.DECIMALS
        }
        session.showDecimals(1)
        assertEquals(Document.DECIMALS, session.document.decimals, "never fewer than the micrometre's places")
        session.showDecimals(Document.MOST_DECIMALS + 4)
        assertEquals(Document.MOST_DECIMALS, session.document.decimals)
        session.undo(2)
        assertEquals(5, session.document.decimals, "each change one step of undo")
        assertEquals(Document.DECIMALS, DocumentFormat.decode(DocumentFormat.encode(Document.of(Part()))).decimals)
    }

    @Test
    fun aTypedValueIsKeptAsTypedThroughSavingAndOpening() {
        val typed = "12.3456789 mm"
        val opened = DocumentFormat.decode(DocumentFormat.encode(Document.of(block(typed))))
        val part = opened.parts.single()
        assertEquals(typed, distanceOf(part))
        val session = Session(opened, "block")
        val volume = session.evaluation.bodies.values.single()
        assertEquals(12.3456789, volume.bounds.size.z, 1e-12)
        assertEquals(20.001, volume.bounds.size.x, 1e-12)
        assertEquals(0.007, volume.bounds.size.y, 1e-12)
    }

    @Test
    fun aValueIsShownToTheMicrometreNearestItsExactValue() {
        assertEquals("0.001 mm", Units.shown.length(0.001))
        assertEquals("1.999 mm", Units.shown.length(1.999))
        assertEquals("2 mm", Units.shown.length(1.9999999998))
        assertEquals("12.346 mm", Units.shown.length(12.3456789))
        assertEquals("-8 mm", Units.shown.length(-7.9999999998))
        assertEquals("20.001 mm", Units.shown.length(20.001))
    }

    @Test
    fun aDragWritesItsSizeToTheMicrometre() {
        val handle = Handle(
            HandleName.DISTANCE,
            Vec3.ZERO,
            Vec3(0.0, 0.0, 1.0),
            10.0,
            Moves.Numbers(listOf(Term(Target.Size(SizeField.DISTANCE), 10.0, 1.0))),
            reach = -8.0..100.0,
        )
        assertEquals("7.001 mm", handle.drag(7.0006)?.single()?.expression)
        assertEquals("1.999 mm", handle.drag(1.999)?.single()?.expression)
        // Held at the end of its reach, it writes that end, never a hundredth short of it nor past it.
        assertEquals("-8 mm", handle.drag(-9.5)?.single()?.expression)
    }

    @Test
    fun aLimitIsNeverShaved() {
        // An exact limit the kernel gives as a double a hair short of it is that limit.
        assertEquals(-8.0, reachEnd(-7.9999999998, inward = 1.0))
        assertEquals(2.0, reachEnd(1.9999999997, inward = -1.0))
        assertEquals(15.0, reachEnd(15.0000000002, inward = -1.0))
        // One between micrometres goes to the micrometre inside it, never past it.
        assertEquals(1.999, reachEnd(1.9994, inward = -1.0))
        assertEquals(-7.999, reachEnd(-7.9994, inward = 1.0))
        assertEquals(Double.POSITIVE_INFINITY, reachEnd(Double.POSITIVE_INFINITY, inward = -1.0))
    }

    @Test
    fun aThouIsExactlyTwentyFiveAndFourTenthsMicrometresThroughSavingAndOpening() {
        val part = block("0.001 in").withParameter("thou", "0.001 in").withParameter("metric", "0.0254 mm")
        val opened = DocumentFormat.decode(DocumentFormat.encode(Document.of(part)))
        assertEquals("0.001 in", distanceOf(opened.parts.single()))
        val session = Session(opened, "block")
        val exact = session.evaluation.parameters.exact
        assertEquals(0, (exact.getValue("thou").value - exact.getValue("metric").value).signum(), "0.001 in is 0.0254 mm exactly")
        assertEquals(0.0254, session.evaluation.bodies.values.single().bounds.size.z, 1e-15)
        val inches = Notation(lengthUnit = LengthUnit.INCH)
        assertEquals("0.001 in", exact.getValue("metric").written(inches))
        assertEquals("0.0254 mm", exact.getValue("thou").written(Notation.DEFAULT))
        // In inches a length is shown to five places, finer than the micrometre, and a smaller one to three digits.
        assertEquals("0.0000394 in", inches.length(0.001))
        assertEquals("0.00197 in", inches.length(0.05))
        assertEquals("1.25 in", inches.length(31.75))
    }

    @Test
    fun aNewDimensionStartsAtTheMicrometreAndTheThousandthOfADegree() {
        assertEquals("7.123 mm", startingSize(7.12345))
        assertEquals("0.001 mm", startingSize(0.0012))
        assertEquals("12.346 deg", startingAngle(12.3456 * PI / 180))
    }
}
