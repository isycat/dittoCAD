package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.tangentChains
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.interiorPoints
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A tray whose floor slopes under upright walls with rounded corners, and curves up into the back wall (owner,
 * 2026-11-16: an ordinary fillet and chamfer that failed). The edge round the floor runs on
 * smoothly from each straight edge into the slanted arc of a corner, an ellipse, where the blends of the two met on no
 * section across the vertex: the fillet said two surfaces that touch at a point meet nowhere else near it, the chamfer
 * that chamfers across chamfers on curved edges are not built.
 */
class SlantedTrayBlendTest {
    /** The tray, its floor sloping by [slope] from the front wall down to where it curves up into the back wall. */
    private fun tray(slope: Double): Body {
        val outline = Profile(
            ProfileLoop.Path(
                Vec2(5.0 + CORNER, 5.0),
                listOf(
                    Segment.LineTo(Vec2(55.0 - CORNER, 5.0)),
                    Segment.ArcTo(Vec2(55.0, 5.0 + CORNER), Vec2(55.0 - CORNER, 5.0 + CORNER), true),
                    Segment.LineTo(Vec2(55.0, 35.0)),
                    Segment.LineTo(Vec2(5.0, 35.0)),
                    Segment.LineTo(Vec2(5.0, 5.0 + CORNER)),
                    Segment.ArcTo(Vec2(5.0 + CORNER, 5.0), Vec2(5.0 + CORNER, 5.0 + CORNER), true),
                ),
            ),
        )
        val well = Solids.extrude(outline, Frame(Vec3(0.0, 0.0, -5.0), Vec3.X, Vec3.Y), 40.0, "w").orThrow()
        val centre = Vec2(35.0 - SCOOP, 19.0)
        val foot = Vec2(centre.x - SCOOP * sin(slope), centre.y - SCOOP * cos(slope))
        val side = Profile(
            ProfileLoop.Path(
                Vec2(35.0, 30.0),
                listOf(
                    Segment.LineTo(Vec2(35.0, centre.y)),
                    Segment.ArcTo(foot, centre, false),
                    Segment.LineTo(Vec2(0.0, foot.y + foot.x * tan(slope))),
                    Segment.LineTo(Vec2(0.0, 30.0)),
                    Segment.LineTo(Vec2(35.0, 30.0)),
                ),
            ),
        )
        val scoop = Solids.extrude(side, Frame(Vec3(-5.0, 0.0, 0.0), Vec3.Y, Vec3.Z), 70.0, "s").orThrow()
        return Booleans.subtract(box(60.0, 40.0, 20.0, name = "b"), Booleans.intersect(well, scoop).orThrow()).orThrow()
    }

    /** The straight edge where the floor meets the side wall, which the owner picked: the chain runs on from it. */
    private fun picked(tray: Body): List<Edge> = tray.edges.filter { edge ->
        val beside = tray.faces.filter { face -> face.edges.any { it === edge } }.map { it.name.value }
        edge.curve is Line && edge.midpoint.x < 6.0 && beside.any { it.startsWith("s.") } && beside.any { it.startsWith("w.") }
    }.also { assertEquals(1, it.size, "the floor's edge with the side wall") }

    /** The faces [blend], one the blend named [name] made, runs between, as [tray] has them. */
    private fun sidesOf(blend: Face, tray: Body): List<Face> =
        blend.name.value.substringAfter('[').substringBefore(']').split('|').map { side -> tray.faces.single { it.name.value == side } }

    private fun blendsOf(made: Body, name: String) = made.faces.filter { it.name.value.startsWith("$name[") }

    /**
     * Every point of a fillet's face lies on a ball of its radius that touches both faces the fillet runs between: also
     * of a fillet nearly as large as the corners are round, 6 mm, where the ball all but fills the corner. From 2.4 mm
     * such a fillet was built and then refused by the check, which took the ball's contact with the hollow of a corner,
     * stretched from its centre's path, for one shrunk to nothing, and found no bound on its turning.
     */
    @Test
    fun aFilletRollsOneBallRoundASlopingFloor() {
        (CASES + LARGE).forEach { (degrees, radius) ->
            val tray = tray(degrees * PI / 180)
            val made = Blends.fillet(tray, picked(tray), radius, "f", chain = true).orThrow()
            val what = "a fillet of $radius round a floor sloping $degrees°:"
            assertTrue(checkedProperties(made).volume > checkedProperties(tray).volume, "$what it fills the corner")
            assertEquals(tray.faces.size + ROUND_FACES, made.faces.size, "$what its faces")
            blendsOf(made, "f").forEach { fillet ->
                val sides = sidesOf(fillet, tray)
                (fillet.edges.map(Edge::midpoint) + fillet.interiorPoints().take(1)).forEach { p ->
                    val normal = fillet.surface.normal(fillet.surface.parameters(p))
                    val off = listOf(1.0, -1.0).minOf { way ->
                        sides.maxOf { abs(abs(it.surface.signedDistance(p + normal * (radius * way))) - radius) }
                    }
                    assertTrue(off <= TOUCHING, "$what ${fillet.name} at $p lies $off off a ball touching both its faces")
                }
            }
        }
    }

