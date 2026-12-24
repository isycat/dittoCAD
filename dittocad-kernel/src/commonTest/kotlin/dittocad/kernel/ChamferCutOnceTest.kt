package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedChamfer
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.PathPiece
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweepPath
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The Booleans a swept chamfer takes on an edge tighter than it, where the first ways of ending its wedge do not serve: ways
 * that come to the same length are cut once, one bound to leave its flat end standing is not cut at all, and a wedge that folds over
 * itself is not made and cut off at a wall.
 */
class ChamferCutOnceTest {
    /** A wall round a slot, the slot's ends far tighter than the chamfer, standing on a floor, its top aslant and [high] in the middle. */
    private fun walled(high: Double): Body {
        val across = listOf(0.0 to 0.0, -THICK to 0.0, -THICK to TALL, 0.0 to TALL).map { (x, y) -> Vec2(x, y) }
        val round = listOf(
            PathPiece.LineTo(Vec3(LONG, 0.0, 0.0)),
            PathPiece.ArcTo(Vec3(LONG, 2 * TIGHT, 0.0), Vec3(LONG, TIGHT, 0.0), Vec3.Z),
            PathPiece.LineTo(Vec3(0.0, 2 * TIGHT, 0.0)),
            PathPiece.ArcTo(Vec3.ZERO, Vec3(0.0, TIGHT, 0.0), Vec3.Z),
        )
        val wall = Solids.sweep(Profile.polygon(across), Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), SweepPath(Vec3.ZERO, round), "wall").orThrow()
        val side = listOf(-FAR to -FAR, FAR to -FAR, FAR to high + SLOPE * FAR, -FAR to high - SLOPE * FAR).map { (x, z) -> Vec2(x, z) }
        val under = Solids.extrude(Profile.polygon(side), Frame(Vec3(LONG / 2, FAR, 0.0), Vec3.X, Vec3.Z), 2 * FAR, "aslant").orThrow()
        val standing = Booleans.intersect(wall, under).orThrow()
        return Booleans.union(standing, box(30.0, 30.0, 2.0, Vec3(-12.0, -14.0, -2.0), "floor")).orThrow()
    }

    /** A disc with its rims rounded [rim], and a V-shaped notch across its side, leaning [turn] from straight in. */
    private fun notched(rim: Double, turn: Double): Body {
        val disc = cylinder(DISC, WIDE, name = "disc")
        val rounded = Blends.fillet(disc, disc.edges.filter { it.curve is Circle }, rim, "rim").orThrow()
        val out = 3.0
        val section = listOf(
            Vec2(DISC - 1.0, 0.0),
            Vec2(DISC + out, tan(turn - OPEN) * (out + 1.0)),
            Vec2(DISC + out, tan(turn + OPEN) * (out + 1.0)),
        )
        val notch = Solids.extrude(Profile.polygon(section), Frame(Vec3.Z * -1.0, Vec3.X, Vec3.Y), WIDE + 2.0, "notch").orThrow()
        return Booleans.subtract(rounded, notch).orThrow()
    }

    private fun cutsOf(work: () -> Body?): Long {
        val before = Booleans.runs
        assertNotNull(work())
        return Booleans.runs - before
    }

    @Test
    fun aWedgeOfOneLengthIsCutOnce() {
        val body = walled(4.0)
        val rim = body.edges.single { edge ->
            val faces = body.facesOn(edge)
            edge.midpoint.x > LONG && faces.any { it.name.value.startsWith("aslant") } &&
                faces.any { ((it.surface as? Cylinder)?.radius ?: 0.0) > THICK }
        }
        assertEquals(1, cutsOf { CarriedChamfer.of(body, listOf(rim), Section.Flat(SIZE), "bevel", Tolerance.DEFAULT) })
    }

    /** Cut off at the notch's other side, the folded wedge of the finer rim had its search for where they meet run out of memory. */
    @Test
    fun aWedgeThatFoldsIsNotCutOffAtAWall() = listOf(0.5 to 0.4, 0.4 to 0.0).forEach { (rim, turn) ->
        val body = notched(rim, turn)
        val across = body.edges.filter { edge ->
            val faces = body.facesOn(edge)
            edge.midpoint.z > WIDE / 2 && faces.any { it.surface is Torus } && faces.any { it.name.value.startsWith("notch") }
        }
        assertEquals(2, across.size, "the rim's two edges at the notch")
        across.forEach { edge -> assertEquals(2, cutsOf { Blends.chamfer(body, listOf(edge), SIZE, "bevel").orThrow() }) }
    }

    private companion object {
        const val TIGHT = 0.2
        const val THICK = 3.0
        const val LONG = 6.0
        const val TALL = 6.0
        const val FAR = 20.0
        const val SLOPE = 0.2
        const val SIZE = 0.5
        const val DISC = 8.0
        const val WIDE = 6.0
        const val OPEN = 0.8
    }
}
