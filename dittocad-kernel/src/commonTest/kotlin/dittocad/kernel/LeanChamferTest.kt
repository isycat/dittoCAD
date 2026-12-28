package dittocad.kernel

import dittocad.kernel.blend.BlendCorner
import dittocad.kernel.blend.Blends
import dittocad.kernel.check.CheckWork
import dittocad.kernel.construct.LoftSection
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LeanChamferTest {
    private val top = FaceName("post.end")

    private fun post(inset: Double): Body {
        val low = LoftSection.Planar(Profile.rectangle(90.0, 60.0, Vec2(0.0, 0.0)), Frame.WORLD)
        val shape = Profile.rectangle(78.0, 60.0 - 2 * inset, Vec2(6.0, inset))
        val high = LoftSection.Planar(shape, Frame.WORLD.copy(origin = Vec3.Z * 24.0))
        val tapered = Solids.loft(listOf(low, high), "post").orThrow()
        val sides = tapered.edges.filter { it.startVertex.position.z != it.endVertex.position.z }
        return Blends.fillet(tapered, sides, 1.0, "upright").orThrow()
    }

    private fun cut(body: Body, down: Double): Body =
        Blends.chamfer(body, body.faceNamed(top)!!.edges, 3.0, "rim", second = down, along = setOf(top)).orThrow()

    @Test
    fun unequalContactsEndOnTheSeamWithBothChamfersTangent() {
        for (inset in listOf(0.0, 3.0)) {
            val post = post(inset)
            for (down in listOf(3.0, 2.0)) {
                val made = cut(post, down)
                checkedProperties(made)
                assertEquals(4, made.faceNamed(top)!!.edges.size)
                val corners = made.faces.filter { it.surface is BSplineSurface }
                assertEquals(4, corners.size)
                corners.forEach { checkCorner(made, it) }
            }
        }
    }

    private fun checkCorner(body: Body, face: Face) {
        val foot = face.edges.single { it.curve !is Line }
        val upright = body.facesOn(foot).single { it !== face }.surface as Cylinder
        assertNear(upright.radius, upright.frame.offAxis(foot.midpoint))
        val rays = face.edges.filter { it !== foot }
        assertEquals(2, rays.size)
        val ends = rays.map { listOf(it.startVertex, it.endVertex) }
        val tip = ends.first().single { it in ends.last() }
        assertTrue(upright.frame.offAxis(tip.position) < upright.radius)
        val seam = body.edgesEnding(tip).single { it !in rays }
        val offset = tip.position - upright.frame.origin
        val closest = offset - upright.frame.z * (offset dot upright.frame.z)
        assertNear(0.0, closest dot (seam.curve as Line).direction)
        rays.forEach { ray ->
            val flat = body.facesOn(ray).single { it !== face }
            assertTrue(seam in flat.edges)
            assertNear(flat.normalAt(ray.midpoint), face.normalAt(ray.midpoint))
        }
    }

    @Test
    fun aNarrowCutEndsOnTheTopBeforeItsPoint() {
        for (inset in listOf(0.0, 3.0, 6.0)) {
            val post = post(inset)
            val made = Blends.chamfer(post, post.faceNamed(top)!!.edges, 0.5, "rim").orThrow()
            checkedProperties(made)
            val roof = made.faceNamed(top)!!
            val corners = made.faces.filter { it.surface is BSplineSurface }
            assertEquals(4, corners.size)
            corners.forEach { corner ->
                val arc = corner.edges.single { it in roof.edges }
                val base = corner.edges.single { it !== arc && it.curve !is Line }
                val stem = made.facesOn(base).single { it !== corner }.surface as Cylinder
                assertNear(24.0, arc.midpoint.z)
                assertTrue(stem.frame.offAxis(arc.midpoint) < stem.radius)
                for (line in corner.edges.filter { it.curve is Line }) {
                    val end = listOf(line.startVertex, line.endVertex).single { it === arc.startVertex || it === arc.endVertex }
                    assertTrue(stem.frame.offAxis(end.position) < stem.radius)
                }
            }
        }
    }

    @Test
    fun aNarrowEvenCutStillCarriesTheUprights() {
        for (inset in listOf(3.0, 6.0)) {
            val post = post(inset)
            val made = Blends.chamfer(post, post.faceNamed(top)!!.edges, 0.5, "rim", corner = BlendCorner.EVEN).orThrow()
            checkedProperties(made)
            val patches = made.faces.filter { it.surface is BSplineSurface }
            assertEquals(4, patches.size)
            patches.forEach { patch ->
                val sides = patch.edges.filter { it.curve is Line }
                assertEquals(2, sides.size)
                val (a, b) = sides.map { (it.curve as Line).direction }
                assertNear(0.0, (a cross b).length)
            }
        }
    }

    @Test
    fun theCutChecksOnlyTheChangedPost() {
        val post = post(3.0)
        fun checks(count: Int): Long {
            val others = List(count) { box(1.0, 1.0, 1.0, Vec3(100.0, 2.0 * it, 0.0), "box$it") }
            val group = Body(post.faces + others.flatMap { it.faces })
            cut(group, 3.0)
            val before = CheckWork.faces
            val made = cut(group, 3.0)
            val distant = others.last().faces.last()
            assertSame(distant, made.faceCalled(distant.name))
            return CheckWork.faces - before
        }
        val few = checks(10)
        assertTrue(few > 0)
        assertEquals(few, checks(1000))
    }
}
