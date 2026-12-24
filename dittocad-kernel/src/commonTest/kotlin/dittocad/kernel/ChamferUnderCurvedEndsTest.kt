package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedChamferContext
import dittocad.kernel.blend.ChamferAsk
import dittocad.kernel.blend.CurvedEnds
import dittocad.kernel.blend.Section
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.asSpline
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Chamfers of edges that end on a round face, or run round a boss or a groove tighter than the chamfer is deep. */
class ChamferUnderCurvedEndsTest {
    private fun box(from: Vec3, to: Vec3, name: String): Body = Solids.box(to - from, name, Frame(from, Vec3.X, Vec3.Y)).orThrow()

    @Test
    fun aFillStopsAtTheBoreItsEdgeEndsOn() {
        // A nut's pocket with leaning walls over a bore, countersunk below, that its corners just reach past: each leaves a ledge smaller than the chamfer.
        val half = Profile.polygon(
            listOf(Vec2(0.0, -9.0), Vec2(5.0, -9.0), Vec2(5.0, 5.0 - BORE), Vec2(BORE, 0.0), Vec2(BORE, 9.0), Vec2(0.0, 9.0)),
        )
        val bore = Solids.revolve(half, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0)), 2 * PI, "bore").orThrow()
        val corners = (0..5).map { Vec2(cos(it * PI / 3), sin(it * PI / 3)) * NUT }
        val upright = Solids.extrude(Profile.polygon(corners), Frame(Vec3.ZERO, Vec3.X, Vec3.Y), 9.0, "pocket").orThrow()
        val sides = upright.faces.filter { abs(it.normalAt(it.edges.first().midpoint).z) < HALF }.map { it.name }.toSet()
        val pocket = Shells.draft(upright, sides, LEAN, Frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
        val block = box(Vec3(-10.0, -10.0, -5.0), Vec3(10.0, 10.0, 5.0), "block")
        val body = Booleans.subtract(Booleans.subtract(block, bore).orThrow(), pocket).orThrow()
        val ledge = body.faces.first { face -> face.edges.size == 3 && face.edges.all { it.midpoint.x > NUT - 1.0 } }
        val inside = ledge.edges.first { it.curve is Line }
        val ask = ChamferAsk(body, listOf(inside), emptySet(), Section.Flat(SIZE), "c", Tolerance.DEFAULT)
        val carried = CurvedEnds(CarriedChamferContext(ask, inside, body.facesOn(inside))).reach
        val length = inside.startVertex.position.distanceTo(inside.endVertex.position)
        assertTrue(carried > 0.0 && carried <= length + SIZE, "carried $carried past an edge $length long")
        val made = Blends.chamfer(body, listOf(inside), SIZE, "chamfer").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
        val bevel = made.faces.single { it.name.value.startsWith("chamfer") }
        assertEquals(3, bevel.edges.size)
        assertTrue(made.faces.none { it.name == ledge.name })
        assertTrue(
            bevel.edges.map(Edge::startVertex).all {
                it.position.let { p -> sqrt(p.x * p.x + p.y * p.y) } >
                    BORE - Tolerance.DEFAULT.linear
            },
        )
        assertTrue(body.faces.filter { it !== ledge }.all { was -> made.faces.any { was.name in it.origins } })
    }

    @Test
    fun aFillRunsRoundABossTighterThanItIsDeep() {
        val lean = PI / 18
        val axis = Vec3(0.0, sin(lean), cos(lean))
        val wall = listOf(-APART, 0.0, APART).fold(box(Vec3(-3.0, -4.0, -2.0), Vec3(0.0, 4.0, 5.0), "wall")) { left, y ->
            val boss = Solids.cylinder(BOSS, 6.0, "boss$y", Frame(Vec3.Y * y - axis * 2.0, Vec3.X, axis cross Vec3.X)).orThrow()
            Booleans.union(left, boss).orThrow()
        }
        val body = Booleans.union(wall, box(Vec3(-3.0, -4.0, -4.0), Vec3(4.0, 4.0, 0.0), "plate")).orThrow()
        val foot = body.edges.single { edge ->
            edge.curve !is Line && edge.curve !is Circle && edge.midpoint.distanceTo(Vec3(BOSS, 0.0, 0.0)) < Tolerance.DEFAULT.linear &&
                body.facesOn(edge).any { it.surface is Cylinder }
        }
        val made = Blends.chamfer(body, listOf(foot), SIZE, "chamfer").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
        assertEquals(body.faces.size + 1, made.faces.size)
        val bevel = made.faces.single { face -> body.faces.none { it.name == face.name } }
        assertTrue(bevel.surface is BSplineSurface, "the bevel is a ${bevel.surface::class.simpleName}")
        assertTrue(abs(bevel.surface.signedDistance(Vec3(BOSS + SIZE, 0.0, 0.0))) < Tolerance.DEFAULT.linear)
    }

    @Test
    fun aChamferWiderThanAGrooveIsRoundIsCutAlongHalfOfItsRimAlone() {
        // A round groove runs out through a slanted end, its rim there drawn in two halves.
        val centre = Vec2(0.0, GROOVE * cos(SWEEP))
        val rim = Vec2(GROOVE * sin(SWEEP), 0.0)
        val section = Profile(
            ProfileLoop.Path(
                Vec2(-4.0, -4.0),
                listOf(
                    Segment.LineTo(Vec2(4.0, -4.0)),
                    Segment.LineTo(Vec2(4.0, 0.0)),
                    Segment.LineTo(rim),
                    Segment.ArcTo(rim.copy(x = -rim.x), centre, counterclockwise = false),
                    Segment.LineTo(Vec2(-4.0, 0.0)),
                    Segment.LineTo(Vec2(-4.0, -4.0)),
                ),
            ),
        )
        val bar = Solids.extrude(section, Frame(Vec3.ZERO, Vec3.Y, Vec3.Z), 20.0, "bar").orThrow()
        val square = Profile.polygon(listOf(Vec2(-20.0, -20.0), Vec2(20.0, -20.0), Vec2(20.0, 20.0), Vec2(-20.0, 20.0)))
        val past = Solids.extrude(square, Frame.fromZ(Vec3.X * 10.0, Vec3(cos(PI / 6), 0.0, sin(PI / 6))), 20.0, "past").orThrow()
        val body = halved(Booleans.subtract(bar, past).orThrow())
        val half = body.edges.first { it.curve !is Line && it.midpoint.x > 1.0 }
        val made = Blends.chamfer(body, listOf(half), SIZE, "chamfer").orThrow()
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(body), Tolerance.DEFAULT))
        // The bevel, and the flat end where the other half goes on.
        assertEquals(body.faces.size + 2, made.faces.size)
        // Half a square of the chamfer's size, taken round half the groove by the radius of its own middle.
        val expected = SWEEP * (GROOVE + SIZE / 3) * SIZE * SIZE / 2
        assertEquals(expected, body.properties.volume - made.properties.volume, expected / 20)
    }

    /** [body] with each curved edge drawn as two splines that meet at its middle, as a file writes them. */
    private fun halved(body: Body): Body {
        val halves = body.edges.filter { it.curve !is Line }.associateWith { edge ->
            val middle = Vertex(edge.midpoint)
            val turn = (edge.start + edge.end) / 2
            val first = Triple(edge.start, turn, edge.startVertex to middle)
            listOf(first, Triple(turn, edge.end, middle to edge.endVertex)).map { (from, to, ends) ->
                val curve = edge.curve.asSpline(minOf(from, to), maxOf(from, to), Tolerance.DEFAULT.linear / 10)
                Edge(curve, curve.parameter(ends.first.position), curve.parameter(ends.second.position), ends.first, ends.second)
            }
        }
        return Body(
            body.faces.map { face ->
                val loops = face.loops.map { loop ->
                    Loop(
                        loop.coedges.flatMap { use ->
                            halves[use.edge]?.let { if (use.forward) it else it.asReversed() }?.map { use.copy(edge = it) } ?: listOf(use)
                        },
                    )
                }
                Face(face.surface, face.forward, loops, face.name, face.origins)
            },
        )
    }

    private companion object {
        const val GROOVE = 0.475
        const val SWEEP = 7 * PI / 18
        const val BORE = 7.75
        const val NUT = 7.8
        const val SIZE = 0.5
        const val LEAN = PI / 180
        const val HALF = 0.5
        const val BOSS = 0.15
        const val APART = 0.8
    }
}
