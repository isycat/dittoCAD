package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.document.BlendShape
import dittocad.model.document.Document
import dittocad.model.document.FeatureId
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.nearFillets
import dittocad.model.evaluation.removing
import dittocad.model.evaluation.withFilletsMade
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SIZE = 12.0
private const val RADIUS = 2.0
private const val STAMP = "2026-12-25T00:00:00"

/**
 * Rounded edges a file holds as free-form faces: one no further off a fillet than the document counts is a Fillet as the
 * file is read; the rest are found once it is open, and made Fillets, their faces exact, only when asked for.
 */
class NearFilletsTest {
    /** A bar with one upright edge rounded to [RADIUS] by [pieces] parabolas, each touching the arc at its ends: the more, the nearer it. */
    private fun bar(pieces: Int, name: String = "bar", x: Double = 0.0): Body {
        val step = PI / 2 / pieces
        val points = (0..2 * pieces).map { i ->
            val out = if (i % 2 == 0) RADIUS else RADIUS / cos(step / 2)
            Vec3(RADIUS - out * cos(i * step / 2), RADIUS - out * sin(i * step / 2), 0.0)
        }
        val inner = (1 until pieces).flatMap { listOf(it.toDouble(), it.toDouble()) }
        val curve = BSplineCurve(2, List(3) { 0.0 } + inner + List(3) { pieces.toDouble() }, points)
        val path = listOf(
            Segment.CurveTo(Vec2(RADIUS, 0.0), curve),
            Segment.LineTo(Vec2(SIZE, 0.0)),
            Segment.LineTo(Vec2(SIZE, SIZE)),
            Segment.LineTo(Vec2(0.0, SIZE)),
            Segment.LineTo(Vec2(0.0, RADIUS)),
        )
        val frame = Frame(Vec3(x, 0.0, 0.0), Vec3.X, Vec3.Y)
        return Solids.extrude(Profile(ProfileLoop.Path(Vec2(0.0, RADIUS), path)), frame, SIZE, name).orThrow()
    }

    private fun opened(vararg bodies: Body) = StepDocuments.read(
        StepExport.write("bars", bodies.mapIndexed { i, body -> StepSolid("bar $i", body) }, STAMP),
        "bars.step",
    )

    private fun fillets(document: Document): List<BlendFeature> =
        document.parts.flatMap { part -> part.features.mapNotNull { it.definition as? BlendFeature } }.filter {
            it.shape ==
                BlendShape.FILLET
        }

    private fun volume(document: Document) =
        document.parts.sumOf { part -> Evaluator().evaluate(part).bodies.values.sumOf { MassProperties.of(it.laidOut()).volume } }

    private val exact = SIZE * (SIZE * SIZE - RADIUS * RADIUS * (1 - PI / 4))

    @Test
    fun anEdgeAFewMicronsOffIsAskedAboutAndMadeAFilletWithItsFaceExact() {
        val file = opened(bar(2))
        assertEquals(emptyList(), fillets(file.document), "as read, it is a face as the file has it")
        val near = file.document.nearFillets(Evaluator())
        assertEquals(listOf(RADIUS), near.map { it.radius })
        val off = RADIUS * ((cos(PI / 8) + 1 / cos(PI / 8)) / 2 - 1)
        assertEquals(off, near.single().off, off / 100)
        val made = file.document.withFilletsMade(near, Evaluator())
        assertEquals(0, made.left)
        assertEquals(listOf("2 mm"), fillets(made.document).map { it.size })
        assertEquals(exact, volume(made.document), 1e-6)
        // Exported and opened again, the fillet is a Fillet and nothing is asked.
        val again = StepDocuments.read(StepDocuments.write(made.document, "bars", Evaluator(), STAMP, embed = false), "bars.step")
        assertEquals(fillets(made.document).map { it.size }, fillets(again.document).map { it.size })
        assertEquals(emptyList(), again.document.nearFillets(Evaluator()))
    }

    /** Drawn with so many pieces that it lies within the document's own decimals of a fillet, it is one, exactly, unasked. */
    @Test
    fun anEdgeAsNearAsTheDocumentCountsIsAFilletAsTheFileIsRead() {
        val file = opened(bar(6))
        assertEquals(listOf("2 mm"), fillets(file.document).map { it.size })
        assertEquals(exact, volume(file.document), 1e-9)
        assertEquals(emptyList(), file.document.nearFillets(Evaluator()))
    }

    /** Of two asked for, one whose solid is gone from the document is left out, and told. */
    @Test
    fun anEdgeGoneSinceItWasFoundIsLeft() {
        val file = opened(bar(2), bar(2, "other", 2 * SIZE)).document
        val near = file.nearFillets(Evaluator())
        assertEquals(2, near.size)
        val gone = near.last()
        val feature = file.part(gone.part).features.first { gone.faces.first().value.startsWith("${it.id.value}/") }.id
        val without = file.copy(parts = file.parts.map { if (it.id == gone.part) it.removing(setOf<FeatureId>(feature)) else it })
        val made = without.withFilletsMade(near, Evaluator())
        assertEquals(1, made.left)
        assertEquals(1, fillets(made.document).size)
    }
}
