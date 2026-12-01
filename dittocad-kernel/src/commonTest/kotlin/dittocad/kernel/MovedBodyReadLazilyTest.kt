package dittocad.kernel

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.renamed
import dittocad.kernel.topology.transformed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A body moved works out each surface and curve of its own only as it is read: a large assembly's part opened places
 * every other part's volumes where they stand from it, and the RC buggy's moved every surface and curve of 641 parts on
 * the window's thread, where drawing and picking them read none (2026-11-19). Counted, never timed.
 */
class MovedBodyReadLazilyTest {
    private val body = Solids.cylinder(4.0, 10.0, "can", Frame.WORLD).orThrow()
    private val move = Transform.rotation(Vec3.Z, 0.7) after Transform.translation(Vec3(3.0, -2.0, 5.0))

    @Test
    fun aMovedBodysSurfacesAndCurvesAreWorkedOutOnlyAsTheyAreRead() {
        val moved = body.transformed(move)
        assertTrue(moved.faces.none { it.surfaceKnown } && moved.edges.none { it.curveKnown }, "nothing worked out as it was moved")
        val face = moved.faces.first()
        face.surface
        assertEquals(1, moved.faces.count { it.surfaceKnown }, "the surface read, and no other")
    }

    /** An instance, a pattern's copy or a file's solid placed is moved then renamed: renaming works out nothing either. */
    @Test
    fun aMovedBodyRenamedWorksOutNothingUntilRead() {
        val renamed = body.transformed(move).renamed { FaceName("instance.${it.value}") }
        assertTrue(renamed.faces.none { it.surfaceKnown }, "nothing worked out as it was renamed")
        val face = renamed.faces.first()
        assertEquals(0.0, face.surface.signedDistance(move.point(body.faces.first().edges.first().midpoint)), 1e-9)
        assertEquals(1, renamed.faces.count { it.surfaceKnown }, "the surface read, and no other")
    }

    @Test
    fun whatIsReadIsWhereTheBodyWasMoved() {
        val moved = body.transformed(move)
        body.faces.zip(moved.faces).forEach { (was, now) ->
            val p = Vec3(1.0, 2.0, 3.0)
            assertEquals(was.surface.signedDistance(p), now.surface.signedDistance(move.point(p)), 1e-9)
        }
        body.edges.zip(moved.edges).forEach { (was, now) ->
            val t = (was.start + was.end) / 2
            assertEquals(0.0, now.curve.point(t).distanceTo(move.point(was.curve.point(t))), 1e-9)
        }
    }
}
