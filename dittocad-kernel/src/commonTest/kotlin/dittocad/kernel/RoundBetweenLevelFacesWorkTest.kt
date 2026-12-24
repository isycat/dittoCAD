package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.construct.RolledRound
import dittocad.kernel.construct.RoundAnew
import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * A round taken to run between two faces level with each other, as where a file's round lies beside a piece of the flat
 * face it runs out of, written as a B-spline. Its ball touches both at one point and rolls between none, which is told
 * from that point: the offsets of the two run on each other, and a search for where they cross ends nowhere.
 */
class RoundBetweenLevelFacesWorkTest {
    private val block = box(30.0, 20.0, 10.0).let { sharp ->
        val along = sharp.edges.first { edge -> edge.midpoint.let { it.y > 19.0 && it.z > 9.0 } }
        Blends.fillet(sharp, listOf(along), ROUND, "r").orThrow()
    }
    private val round = block.faces.single { it.surface is Cylinder }
    private val top = block.faces.single { it.surface is Plane && it.normalAt(it.bounds.center).z > 0.5 }

    /** The top as a file may write a piece of it: a B-spline patch. */
    private val level = Face(
        BSplineSurface(
            1,
            1,
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(0.0, 0.0, 1.0, 1.0),
            listOf(-WIDE, WIDE).map { x -> listOf(-WIDE, WIDE).map { y -> Vec3(x, y, top.bounds.center.z) } },
        ),
        true,
        top.loops,
        top.name,
    )

    private val still = object : RoundAnew.Placing {
        override fun surfaceOf(face: Face): Surface = face.surface
        override fun gone(face: Face, p: Vec3): Vec3 = Vec3.ZERO
        override fun turned(face: Face): Boolean = false
    }

    @Test
    fun aRoundBetweenLevelFacesIsRefusedWithNoSearch() {
        val rolled = RolledRound(round, listOf(top) to listOf(level), Tolerance.DEFAULT, WIDER)
        val before = TracingWork.meetings
        val refused = assertIs<Outcome.Failed>(outcomeOf { rolled.made(still) })
        assertEquals(FailureKind.UNSUPPORTED_GEOMETRY, refused.failure.kind)
        assertEquals(0L, TracingWork.meetings - before, "meetings of the two faces' offsets worked out")
    }

    private companion object {
        const val ROUND = 2.0
        const val WIDER = 3.0
        const val WIDE = 60.0
    }
}
