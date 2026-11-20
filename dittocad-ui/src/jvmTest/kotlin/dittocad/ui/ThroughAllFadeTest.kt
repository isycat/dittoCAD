package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.Tessellator
import dittocad.model.document.Direction
import dittocad.model.document.Extent
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A cut or extrusion that runs on without end is drawn whole as far as what it meets reaches and fades out past that,
 * with no hard cap or edge where its drawing ends; one with an end at each end is drawn as it is.
 */
class ThroughAllFadeTest {
    // A 60 by 40 plate 10 thick on the ground, and a 5 mm round cut from 30 above it running down through everything.
    private fun cutThrough(runs: Direction, extent: Extent = Extent.ThroughAll(runs)): Session {
        val (plate, _) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm"))
        val cut = ExtrudeFeature(
            ProfileDefinition.Circle("5 mm"),
            "1 mm",
            origin = listOf("0 mm", "0 mm", "30 mm"),
            operation = Operation.Cut(),
            extent = extent,
        )
        return Session(plate.adding("hole", cut).first, "plate")
    }

    /** The cut's volume as it is drawn, and how much of each of its pieces shows. */
    private fun Session.tool(): Pair<BodyMesh, List<Double>> {
        val cut = part.features.last()
        val body = assertNotNull(evaluation.tools[cut.id], "the cut has a volume")
        val drawn = toolBody(cut.id, body, Tessellator().mesh(body).orThrow())
        return drawn.mesh to drawn.shown
    }

    private fun Session.plateHeights() = evaluation.bodies.values.single().bounds.let { it.min.z..it.max.z }

    @Test
    fun aCutRunningDownWithoutEndFadesOutBelowThePlate() {
        val session = cutThrough(Direction.AGAINST)
        val plate = session.plateHeights()
        val (mesh, shown) = session.tool()
        assertEquals(mesh.faces.size, shown.size, "how much each piece shows")
        val heights = mesh.faces.flatMap { it.positions }.map { it.z }
        assertEquals(30.0, heights.max(), 1e-6, "its profile's end stands where it is")
        // Fading out over half of the 30 it acts along, below the plate's underside.
        assertEquals(plate.start - 15.0, heights.min(), 1e-6, "drawn on past the plate by its fade's length")
        mesh.faces.zip(shown).forEach { (face, much) ->
            val middle = face.positions.map { it.z }.average()
            if (middle > plate.start + 1e-6) assertEquals(1.0, much, "whole where it acts, at $middle")
            if (much < 1.0) assertTrue(middle < plate.start, "fading only past the plate, at $middle")
        }
        assertTrue(shown.any { it < 1.0 }, "it fades")
        assertTrue(mesh.edges.flatMap { it.points }.all { it.z >= plate.start - 1e-6 }, "no hard edge past where it acts")
    }

    @Test
    fun aCutRunningBothWaysFadesAtBothEnds() {
        val session = cutThrough(Direction.BOTH)
        val plate = session.plateHeights()
        val (mesh, shown) = session.tool()
        val heights = mesh.faces.flatMap { it.positions }.map { it.z }
        assertTrue(heights.min() < plate.start && heights.max() > plate.endInclusive, "on past the plate both ways")
        assertTrue(mesh.edges.flatMap { it.points }.all { it.z in plate.start - 1e-6..plate.endInclusive + 1e-6 })
        mesh.faces.zip(shown).filter { it.second < 1.0 }.forEach { (face, _) ->
            val middle = face.positions.map { it.z }.average()
            assertTrue(middle !in plate, "fading only past the plate, at $middle")
        }
    }

    @Test
    fun theSideAPlaneCutsAwayFadesOutPastThePartEveryWayButAtThePlane() {
        // The plate, 0 to 60 along X, cut by the plane square to X through its middle: the side cut away is whole over
        // the plate's span and the plane, and fades out past it every other way.
        val (plate, _) = Part().adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "10 mm"))
        val middle = PlaneReference.Principal(SketchPlane.YZ, listOf("30 mm", "0 mm", "0 mm"))
        val session = Session(plate.adding("slice", PlaneCutFeature(middle)).first, "plate")
        val all = session.evaluation.bodies.values.map { it.bounds }.reduce { a, b -> a.union(b) }
        val (mesh, shown) = session.tool()
        assertTrue(shown.any { it < 1.0 }, "it fades")
        val points = mesh.faces.flatMap { it.positions }
        val edges = mesh.edges.flatMap { it.points }
        val axes = listOf<Pair<String, (Vec3) -> Double>>("x" to { it.x }, "y" to { it.y }, "z" to { it.z })
        for ((axis, of) in axes) {
            val (low, high) = of(all.min) to of(all.max)
            assertTrue(points.minOf(of) < low - 1.0 || points.maxOf(of) > high + 1.0, "drawn on past the part along $axis")
            assertTrue(edges.all { of(it) in low - 1e-6..high + 1e-6 }, "no hard edge past the part along $axis")
        }
        // Its face on the plane stands where it is; its edges all lie past the part, so none is drawn.
        assertEquals(emptyList(), edges, "no hard edge anywhere")
        assertTrue(points.any { abs(it.x - 30.0) < 1e-6 }, "its face on the plane is drawn")
    }

    @Test
    fun aCutWithAnEndAtEachEndIsDrawnAsItIs() {
        val (_, shown) = cutThrough(Direction.AGAINST, Extent.Distance).tool()
        assertTrue(shown.all { it == 1.0 }, "nothing fades")
    }
}
