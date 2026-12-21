package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.CurvedRoundWedge
import dittocad.kernel.construct.Rounds
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Ellipse
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * [CurvedRoundWedge.removed] on cylindrical fillets meeting slanted non-planar end faces: convex fillets clip at their
 * slanted [Ellipse] end edges without overhanging, and concave fillets extend past slanted [BSplineSurface] end faces
 * with no stray end caps left behind.
 */
class CurvedRoundWedgeEndClipTest {
    private val slant = PI / 6.0

    private fun slantedCut(body: Body, cutOrigin: Vec3, normal: Vec3, name: String): Body {
        val frame = Frame.fromZ(cutOrigin, normal.normalized())
        val boxFrame = Frame(frame.origin - frame.x * 40.0 - frame.y * 40.0, frame.x, frame.y)
        val cutter = Solids.box(Vec3(80.0, 80.0, 40.0), name, boxFrame).orThrow()
        return Booleans.subtract(body, cutter).orThrow()
    }

    private fun Body.withPlaneAsBSpline(match: (Face) -> Boolean): Body = Body(
        faces.map { face ->
            val plane = face.surface as? Plane
            if (plane == null || !match(face)) {
                face
            } else {
                val extent = 60.0
                val o = plane.frame.origin
                val u = plane.frame.x * extent
                val v = plane.frame.y * extent
                val grid = listOf(listOf(o - u - v, o - u + v), listOf(o + u - v, o + u + v))
                val spline = BSplineSurface(1, 1, listOf(0.0, 0.0, 1.0, 1.0), listOf(0.0, 0.0, 1.0, 1.0), grid)
                Face(spline, face.forward, face.loops, face.name, face.origins)
            }
        },
    )

    @Test
    fun convexFilletEndingOnSlantedEllipseLeavesNoOverhang() {
        val raw = box(20.0, 20.0, 20.0, name = "block")
        val cutNormal = Vec3(sin(slant), 0.0, -cos(slant))
        val cutAt = Vec3(10.0, 10.0, 4.0)
        val sharpExpected = slantedCut(raw, cutAt, cutNormal, "cut")
        val edge = raw.edges.single { e ->
            abs(e.midpoint.x - 20.0) < 1e-6 && abs(e.midpoint.y - 20.0) < 1e-6
        }
        val filleted = Blends.fillet(raw, listOf(edge), 2.0, "fillet").orThrow()
        val slanted = slantedCut(filleted, cutAt, cutNormal, "cut")
            .withPlaneAsBSpline { it.name.value.startsWith("cut.") }
        val round = Rounds.withSwept(slanted).single { slanted.faceCalled(it.face)?.surface is Cylinder }
        val filletFace = slanted.faceCalled(round.face)!!
        assertTrue(filletFace.edges.any { it.curve is Ellipse }, "slanted cut meets cylindrical fillet in an ellipse")

        val removed = CurvedRoundWedge.removed(slanted, listOf(round), Tolerance.DEFAULT)
        assertNotNull(removed, "convex cylinder wedge clipped at ellipse end removes cleanly")
        assertTrue(removed.faces.none { it.name.value.startsWith(CurvedRoundWedge.PREFIX) }, "no stray cround faces")
        assertTrue(BodyCheck.findingsSince(removed, listOf(slanted), Tolerance.DEFAULT).isEmpty(), "sound body")
        assertNear(checkedProperties(sharpExpected).volume, checkedProperties(removed).volume, 1e-4)
    }

    @Test
    fun concaveFilletEndingOnSlantedBSplineExtendsWithoutStrayCap() {
        val base = box(20.0, 20.0, 20.0, name = "base")
        val cutout = box(10.0, 10.0, 24.0, Vec3(10.0, 10.0, -2.0), "cutout")
        val lBlock = Booleans.subtract(base, cutout).orThrow()
        val cutNormal = Vec3(sin(slant), 0.0, cos(slant))
        val cutAt = Vec3(10.0, 10.0, 14.0)
        val sharpExpected = slantedCut(lBlock, cutAt, cutNormal, "topcut")
        val insideEdge = lBlock.edges.single { e ->
            abs(e.midpoint.x - 10.0) < 1e-6 && abs(e.midpoint.y - 10.0) < 1e-6
        }
        val filleted = Blends.fillet(lBlock, listOf(insideEdge), 2.0, "fillet").orThrow()
        val slanted = slantedCut(filleted, cutAt, cutNormal, "topcut")
            .withPlaneAsBSpline { it.name.value.startsWith("topcut.") }
        val round = Rounds.withSwept(slanted).single { slanted.faceCalled(it.face)?.surface is Cylinder }

        val removed = CurvedRoundWedge.removed(slanted, listOf(round), Tolerance.DEFAULT)
        assertNotNull(removed, "concave cylinder wedge extends past slanted BSpline end cleanly")
        assertTrue(removed.faces.none { it.name.value.startsWith(CurvedRoundWedge.PREFIX) }, "no stray cround end caps")
        assertTrue(BodyCheck.findingsSince(removed, listOf(slanted), Tolerance.DEFAULT).isEmpty(), "sound body")
        assertNear(checkedProperties(sharpExpected).volume, checkedProperties(removed).volume, 1e-4)
    }
}