    /**
     * A chamfer cuts each of its faces at its distance from the edges chamfered, all the way round: also where the
     * straight edge's cut reaches the corner's wall before the edge reaches the corner, or the corner's cut the straight
     * wall, where a band of its own carries the chamfer on between the two.
     */
    @Test
    fun aChamferCutsAtItsDistanceRoundASlopingFloor() {
        CASES.forEach { (degrees, distance) ->
            val tray = tray(degrees * PI / 180)
            val chain = tangentChains(tray, picked(tray))
            val made = Blends.chamfer(tray, picked(tray), distance, "c", chain = true).orThrow()
            val what = "a chamfer of $distance round a floor sloping $degrees°:"
            assertTrue(checkedProperties(made).volume > checkedProperties(tray).volume, "$what it fills the corner")
            assertEquals(tray.faces.size + FLAT_FACES, made.faces.size, "$what its faces, a band at each rounded corner among them")
            blendsOf(made, "c").flatMap { chamfer -> cutsOf(chamfer, made, tray) }.forEach { p ->
                val from = chain.minOf { it.distanceTo(p) }
                assertTrue(abs(from - distance) <= TOUCHING, "$what it cuts at $p, $from from the edge")
            }
        }
    }

    /** Points along the edges where [chamfer], a face of [made], cuts the faces of [tray] either side of it. */
    private fun cutsOf(chamfer: Face, made: Body, tray: Body): List<Vec3> {
        val sides = sidesOf(chamfer, tray).map { side -> made.faces.single { it.name == side.name } }
        return chamfer.edges.filter { edge -> sides.any { side -> side.edges.any { it === edge } } }.flatMap { cut ->
            List(SAMPLES) { cut.curve.point(cut.start + (cut.end - cut.start) * (it + 0.5) / SAMPLES) }
        }
    }

    /** A floor sloping a little is blended nearly as a level one is, which other code builds: its arcs are circles. */
    @Test
    fun aSlightSlopeBlendsNearlyAsALevelFloorDoes() {
        val added = { degrees: Double, flat: Boolean ->
            val tray = tray(degrees * PI / 180)
            val blend = if (flat) {
                { b: Body, e: List<Edge>, d: Double, n: String, t: Tolerance, c: Boolean ->
                    Blends.chamfer(b, e, d, n, t, c)
                }
            } else {
                Blends::fillet
            }
            checkedProperties(blend(tray, picked(tray), 2.0, "e", Tolerance.DEFAULT, true).orThrow()).volume -
                checkedProperties(tray).volume
        }
        listOf(true, false).forEach { flat ->
            val (level, slight) = added(0.0, flat) to added(1.0, flat)
            assertTrue(abs(slight - level) <= NEARLY * level, "level adds $level, a slope of 1° adds $slight")
        }
    }

    private companion object {
        const val CORNER = 6.0
        const val SCOOP = 12.0

        /** Each slope in degrees, down from the front or up from it, with a blend's size. */
        val CASES = listOf(10.0 to 2.0, 10.0 to 0.5, -10.0 to 2.0, -10.0 to 0.5, 25.0 to 2.0)

        /** Slopes with fillets from under half the corners' radius to nearly all of it. */
        val LARGE = listOf(10.0 to 2.5, 10.0 to 4.0, 25.0 to 3.0, -10.0 to 5.5)

        /** A fillet's faces round the tray; a chamfer's, with the band at each of the two rounded corners. */
        const val ROUND_FACES = 9
        const val FLAT_FACES = 11
        const val TOUCHING = 1e-6
        const val SAMPLES = 5
        const val NEARLY = 0.03
    }
}
