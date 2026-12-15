package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.CheckWork
import dittocad.kernel.check.area
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.construct.coneSections
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.IntersectionCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.TWO_PI
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.circleThrough
import dittocad.kernel.geometry.wrapped
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ConeSectionsTest {
    private fun slotted(): Body {
        val profile = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(4.8, 0.0), Vec2(5.0, 0.2), Vec2(5.0, 2.0), Vec2(0.0, 2.0)))
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val blank = Solids.revolve(profile, Frame.WORLD, axis, TWO_PI, "blank").orThrow()
        val frame = Frame(Vec3(4.5, -1.0, 0.0), Vec3.X, Vec3.Y)
        val slot = Solids.box(Vec3(2.0, 4.0, 3.0), "slot", frame).orThrow()
        return Booleans.subtract(blank, slot).orThrow()
    }

    private fun Body.withCircularArc(edge: Edge): Body {
        val p = edge.startVertex
        val q = edge.endVertex
        val circle = circleThrough(p.position, edge.midpoint, q.position)
        val start = circle.parameter(p.position)
        val arc = Edge(circle, start, wrapped(circle.parameter(q.position), start, TWO_PI), p, q)
        val changed = facesOn(edge).associateWith { face ->
            val loops = face.loops.map { loop ->
                Loop(loop.coedges.map { if (it.edge === edge) Coedge(arc, it.forward) else it })
            }
            listOf(face.withLoops(loops))
        }
        return carriedBody(this, changed, emptyList())
    }

    @Test
    fun aPlaneCutsTheConeBetweenTheSameVerticesAtEitherScale() {
        val exact = slotted()
        val section = exact.edges.first { edge -> edge.curve is IntersectionCurve && exact.facesOn(edge).any { it.surface is Cone } }
        val wall = exact.facesOn(section).single { it.surface is Plane }
        val source = exact.withCircularArc(section)
        val counts = listOf(10, 1000).map { count ->
            val boxes = (1..count).flatMap { index ->
                val frame = Frame(Vec3.Z * (10.0 * index), Vec3.X, Vec3.Y)
                Solids.box(Vec3(1.0, 1.0, 1.0), "box$index", frame).orThrow().faces
            }
            val body = Body(source.faces + boxes)
            val seed = assertNotNull(body.faceCalled(wall.name))
            val before = CheckWork.faces
            val result = assertNotNull(body.coneSections(seed, -0.5, Tolerance.DEFAULT))
            val checked = CheckWork.faces - before
            assertTrue(checked > 0)
            assertTrue(BodyCheck.findings(result).isEmpty())
            val fitted = assertNotNull(result.faceCalled(wall.name))
            assertEquals(wall.area(), fitted.area(), Tolerance.DEFAULT.linear * section.bounds.size.length)
            val edge = fitted.edges.single { it.curve is IntersectionCurve }
            assertEquals(setOf(section.startVertex, section.endVertex), setOf(edge.startVertex, edge.endVertex))
            assertEquals(boxes.last(), result.faceCalled(boxes.last().name))
            checked
        }
        assertEquals(counts.first(), counts.last())
    }
}
