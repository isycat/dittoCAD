package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.area
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.SweptVolumes
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import kotlin.test.Test

/**
 * A plate's flat top that bends down into a ramp, filleted all round its rim, moved so far that the bend passes corners
 * of the plate's outline and the rim runs along walls it did not run along before.
 */
class RimRoundsPastABendTest {
    private fun outline(vararg half: Vec2): ProfileLoop.Path {
        val round = half.drop(1) + half.reversed().map { Vec2(it.x, -it.y) } + half.first()
        return ProfileLoop.Path(half.first(), round.map { Segment.LineTo(it) })
    }

    private fun sharp(half: Array<Vec2>, bend: Double, high: Double): Body {
        val plate = Solids.extrude(Profile(outline(*half)), Frame.WORLD, HIGH, "plate").orThrow()
        val end = half.maxOf { it.x } + 1.0
        val top = high + 1.0
        val ramp = ProfileLoop.Path(
            Vec2(bend - (top - high) / SLOPE, top),
            listOf(Vec2(end, high - (end - bend) * SLOPE), Vec2(end, top), Vec2(bend - (top - high) / SLOPE, top)).map {
                Segment.LineTo(it)
            },
        )
        val side = Frame(Vec3(0.0, 50.0, 0.0), Vec3.X, Vec3.Z)
        val off = Solids.extrude(Profile(ramp), side, 100.0, "ramp").orThrow()
        val level = box(end + 1.0, 100.0, HIGH, Vec3(-1.0, -50.0, high), "level")
        return listOf(off, level).fold(plate) { body, tool -> Booleans.subtract(body, tool).orThrow() }
    }

    private fun bent(body: Body): Body {
        val bend = body.edges.filter { edge -> body.facesOn(edge).all { it.normalAt(edge.midpoint).z > 0.5 } }
        return Blends.fillet(body, bend, BEND, "bend").orThrow()
    }

    private fun rounded(body: Body): Body {
        val rim = body.edges.filter { edge ->
            val normals = body.facesOn(edge).map { it.normalAt(edge.midpoint) }
            body.facesOn(edge).none { it.name.value.startsWith(HOLE) } && normals.count { it.z > 0.5 } == 1 && normals.none { it.z < -0.5 }
        }
        return Blends.fillet(body, rim, ROUND, "round").orThrow()
    }

    /** The plate with its bend at [bend] and its flat top at [high], a hole in it on the middle of its width at [hole], where not null. */
    private fun plate(half: Array<Vec2>, bend: Double, high: Double, hole: Double?): Body {
        val whole = sharp(half, bend, high)
        val drill = hole?.let { Solids.cylinder(BORE, 2 * HIGH, HOLE, Frame(Vec3(it, 0.0, -HIGH / 2), Vec3.X, Vec3.Y)).orThrow() }
        return rounded(bent(if (drill == null) whole else Booleans.subtract(whole, drill).orThrow()))
    }

    private fun Body.top() = faces.first { it.normalAt(it.edges.first().midpoint).z > 1.0 - Tolerance.DEFAULT.angular }

    private fun volume(body: Body) = checkedProperties(body).volume

    @Test
    fun theFilletsFollowTheTopPastTheCornersAsIfMadeThere() {
        val holes = listOf(null, 63.0)
        val cases = listOf(TAPERED to 55.0, STEPPED to 70.0).flatMap { (half, bend) -> holes.map { Triple(half, bend, it) } } +
            Triple(NOTCHED, 55.0, null)
        for ((half, bend, hole) in cases) {
            val body = plate(half, bend, FLAT, hole)
            for (by in listOf(-1.2, -2.0, -4.0)) {
                val moved = Rounds.around(body, setOf(body.top().name), riding = true) { bare ->
                    outcomeOf { SweptVolumes.moved(bare, bare.top().name, by, Tolerance.DEFAULT) }
                }.orThrow()
                val there = plate(half, bend - by / SLOPE, FLAT + by, hole)
                assertNear(volume(there), volume(moved), 1e-9, "bend at $bend, hole at $hole, moved $by:")
            }
        }
    }

    @Test
    fun aTopRaisedWhereItsFilletsDoNotFitTheStepLeftIsRaisedOnItsOwnWalls() {
        val body = plate(STEPPED, 85.0, FLAT, null)
        val raised = Shells.moveFace(body, body.top().name, 2.0).orThrow()
        assertNear(volume(body) + body.top().area() * 2.0, volume(raised), 1e-9, "raised:")
    }

    private companion object {
        const val HIGH = 20.0
        const val SLOPE = 0.14
        const val ROUND = 0.3
        const val BEND = 3.0
        const val FLAT = 15.0
        const val BORE = 2.0
        const val HOLE = "hole"
        val TAPERED = arrayOf(Vec2(0.0, -30.0), Vec2(60.0, -30.0), Vec2(80.0, -15.0), Vec2(110.0, -15.0))
        val NOTCHED =
            arrayOf(Vec2(0.0, -30.0), Vec2(60.0, -30.0), Vec2(62.0, -26.0), Vec2(66.0, -26.0), Vec2(68.0, -30.0), Vec2(110.0, -30.0))
        val STEPPED = arrayOf(Vec2(0.0, -30.0), Vec2(80.0, -30.0), Vec2(80.0, -15.0), Vec2(110.0, -15.0))
    }
}
