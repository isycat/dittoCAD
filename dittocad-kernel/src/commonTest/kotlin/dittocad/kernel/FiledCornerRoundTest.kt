package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.carriedWith
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Pipe
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A wall's upright edge rounded large, the slanted top's edges round it rounded small, and the small round over the
 * large one written as a file writes it: a cubic B-spline that meets its sides some thousandths off tangent and lies
 * off its arcs across by up to a thousandth (the reference door-stop STEP fixture, Body1.face31 over round 25, refused whenever
 * wall 63 moved). The wall moves, carrying the large round along the other wall; the small round goes with it and is
 * rolled anew, a round as the kernel makes one, and the body is the one the kernel's own round moves to.
 */
class FiledCornerRoundTest {
    @Test
    fun theWallMovesAsWhenTheRoundOverTheCornerWasTheKernelsOwn() {
        val made = block()
        LOOSE.forEach { loose ->
            val filed = filed(made, loose)
            assertEquals(1, filed.faces.count { it.surface is BSplineSurface }, "the round over the corner, as filed")
            listOf(BY, -BY).forEach { by ->
                val moved = Shells.moveFace(filed, WALL, by).orThrow()
                assertEquals(made.faces.size, moved.faces.size, "loose by $loose, moved $by")
                assertNear(
                    MassProperties.of(Shells.moveFace(made, WALL, by).orThrow()).volume,
                    MassProperties.of(moved).volume,
                    1e-9,
                    "loose by $loose, moved $by:",
                )
            }
        }
    }

    /**
     * The round over the corner, as filed, runs smoothly into the large round and the top, however loosely the file
     * fits it: it goes with the large round the wall carries, rolled anew between the two along its rails, not its arcs.
     */
    @Test
    fun theRoundOverTheCornerGoesWithTheLargeRoundBetweenItsRails() {
        val made = block()
        LOOSE.forEach { loose ->
            val filed = filed(made, loose)
            val carried = carriedWith(filed, filed.faces.single { it.name == WALL }, Vec3(BY, 0.0, 0.0), Tolerance.DEFAULT)
            assertTrue(carried.whole.any { it.name == FaceName("big[a.side1|a.top]") }, "loose by $loose: the large round")
            val round = carried.anew.singleOrNull { it.face == CORNER }
            assertNotNull(round, "loose by $loose: the round over the corner rolled anew, of ${carried.anew.map { it.face }}")
            val touched = filed.faces.filter { side -> round.touches(side) }.map { it.name.value }.toSet()
            assertEquals(SIDES, touched, "loose by $loose: the faces it runs between")
        }
    }

    /** [made] with the round over its corner written as a file writes it, [loose] off its arcs. */
    private fun filed(made: Body, loose: Double): Body {
        val pipe = made.faces.single { it.surface is Pipe }
        val (one, other) = made.faces.filter { side -> side !== pipe && pipe.edges.any { it in side.edges } && side.name.value in SIDES }
        return filedLoosely(made, pipe, one.surface to other.surface, loose)
    }

    /** A wedge 30 by 20, its top falling from 20 to 12, its upright edge at the low end rounded [BIG], its top's edges round it [SMALL]. */
    private fun block(): Body {
        val prism = Solids.extrude(
            Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0), Vec2(30.0, 12.0), Vec2(0.0, 20.0))),
            Frame(Vec3.ZERO, Vec3.X, Vec3.Z),
            20.0,
            "a",
        ).orThrow()
        val upright = prism.edges.single { edge ->
            listOf(edge.startVertex, edge.endVertex).all { it.position.x == 30.0 && it.position.y == -20.0 }
        }
        val rounded = Blends.fillet(prism, listOf(upright), BIG, "big").orThrow()
        val top = rounded.faces.single { it.name == FaceName("a.side2") && it.surface is Plane }
        val round = rounded.faces.single { it.surface is Cylinder }
        val edges = top.edges.filter { edge ->
            rounded.faces.any { it !== top && edge in it.edges && (it === round || it.edges.any { e -> e in round.edges }) }
        }
        return Blends.fillet(rounded, edges, SMALL, "small").orThrow()
    }

    private companion object {
        const val BIG = 6.0
        const val SMALL = 1.0
        const val BY = 2.0
        val WALL = FaceName("a.side1")
        val SIDES = setOf("a.side2", "big[a.side1|a.top]")
        val CORNER = FaceName("small[a.side2|big[a.side1|a.top]]")

        // How far the file leaves the round's arcs across off the round, past the fit's own error.
        val LOOSE = listOf(0.5e-3, 1e-3)
    }
}
