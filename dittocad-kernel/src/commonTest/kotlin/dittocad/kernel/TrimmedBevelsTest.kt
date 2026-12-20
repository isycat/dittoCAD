package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.TrimmedBevels
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class TrimmedBevelsTest {
    private val width = 4.0
    private val length = 3.0
    private val move = 0.5

    private fun line(a: Vertex, b: Vertex): Coedge {
        val d = b.position - a.position
        return Coedge(Edge(Line(a.position, d.normalized()), 0.0, d.length, a, b), true)
    }

    private fun blank(): Body {
        val start = Vec2(width, 0.0)
        val sides = listOf(
            Segment.LineTo(Vec2(0.0, 0.0)),
            Segment.ArcTo(Vec2(-1.0, 1.0), Vec2(0.0, 1.0), false),
            Segment.LineTo(Vec2(-2.0, 1.0)),
            Segment.LineTo(Vec2(-2.0, -0.5)),
            Segment.LineTo(Vec2(-0.5, -1.0)),
            Segment.LineTo(Vec2(width + 0.5, -1.0)),
            Segment.LineTo(Vec2(width + 2.0, -0.5)),
            Segment.LineTo(Vec2(width + 2.0, 1.0)),
            Segment.LineTo(Vec2(width + 1.0, 1.0)),
            Segment.ArcTo(start, Vec2(width, 1.0), false),
        )
        val solid = Solids.extrude(Profile(ProfileLoop.Path(start, sides)), Frame.WORLD, length, "bar").orThrow()
        val faces = solid.faces.flatMap { face ->
            val zs = face.edges.map { it.midpoint.z }.distinct()
            if (zs.size == 1) split(face) else listOf(face)
        }
        return Body(faces)
    }

    private fun split(face: Face): List<Face> {
        val rim = face.loops.single().coedges
        val i = rim.indexOfFirst { it.edge.midpoint.y == 0.0 }
        val run = rim.drop(i) + rim.take(i)
        val j = run.indexOfFirst { it.edge.midpoint.y == -1.0 }
        val upper = run.first()
        val lower = run[j]
        val a = line(upper.endVertex, lower.startVertex)
        val b = line(lower.endVertex, upper.startVertex)
        val knots = listOf(0.0, 0.0, 1.0, 1.0)
        val rows = listOf(upper, lower.reversed()).map { listOf(it.startVertex.position, it.endVertex.position) }
        val patch = BSplineSurface(1, 1, knots, knots, rows)
        val central = Face(patch, false, listOf(Loop(listOf(upper, a, lower, b))), face.name)
        fun cheek(path: List<Coedge>, id: String) = Face(face.surface, face.forward, listOf(Loop(path)), FaceName(face.name.value + id))
        return listOf(
            central,
            cheek(run.subList(1, j) + a.reversed(), "-left"),
            cheek(run.drop(j + 1) + b.reversed(), "-right"),
        )
    }

    @Test
    fun twoTangenciesAndTwoRuledEndsLeaveAnExactSlot() {
        val blank = blank()
        val before = checkedProperties(blank).volume
        val face = blank.faces.single { it.edges.all { e -> e.midpoint.y == 0.0 } }
        val made = assertNotNull(TrimmedBevels(blank, face, Tolerance.DEFAULT).moved(-move))
        assertNear(before - width * length * move, checkedProperties(made).volume)
        assertEquals(blank.faces.size + 2, made.faces.size)
        fun visits(count: Int): Int {
            val others = (1..count).flatMap { box(1.0, 1.0, 1.0, Vec3.X * (100.0 * it), "far$it").faces }
            val model = Body(blank.faces + others)
            var seen = 0
            val change = TrimmedBevels(model, face, Tolerance.DEFAULT) { edge ->
                seen++
                model.facesOn(edge)
            }
            val result = assertNotNull(change.moved(-move))
            assertSame(others.last(), result.faceCalled(others.last().name))
            return seen
        }
        assertEquals(visits(10), visits(1000))
    }
}
