package dittocad.kernel

import dittocad.kernel.blend.Ending
import dittocad.kernel.blend.SmoothRun
import dittocad.kernel.blend.TouchingMitre
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.LOOSEST_FIT
import dittocad.kernel.topology.Vertex
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * Two fillets of one radius meeting at a corner of a solid a file laid: its faces and edges fit each other as nearly as
 * its writer put them, a few millionths of a millimetre, and the fillets join across them all the same.
 */
class BlendJointsOnFiledFacesTest {
    /** A plate whose wall runs on into the round of its corner: the top, the wall, the round, and the corner they share. */
    private val plate: Body = run {
        val outline = ProfileLoop.Path(
            Vec2(0.0, 0.0),
            listOf(
                Segment.LineTo(Vec2(WIDE, 0.0)),
                Segment.LineTo(Vec2(WIDE, DEEP - CORNER)),
                Segment.ArcTo(Vec2(WIDE - CORNER, DEEP), Vec2(WIDE - CORNER, DEEP - CORNER), true),
                Segment.LineTo(Vec2(0.0, DEEP)),
                Segment.LineTo(Vec2(0.0, 0.0)),
            ),
        )
        Solids.extrude(Profile(outline), Frame.WORLD, HIGH, "p").orThrow()
    }
    private val top = flatThrough(Vec3(1.0, 1.0, HIGH))
    private val wall = flatThrough(Vec3(WIDE, 1.0, 1.0))
    private val back = flatThrough(Vec3(1.0, 0.0, 1.0))
    private val round = plate.faces.single { it.surface is Cylinder }

    private fun flatThrough(p: Vec3): Face = plate.faces.single { it.surface is Plane && abs(it.surface.signedDistance(p)) < 1e-9 }

    private fun between(a: Face, b: Face): Edge = a.edges.single { it in b.edges }

    private fun vertexOf(vararg faces: Face): Vertex =
        plate.vertices.single { v -> faces.all { face -> face.edges.any { it.startVertex === v || it.endVertex === v } } }

    private val tube = Cylinder(Frame.fromZ(Vec3(WIDE - RADIUS, 0.0, HIGH - RADIUS), Vec3(0.0, 1.0, 0.0)), RADIUS)

    /** The fillet along the wall's top: its contacts a radius in from the edge, on the top and down the wall. */
    private fun alongWall() = Ending(
        between(top, wall),
        top,
        wall,
        { face ->
            val across = if (face === top) Vec3(WIDE - RADIUS, 0.0, HIGH) else Vec3(WIDE, 0.0, HIGH - RADIUS)
            Line(across, Vec3(0.0, 1.0, 0.0))
        },
        tube,
        RADIUS,
    )

    /** The fillet round the corner's top, its contact on the round [low] below where a ball rolled on from the wall touches it. */
    private fun roundCorner(low: Double): Ending {
        val centre = Vec3(WIDE - CORNER, DEEP - CORNER, HIGH)
        val contact: (Face) -> Curve = { face ->
            if (face === top) {
                Circle(Frame.fromZ(centre, Vec3(0.0, 0.0, 1.0)), CORNER - RADIUS)
            } else {
                Circle(Frame.fromZ(centre - Vec3(0.0, 0.0, RADIUS + low), Vec3(0.0, 0.0, 1.0)), CORNER)
            }
        }
        return Ending(between(top, round), top, round, contact, tube, RADIUS)
    }

    private fun run(low: Double) = SmoothRun(
        vertexOf(top, wall, round),
        alongWall(),
        roundCorner(low),
        ::between,
        { FaceName("corner") },
        Tolerance.DEFAULT,
    ).joint()

    @Test
    fun filletsWhoseContactsPassEachOtherByLessThanCanBeKeptAreOneRun() {
        assertNotNull(run(0.0), "contacts that meet")
        val joint = assertNotNull(run(PARTED), "contacts a file's faces part by $PARTED mm")
        // The joint's vertex on the wall lies as loosely on the second fillet as its contact passes it.
        assertEquals(PARTED, joint.loose.values.max(), 1e-9)
        assertNull(run(2 * LOOSEST_FIT), "contacts further apart than a size that is kept are no run")
    }

    /** The fillet along the back wall's top, as [alongWall] along its own. */
    private fun alongBack() = Ending(
        between(top, back),
        top,
        back,
        { face ->
            val across = if (face === top) Vec3(0.0, RADIUS, HIGH) else Vec3(0.0, 0.0, HIGH - RADIUS)
            Line(across, Vec3(1.0, 0.0, 0.0))
        },
        Cylinder(Frame.fromZ(Vec3(0.0, RADIUS, HIGH - RADIUS), Vec3(1.0, 0.0, 0.0)), RADIUS),
        RADIUS,
    )

    /**
     * The edge down the corner between the two walls as a file fitted it: an arc so wide that it is all but the line,
     * touching it at the top, [stray] out of the wall's plane.
     */
    private fun fitted(stray: Double): Edge {
        val true0 = between(wall, back)
        val corner = vertexOf(top, wall, back)
        val foot = if (true0.startVertex === corner) true0.endVertex else true0.startVertex
        val arc = Circle(Frame(corner.position + Vec3(stray, FITTED, 0.0), Vec3(0.0, -1.0, 0.0), Vec3(0.0, 0.0, -1.0)), FITTED)
        return Edge(arc, 0.0, HIGH / FITTED, corner, foot)
    }

    private fun mitre(stray: Double, told: Double) = outcomeOf {
        val edge = fitted(stray)
        TouchingMitre(vertexOf(top, wall, back), alongWall(), alongBack(), { _, _ -> edge }, Tolerance.DEFAULT) { told }.joint()
    }

    @Test
    fun aMitreMeetsTheEdgeBetweenItsWallsAsNearlyAsAFileLaidIt() {
        assertIs<Outcome.Done<*>>(mitre(0.0, 0.0), "an edge that lies on its faces")
        assertIs<Outcome.Done<*>>(mitre(STRAY, 2 * STRAY), "an edge a file laid $STRAY mm off its face, known to lie so")
        assertIs<Outcome.Failed>(mitre(STRAY, 0.0), "an edge off its face that should lie on it")
    }

    private companion object {
        const val WIDE = 40.0
        const val DEEP = 30.0
        const val HIGH = 15.0
        const val CORNER = 6.0
        const val RADIUS = 2.0
        const val PARTED = 5e-6
        const val STRAY = 1e-5
        const val FITTED = 1e8
    }
}
