package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.blend.CarriedCut
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.boolean.withSplitEdgesJoined
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Axis2
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Concave end overhang trimming, collinear straight-run framing, closed revolved-ring fillets past narrow shoulders,
 * obtuse-corner chain lifts, split curved pipe joins, shared-face taken lumps, and zero-span line join guards.
 */
class BlendEndAndRingTest {
    @Test
    fun aConcaveFilletOverhangingATangentRoundTrimsCleanlyWithoutShallowCrease() {
        val outline = Profile.polygon(
            listOf(
                Vec2(0.0, 0.0),
                Vec2(10.0, 0.0),
                Vec2(10.0, 8.8),
                Vec2(5.0, 8.8),
                Vec2(5.0, 10.0),
                Vec2(0.0, 10.0),
            ),
        )
        val plate = Solids.extrude(outline, Frame.WORLD, 4.0, "plate").orThrow()
        val topRim = plate.edges.single { e ->
            e.curve is Line && e.midpoint.y > 9.9 && e.midpoint.z > 3.9
        }
        val rounded = Blends.fillet(plate, listOf(topRim), 1.0, "rim").orThrow()
        val concaveEdge = rounded.edges.single { e ->
            e.curve is Line && abs(e.midpoint.x - 5.0) < 0.05 && abs(e.midpoint.y - 8.8) < 0.05
        }
        val filleted = Blends.fillet(rounded, listOf(concaveEdge), 0.5, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "overhang-trimmed concave fillet is valid")
        assertTrue(checkedProperties(filleted).volume > checkedProperties(rounded).volume, "concave fillet adds material")
        assertFalse(CarriedCut.hasNewShallowAngle(rounded, filleted), "no shallow shelf crease left over the tangent cylinder")
    }

    @Test
    fun subtractSeeingTakenReportsTakenWhenToolSharesTargetFaces() {
        val block = box(10.0, 10.0, 10.0, Vec3.ZERO, "block")
        val corner = box(3.0, 4.0, 5.0, Vec3.ZERO, "corner")
        val (cut, taken) = Booleans.subtractSeeingTaken(block, corner).orThrow()
        assertEquals(emptyList(), BodyCheck.findings(cut), "cut body is valid")
        assertTrue(taken.isNotEmpty(), "taken lumps include shared-face subtraction")
        val takenVolume = taken.sumOf { checkedProperties(it).volume }
        assertNear(3.0 * 4.0 * 5.0, takenVolume, 1e-6, "taken volume matches corner box")
    }

    @Test
    fun aCollinearStraightRunWithAStoppedPieceFilletsCleanly() {
        val base = box(20.0, 10.0, 6.0, Vec3.ZERO, "base")
        val notch = box(4.0, 4.0, 8.0, Vec3(8.0, -1.0, -1.0), "notch")
        val notched = Booleans.subtract(base, notch).orThrow()
        val endRim = notched.edges.single { e ->
            e.curve is Line && e.midpoint.x > 19.5 && e.midpoint.z > 5.5
        }
        val withArc = Blends.fillet(notched, listOf(endRim), 1.5, "end").orThrow()
        val frontTop = withArc.edges.filter { e ->
            e.curve is Line && abs(e.midpoint.y) < 0.05 && abs(e.midpoint.z - 6.0) < 0.05
        }
        assertEquals(2, frontTop.size, "two collinear straight pieces separated by the notch")
        val filleted = Blends.fillet(withArc, frontTop, 0.5, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "collinear run with stopped piece is valid")
        assertTrue(checkedProperties(filleted).volume < checkedProperties(withArc).volume, "fillet removes material")
    }

    @Test
    fun aClosedCircularRimPastANarrowShoulderFilletsOntoTheShaft() {
        val shaft = Solids.cylinder(5.5, 20.0, "shaft", Frame.WORLD).orThrow()
        val collar = Solids.cylinder(6.0, 10.0, "collar", Frame(Vec3(0.0, 0.0, 10.0), Vec3.X, Vec3.Y)).orThrow()
        val stepped = Booleans.union(shaft, collar).orThrow()
        val shoulderRim = stepped.edges.single { e ->
            e.isClosed && e.midpoint.z in 9.9..10.1 &&
                stepped.facesOn(e).any { it.surface is Cylinder && (it.surface as Cylinder).radius > 5.8 }
        }
        val filleted = Blends.fillet(stepped, listOf(shoulderRim), 1.0, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "closed rim fillet past narrow shoulder is valid")
        assertTrue(checkedProperties(filleted).volume < checkedProperties(stepped).volume, "convex rim fillet removes material")
    }

