package dittocad.viewport

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Segment
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.MovedCopies
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A part placed away from the origin and turned answers, through its keys, what the same part at the origin answers,
 * carried by the placement; and reading it so copies nothing of its solid.
 */
class PlacedKeysTest {
    // A block whose top edge bulges along a cubic: flat faces, and a side and edges that are no plane or line.
    private val solid: Body = Solids.extrude(
        Profile(
            ProfileLoop.Path(
                Vec2(0.0, 0.0),
                listOf(
                    Segment.LineTo(Vec2(40.0, 0.0)),
                    Segment.LineTo(Vec2(40.0, 30.0)),
                    Segment.CurveTo(Vec2(0.0, 30.0), cubic(Vec2(40.0, 30.0), Vec2(28.0, 38.0), Vec2(12.0, 34.0), Vec2(0.0, 30.0))),
                    Segment.LineTo(Vec2(0.0, 0.0)),
                ),
            ),
        ),
        Frame.WORLD,
        10.0,
        "block",
    ).orThrow()

    private val mesh = Tessellator().mesh(solid).orThrow()
    private val grey = Rgb(150, 160, 175)
    private val placement = Transform.rotation(Vec3(1.0, 2.0, 3.0), TURN, Vec3(4.0, -5.0, 6.0)) after
        Transform.translation(Vec3(120.0, -40.0, 75.0))
    private val atOrigin = Scene(listOf(SceneBody("block", solid, mesh, grey)))
    private val placed = Scene(listOf(SceneBody("block", solid, mesh, grey, placement = placement)))

    @Test
    fun aPlacedPartsFacesAnswerAsTheSamePartAtTheOriginCarriedByItsPlacement() {
        val (copied, nets) = MovedCopies.moved to MovedCopies.nets
        assertTrue(solid.faces.any { it.surface !is Plane }, "a face of the block lies on no plane")
        for ((here, there) in atOrigin.faces.zip(placed.faces)) {
            assertEquals(here, there, "the same face, wherever it is drawn")
            val middle = here.face.bounds.center.let(here::nearest)
            near(placement.point(middle), there.nearest(placement.point(middle)), "the nearest point")
            near(placement.direction(here.normalAt(middle)), there.normalAt(placement.point(middle)), "the normal")
            assertEquals(here.signedDistance(middle + Vec3.Z), there.signedDistance(placement.point(middle + Vec3.Z)), ON, "how far")
            near(middle, there.inPart(placement.point(middle)), "back in the part")
            here.plane?.let { plane ->
                val moved = assertNotNull(there.plane, "a plane where drawn")
                near(placement.point(plane.frame.origin), moved.frame.origin, "the plane's origin")
                near(placement.direction(plane.frame.z), moved.frame.z, "the plane's normal")
            }
            assertEquals(here.shape, there.shape, "the same kind of surface")
        }
        assertEquals(0L, MovedCopies.moved - copied, "no surface or curve of the solid moved")
        assertEquals(0L, MovedCopies.nets - nets, "no net copied")
    }

    @Test
    fun aPlacedPartsEdgesAndVerticesAnswerWhereTheyAreDrawn() {
        val nets = MovedCopies.nets
        val faces = solid.faces.map { it.name }.toSet()
        for (edge in solid.edges) {
            val (here, there) = atOrigin.keyOf("block", edge, faces) to placed.keyOf("block", edge, faces)
            assertEquals(here, there, "the same edge, wherever it is drawn")
            val t = (edge.start + edge.end) / 2.0
            near(placement.point(here.pointAt(t)), there.pointAt(t), "a point of it")
            near(placement.direction(here.derivativeAt(t)), there.derivativeAt(t), "its way")
            assertEquals(t, there.parameterOf(there.pointAt(t)), ON, "the parameter of a point of it")
            near(placement.point(here.midpoint), there.midpoint, "its middle")
            near(placement.point(here.startPosition), there.startPosition, "its start")
        }
        for (vertex in solid.vertices) {
            val there = placed.keyOf("block", vertex, faces)
            near(placement.point(vertex.position), there.position, "where it is drawn")
            assertEquals(vertex.position, there.inPart(), "where the part holds it, exactly")
        }
        assertEquals(0L, MovedCopies.nets - nets, "no net copied")
    }

    @Test
    fun aPickedFaceOfAPlacedPartAnswersWhereItWasPicked() {
        val nets = MovedCopies.nets
        val top = solid.faces.filter { it.surface is Plane }.maxBy { it.bounds.min.z }
        val above = placement.point(top.bounds.center + Vec3(0.0, 0.0, FAR))
        val ray = Ray(above, placement.direction(Vec3(0.0, 0.0, -1.0)))
        val (picked, along) = assertNotNull(Picking(placed).hitAt(ray), "the top face is met")
        assertEquals(top, picked.face, "the top face")
        val hit = ray.origin + ray.direction * along
        near(placement.direction(Vec3.Z), picked.normalAt(hit), "its normal where it was met")
        val exact = assertNotNull(pickExact(placed, ray), "met on its exact geometry")
        near(placement.direction(Vec3.Z), exact.normalAt(hit), "and so its normal")
        assertEquals(0L, MovedCopies.nets - nets, "no net copied")
    }

    @Test
    fun aPartDrawnAfterTheOneEditedAnswersWhereTheEditedPartsFrameDrawsIt() {
        val seen = Transform.rotation(Vec3.Z, TURN) after Transform.translation(Vec3(-10.0, 3.0, 0.0))
        val after = SceneBodies(listOf(SceneBody("block", solid, mesh, grey, placement = placement)))
        val editing = Scene(emptyList(), after, seen)
        val drawn = seen after placement
        for ((here, there) in atOrigin.faces.zip(editing.faces)) {
            val middle = here.face.bounds.center.let(here::nearest)
            near(drawn.direction(here.normalAt(middle)), there.normalAt(drawn.point(middle)), "the normal")
        }
        // A key held through a drag answers where the scene now draws its part, once found there again.
        val moved = Scene(listOf(SceneBody("block", solid, mesh, grey, placement = Transform.translation(Vec3.X))))
        val held = placed.faces.first()
        val now = assertNotNull(moved.current(held))
        assertEquals(held, now, "the same face")
        near(held.face.bounds.center + Vec3.X, now.drawnAt(held.face.bounds.center), "where it is now drawn")
    }

    private fun near(expected: Vec3, actual: Vec3, what: String) =
        assertTrue(expected.distanceTo(actual) <= ON, "$what: $expected, not $actual")

    private fun cubic(vararg through: Vec2) =
        BSplineCurve(3, listOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0), through.map { Vec3(it.x, it.y, 0.0) })

    private companion object {
        const val TURN = 0.7
        const val ON = 1e-9
        const val FAR = 100.0
    }
}
