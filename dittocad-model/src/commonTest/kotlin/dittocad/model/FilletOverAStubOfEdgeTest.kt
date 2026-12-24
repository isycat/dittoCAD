package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.model.document.BlendFeature
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A fillet whose two walls meet outside the solid leaves no sharp edge along its length when it is taken off, or only a
 * stub of one where a boss reaches that far. Given another radius it is resized where it lies, not laid on that stub.
 */
class FilletOverAStubOfEdgeTest {
    private val radius = 5.0
    private val length = 20.0

    /** A bar of radius 7 with a square groove cut into it, its bottom rounded by [radius], and a boss behind that at one end. */
    private fun bar(): Body {
        val corner = -radius * sqrt(2.0)
        val touch = radius / sqrt(2.0)
        val groove = Profile(
            ProfileLoop.Path(
                Vec2(-touch, -touch),
                listOf(
                    Segment.LineTo(Vec2(10.0, corner - 10.0)),
                    Segment.LineTo(Vec2(10.0, 10.0 - corner)),
                    Segment.LineTo(Vec2(-touch, touch)),
                    Segment.ArcTo(Vec2(-touch, -touch), Vec2(0.0, 0.0), true),
                ),
            ),
        )
        val round = Solids.cylinder(7.0, length, "bar").orThrow()
        val boss = Solids.box(Vec3(2.0, 2.0, 1.0), "boss", Frame(Vec3(-8.0, -1.0, 0.0), Vec3.X, Vec3.Y)).orThrow()
        val cut = Solids.extrude(groove, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), length + 2.0, "groove").orThrow()
        return Booleans.subtract(Booleans.union(round, boss).orThrow(), cut).orThrow()
    }

    @Test
    fun itIsResizedWhereItLies() {
        val step = StepExport.write("bar", listOf(StepSolid("bar", bar())), "")
        val read = StepDocuments.read(step, "bar.step", asDocument = false).document.parts.single()
        val before = Evaluator().evaluate(read).solids.values.single()
        val row = read.features.single { it.definition is BlendFeature }
        val larger = 5.5

        val sized = row.copy(definition = (row.definition as BlendFeature).copy(size = "$larger mm"))
        val evaluation = Evaluator().evaluate(read.copy(features = read.features.map { if (it.id == row.id) sized else it }))

        assertTrue(evaluation.problems.isEmpty(), "${evaluation.problems.map { it.said }}")
        val after = evaluation.solids.values.single()
        assertEquals(before.faces.size, after.faces.size, "no face is left over")
        assertEquals(1, after.faces.count { (it.surface as? Cylinder)?.let { round -> abs(round.radius - larger) < 1e-9 } == true })
        val gained = (larger * larger - radius * radius) * (1.0 - PI / 4.0) * length
        assertEquals(gained, after.properties.volume - before.properties.volume, 1e-6 * gained)
    }
}
