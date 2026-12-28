package dittocad.model

import dittocad.exchange.step.StepExport
import dittocad.exchange.step.StepSolid
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.model.document.BlendFeature
import dittocad.model.document.Part
import dittocad.model.evaluation.Evaluation
import dittocad.model.evaluation.Evaluator
import dittocad.model.exchange.StepDocuments
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A file's fillet on a thin rib takes a size too large for the rib beside the fillet along its other side: the larger one
 * runs into the smaller. Only a new pair of fillets with no room is refused.
 */
class FilletResizedOnThinRibTest {
    private val evaluator = Evaluator()

    private fun evaluated(part: Part): Evaluation =
        evaluator.evaluate(part).also { assertTrue(it.problems.isEmpty(), "${it.problems.map { problem -> problem.said }}") }

    /** What the volume changes by as the fillet of [picked] is made [size], on the part a STEP file of [made] opens as. */
    private fun change(made: Body, size: Double, picked: (Face) -> Boolean): Double {
        val step = StepExport.write("rib", listOf(StepSolid("rib", made)), "")
        val part = StepDocuments.read(step, "rib.step", asDocument = false).document.parts.single()
        val before = evaluated(part)
        val body = before.solids.values.single()
        val row = assertNotNull(before.heldBlends[body.faces.first(picked).name], "the file's fillet is an element")

        val after = evaluated(
            part.updating(row) {
                it.copy(definition = (it.definition as BlendFeature).copy(size = "$size mm"))
            },
        ).solids.values.single()

        assertEquals(emptyList(), BodyCheck.findings(after), "the part is whole")
        assertTrue(after.faces.any { (it.surface as? Cylinder)?.radius?.let { radius -> abs(radius - size) < 1e-9 } == true })
        return after.properties.volume - body.properties.volume
    }

    /** The edges of this body that lie at height [z]. */
    private fun Body.edgesAt(z: Double): List<Edge> = edges.filter { abs(it.midpoint.z - z) < 1e-9 }

    /** A servo arm: a plate 1 mm thick, wide at both ends and narrow at its middle, all its corners round. */
    private fun plate(): Body {
        // Counterclockwise from the upper right corner: each arc's centre, and its radius, negative where it is hollow.
        val arcs = listOf(
            Vec2(24.12, 6.5) to 3.5,
            Vec2(0.0, NECK) to -10.0,
            Vec2(-24.12, 6.5) to 3.5,
            Vec2(-20.12, 0.0) to -2.0,
            Vec2(-24.12, -6.5) to 3.5,
            Vec2(0.0, -NECK) to -10.0,
            Vec2(24.12, -6.5) to 3.5,
            Vec2(20.12, 0.0) to -2.0,
        )
        // The outward normal of the side from one arc to the next, square to it where both arcs touch it.
        val normals = arcs.indices.map { index ->
            val (from, first) = arcs[index]
            val (to, second) = arcs[(index + 1) % arcs.size]
            val along = to - from
            val drop = (first - second) / along.length
            val right = Vec2(along.y, -along.x) * (1.0 / along.length)
            right * sqrt(1.0 - drop * drop) + along * (drop / along.length)
        }
        val ends = arcs.indices.map { index ->
            val (centre, radius) = arcs[index]
            centre + normals[(index + arcs.size - 1) % arcs.size] * radius to centre + normals[index] * radius
        }
        val segments = arcs.indices.flatMap { index ->
            val next = ends[(index + 1) % arcs.size]
            val (centre, radius) = arcs[(index + 1) % arcs.size]
            listOf(Segment.LineTo(next.first), Segment.ArcTo(next.second, centre, counterclockwise = radius > 0.0))
        }
        return Solids.extrude(Profile(ProfileLoop.Path(ends[0].second, segments)), GROUND, 1.0, "plate").orThrow()
    }

    @Test
    fun aRimOfAThinPlateGrowsPastTheOtherRim() {
        val plate = plate()
        val rounded = Blends.fillet(plate, plate.edgesAt(0.0) + plate.edgesAt(1.0), 0.3, "rim").orThrow()

        val change = change(rounded, 0.8) { face -> (face.surface as? Cylinder)?.let { abs(it.radius - 0.3) < 1e-9 } == true }

        assertEquals(-20.074, change, 0.01)
    }

    @Test
    fun aFilletOfAThinWallGrowsIntoTheOneBesideIt() {
        val wall = Solids.extrude(Profile.rectangle(LONG, 2.0), GROUND, 10.0, "wall").orThrow()
        val rounded = Blends.fillet(wall, wall.edgesAt(10.0).filter { abs(it.midpoint.x - LONG / 2) < 1e-9 }, 0.9, "rim").orThrow()

        val change = change(rounded, 1.4) { it.surface is Cylinder }

        // The strip between the two sizes, less the little both fillets take where they meet.
        val strip = LONG * (1.0 - PI / 4.0) * (1.4 * 1.4 - 0.9 * 0.9)
        assertEquals(-strip, change, 0.03 * strip)
    }

    private companion object {
        /** How far the hollow of a plate's long side is centred from its middle line. */
        const val NECK = 15.2191

        /** The length of the wall. */
        const val LONG = 40.0

        val GROUND = Frame(Vec3.ZERO, Vec3.X, Vec3.Y)
    }
}