    @Test
    fun anObtuseDraftedRimChainWithLargeRadiusFilletsWithoutFoldingTheBore() {
        val profile = Profile(
            ProfileLoop.Path(
                Vec2(3.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(10.0, 0.0)),
                    Segment.LineTo(Vec2(10.0, 10.0)),
                    Segment.LineTo(Vec2(4.0, 10.0)),
                    Segment.LineTo(Vec2(3.0, 8.0)),
                    Segment.LineTo(Vec2(3.0, 0.0)),
                ),
            ),
        )
        val axis = Axis2(Vec2(0.0, 0.0), Vec2(0.0, 1.0))
        val ring = Solids.revolve(profile, Frame(Vec3.ZERO, Vec3.X, Vec3.Z), axis, 2 * PI, "ring").orThrow()
        val rim = ring.edges.single { e -> e.isClosed && e.midpoint.z in 7.9..8.1 }
        // Radius 4.5 exceeds the 3.0 mm inner bore radius, while the obtuse corner height stays well within it.
        val filleted = Blends.fillet(ring, listOf(rim), 4.5, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "obtuse drafted rim fillet is valid")
        assertTrue(checkedProperties(filleted).volume < checkedProperties(ring).volume, "fillet removes material")
    }

    @Test
    fun aSplitCurvedPipeEdgeFilletsAcrossItsMidVertex() {
        val main = Solids.cylinder(8.0, 30.0, "main", Frame(Vec3(0.0, 0.0, -15.0), Vec3.X, Vec3.Y)).orThrow()
        val branch = Solids.cylinder(4.0, 20.0, "branch", Frame(Vec3(0.0, 0.0, 0.0), Vec3.Y, Vec3.Z)).orThrow()
        val tee = Booleans.union(main, branch).orThrow()
        val saddleEdges = tee.edges.filter { e ->
            val faces = tee.facesOn(e)
            faces.size == 2 && faces.all { it.surface is Cylinder }
        }
        assertTrue(saddleEdges.isNotEmpty(), "saddle intersection edges exist")
        val filleted = Blends.fillet(tee, saddleEdges, 0.5, "f").orThrow()
        assertEquals(emptyList(), BodyCheck.findings(filleted), "fillet along curved saddle edge is valid")
        assertTrue(checkedProperties(filleted).volume > checkedProperties(tee).volume, "concave saddle fillet adds material")
    }

    @Test
    fun joiningCollinearEdgesSkipsZeroLengthFoldedLine() {
        val planeA = Plane(Frame.WORLD)
        val planeB = Plane(Frame(Vec3.ZERO, Vec3.X, Vec3.Z))
        val v0 = Vertex(Vec3(0.0, 0.0, 0.0))
        val v1 = Vertex(Vec3(5.0, 0.0, 0.0))
        val v2 = Vertex(Vec3(0.0, 0.0, 0.0))
        val e1 = Edge(Line(Vec3.ZERO, Vec3.X), 0.0, 5.0, v0, v1)
        val e2 = Edge(Line(Vec3(5.0, 0.0, 0.0), -Vec3.X), 0.0, 5.0, v1, v2)
        val faceA = Face(planeA, true, listOf(Loop(listOf(Coedge(e1, true), Coedge(e2, true)))), FaceName("a"))
        val faceB = Face(planeB, true, listOf(Loop(listOf(Coedge(e2, false), Coedge(e1, false)))), FaceName("b"))
        val joined = Body(listOf(faceA, faceB)).withSplitEdgesJoined(Tolerance.DEFAULT)
        assertEquals(2, joined.faces.size, "zero-span folded collinear line join is skipped instead of throwing")
    }
}
