package dittocad.kernel

import dittocad.kernel.boolean.supportsApart
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.orFail
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Surface
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Loop
import dittocad.kernel.topology.Vertex
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RadialBoundsParityTest {
    private val reach = 1e-4

    private fun boxFace(origin: Vec3, size: Vec3): Face =
        Solids.box(size, "b", Frame(origin, Vec3.X, Vec3.Y), Tolerance.DEFAULT).orFail().faces.first()

    private fun lineEdge(a: Vec3, b: Vec3): Edge {
        val dir = (b - a).normalized()
        return Edge(Line(a, dir), 0.0, a.distanceTo(b), Vertex(a), Vertex(b))
    }

    private fun circleEdge(frame: Frame, radius: Double): Edge {
        val p = frame.origin + frame.x * radius
        val v = Vertex(p)
        return Edge(Circle(frame, radius), 0.0, 2 * PI, v, v)
    }

    private fun faceOn(surface: Surface, min: Vec3, max: Vec3): Face {
        val v0 = Vertex(Vec3(min.x, min.y, min.z))
        val v1 = Vertex(Vec3(max.x, min.y, min.z))
        val v2 = Vertex(Vec3(max.x, max.y, max.z))
        val v3 = Vertex(Vec3(min.x, max.y, max.z))
        fun seg(a: Vertex, b: Vertex) =
            Coedge(Edge(Line(a.position, (b.position - a.position).normalized()), 0.0, a.position.distanceTo(b.position), a, b), true)
        return Face(surface, true, listOf(Loop(listOf(seg(v0, v1), seg(v1, v2), seg(v2, v3), seg(v3, v0)))), FaceName("f"))
    }

    @Test
    fun planeCylinderConeAndTorusFacePairsMatchGeometry() {
        val unit = Vec3(1.0, 1.0, 1.0)
        val two = Vec3(2.0, 2.0, 2.0)
        val tilted = Frame.fromZ(Vec3.ZERO, unit.normalized())
        val planeFace = faceOn(Plane(tilted), Vec3(-5.0, -5.0, -5.0), Vec3(5.0, 5.0, 5.0))
        val farCorner = boxFace(Vec3(2.0, 2.0, 2.0), unit)
        val nearOrigin = boxFace(Vec3(-0.5, -0.5, -0.5), unit)
        assertTrue(supportsApart(planeFace, farCorner, reach))
        assertFalse(supportsApart(planeFace, nearOrigin, reach))

        val cylFace = faceOn(Cylinder(Frame.WORLD, 5.0), Vec3(-6.0, -6.0, 0.0), Vec3(6.0, 6.0, 10.0))
        val insideAxis = boxFace(Vec3(-1.0, -1.0, 1.0), two)
        val crossingWall = boxFace(Vec3(4.0, -1.0, 1.0), two)
        assertTrue(supportsApart(cylFace, insideAxis, reach))
        assertFalse(supportsApart(cylFace, crossingWall, reach))

        val coneFace = faceOn(Cone(Frame.WORLD, 5.0, 0.5), Vec3(-10.0, -10.0, 0.0), Vec3(10.0, 10.0, 10.0))
        val insideCone = boxFace(Vec3(-0.5, -0.5, 4.0), unit)
        val onCone = boxFace(Vec3(6.5, -0.5, 4.0), unit)
        assertTrue(supportsApart(coneFace, insideCone, reach))
        assertFalse(supportsApart(coneFace, onCone, reach))

        val torusFace = faceOn(Torus(Frame.WORLD, 10.0, 2.0), Vec3(-13.0, -13.0, -3.0), Vec3(13.0, 13.0, 3.0))
        val insideHole = boxFace(Vec3(0.0, 0.0, 0.0), Vec3(4.0, 4.0, 2.0))
        val onRing = boxFace(Vec3(10.0, 0.0, 0.0), two)
        assertTrue(supportsApart(torusFace, insideHole, reach))
        assertFalse(supportsApart(torusFace, onRing, reach))
    }

    @Test
    fun lineAndCircleEdgesAgainstFacesMatchGeometry() {
        val cube = Solids.box(Vec3(4.0, 4.0, 4.0), "c", Frame.WORLD, Tolerance.DEFAULT).orFail()
        val top = cube.faces.first { (it.surface as Plane).frame.z.z > 0.5 }
        val topZ = (top.surface as Plane).frame.origin.z

        val diagonalMiss = lineEdge(Vec3(-2.0, -2.0, topZ + 2.0), Vec3(6.0, 6.0, topZ + 2.0))
        val diagonalHit = lineEdge(Vec3(-2.0, -2.0, topZ), Vec3(2.0, 2.0, topZ))
        assertTrue(supportsApart(diagonalMiss, top, reach))
        assertFalse(supportsApart(diagonalHit, top, reach))

        val highCircle = circleEdge(Frame(Vec3(0.0, 0.0, topZ + 2.0), Vec3.X, Vec3.Y), 1.5)
        val wideCircle = circleEdge(Frame(Vec3(0.0, 0.0, topZ), Vec3.X, Vec3.Y), 10.0)
        val onCircle = circleEdge(Frame(Vec3(0.0, 0.0, topZ), Vec3.X, Vec3.Y), 1.5)
        assertTrue(supportsApart(highCircle, top, reach))
        assertTrue(supportsApart(wideCircle, top, reach))
        assertFalse(supportsApart(onCircle, top, reach))
    }
}
