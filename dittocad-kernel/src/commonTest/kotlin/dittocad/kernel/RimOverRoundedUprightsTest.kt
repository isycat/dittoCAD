package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A block whose upright edges are rounded, then its top's rim filleted at the uprights' own radius, the top slanted or
 * a cone: round each rounded upright the rim's ball sits on the upright's axis, a radius from the top, and touches the
 * top at that one point, as on a square top ([ApexRimBlendTest]). The two steps make the solid one fillet of the
 * uprights and the rim together makes. A rim fillet that leaves out the rounds' own top edges cannot end at them, and is
 * refused at once, saying to pick them.
 */
class RimOverRoundedUprightsTest {
    @Test
    fun aRimFilletOverRoundedUprightsUnderASlantedTopIsTheOneStepFillet() = assertOneStep(slanted(LEAN))

    @Test
    fun aRimFilletOverRoundedUprightsUnderASteepTopIsTheOneStepFillet() = assertOneStep(slanted(STEEP))

    @Test
    fun aRimFilletOverRoundedUprightsUnderAConeIsTheOneStepFillet() = assertOneStep(coned())

    @Test
    fun aRimFilletLeavingOutTheRoundsTopEdgesIsRefusedAtOnce() {
        // Each on a block of its own, so neither finds the other's traced curves made.
        val (_, making) = traced { rounded().let { Blends.fillet(it, it.edges.filter(::top), RADIUS, "rim").orThrow() } }
        val (refused, refusing) = traced {
            rounded().let { body ->
                val sides = body.edges.filter { edge ->
                    top(edge) &&
                        body.faces.filter { edge in it.edges }.none { it.name.value.startsWith(UPRIGHT) }
                }
                Blends.fillet(body, sides, RADIUS, "rim")
            }
        }
        assertTrue(refused is Outcome.Failed, "the rim alone was made")
        assertTrue("cannot end there" in refused.failure.said.toString(), "refused as ${refused.failure.said}")
        // Refusing costs no more search than making the rim with the rounds' edges does.
        assertTrue(refusing <= making, "cells traced refusing $refusing, making $making")
    }

    private fun rounded(): Body = coned().let { Blends.fillet(it, uprights(it), RADIUS, UPRIGHT).orThrow() }

    /** The uprights rounded, then the rim filleted over them, against both filleted at once. */
    private fun assertOneStep(body: Body) {
        val rounded = Blends.fillet(body, uprights(body), RADIUS, "upright").orThrow()
        val rim = rounded.edges.filter(::top)
        val twoSteps = Blends.fillet(rounded, rim, RADIUS, "rim").orThrow()
        val oneStep = Blends.fillet(body, uprights(body) + body.edges.filter(::top), RADIUS, "both").orThrow()
        assertNear(checkedProperties(oneStep).volume, checkedProperties(twoSteps).volume, what = "the volume filleted in two steps:")
        assertEquals(oneStep.faces.size, twoSteps.faces.size, "faces")
    }

    private fun <T> traced(work: () -> T): Pair<T, Long> = TracingWork.cells.let { before -> work() to TracingWork.cells - before }

    private fun uprights(body: Body): List<Edge> = body.edges.filter { edge ->
        listOf(edge.startVertex.position, edge.endVertex.position).let { (a, b) -> abs(a.x - b.x) < 1e-9 && abs(a.y - b.y) < 1e-9 }
    }

    private fun top(edge: Edge): Boolean = listOf(edge.startVertex.position, edge.endVertex.position, edge.midpoint).all { it.z > FLOOR }

    /** A block cut off by a plane leaning [lean] radians about y. */
    private fun slanted(lean: Double): Body = Booleans.subtract(
        box(40.0, 30.0, 40.0),
        Solids.box(
            Vec3(120.0, 80.0, 40.0),
            "cutter",
            Frame(Vec3(-40.0 * cos(lean), -20.0, 25.0 - 40.0 * sin(lean)), Vec3(cos(lean), 0.0, sin(lean)), Vec3.Y),
        ).orThrow(),
    ).orThrow()

    /** A block whose top is a cone round an axis beside it, falling away from the axis. */
    private fun coned(): Body = Booleans.intersect(
        box(40.0, 30.0, 60.0),
        Solids.revolve(
            Profile(
                ProfileLoop.Path(
                    Vec2(0.0, 0.0),
                    listOf(Segment.LineTo(Vec2(150.0, 0.0)), Segment.LineTo(Vec2(0.0, 60.0)), Segment.LineTo(Vec2(0.0, 0.0))),
                ),
            ),
            Frame(Vec3(-30.0, 15.0, 0.0), Vec3.X, Vec3.Z),
            Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)),
            TWO_PI,
            "cone",
        ).orThrow(),
    ).orThrow()

    private companion object {
        const val RADIUS = 2.0
        const val UPRIGHT = "upright"
        const val LEAN = 0.2
        const val STEEP = 0.5

        /** Below every point of the tops, above every foot of the uprights' rounds. */
        const val FLOOR = 20.0
    }
}
