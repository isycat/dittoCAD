package dittocad.kernel

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.FaceReads
import dittocad.kernel.topology.FirstExit
import dittocad.kernel.topology.carriedBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FirstExitTest {
    private val fit = Tolerance.DEFAULT
    private val floor = FaceName("pocket.bottom")

    private fun plate(count: Int): Body {
        val teeth = (count downTo 0).map { i -> Vec2(10.0 * i / count, 10.0 + i % 2) }
        val outline = Profile.polygon(listOf(Vec2(0.0, 0.0), Vec2(10.0, 0.0)) + teeth)
        val blank = Solids.extrude(outline, Frame.WORLD, 8.0, "bar").orThrow()
        val at = Frame(Vec3(2.0, 2.0, 4.0), Vec3.X, Vec3.Y)
        val tool = Solids.box(Vec3(2.0, 2.0, 6.0), "pocket", at).orThrow()
        val cut = Booleans.subtract(blank, tool).orThrow()
        val cap = assertNotNull(cut.faceCalled(floor))
        val frame = (cap.surface as Plane).frame
        val shifted = Plane(Frame(frame.origin + Vec3.Z * 0.0001, frame.x, frame.y))
        val loose = Face(shifted, cap.forward, cap.loops, cap.name, cap.origins)
        return carriedBody(cut, mapOf(cap to listOf(loose)), emptyList())
    }

    private fun remake(body: Body, old: Face): Body {
        val plane = Plane((old.surface as Plane).frame)
        val again = Face(plane, old.forward, old.loops, old.name, old.origins)
        val changed = mapOf(old to listOf(again))
        return carriedBody(body, changed, emptyList()).also { FirstExit.carry(body, it, changed) }
    }

    @Test
    fun aLoosePocketCanUseTheSameOutwardRayWithoutReadingTheOtherWalls() {
        val counts = listOf(10, 1_000).map { count ->
            val plate = plate(count)
            assertTrue(BodyCheck.findings(plate).isNotEmpty())
            assertTrue(FirstExit.proves(plate, fit))
            val old = assertNotNull(plate.faceCalled(floor))
            val before = FaceReads.faces
            val preview = remake(plate, old)
            assertTrue(FirstExit.proves(preview, fit))
            val left = BodyCheck.newFindings(preview, listOf(plate), fit)
            val read = FaceReads.faces - before
            val flat = Body(preview.faces.toList())
            assertEquals(BodyCheck.newFindings(flat, listOf(plate), fit), left)
            assertTrue(left.isEmpty())
            read
        }
        assertEquals(counts.first(), counts.last())
    }

    @Test
    fun replacingAFaceOutOfOrderDoesNotKeepTheRay() {
        val plate = plate(10)
        BodyCheck.findings(plate)
        assertTrue(FirstExit.proves(plate, fit))
        val old = assertNotNull(plate.faceCalled(floor))
        val copy = Face(old.surface, old.forward, old.loops, old.name, old.origins)
        val changed = carriedBody(plate, mapOf(old to emptyList()), listOf(copy))
        FirstExit.carry(plate, changed, mapOf(old to listOf(copy)))
        assertFalse(FirstExit.proves(changed, fit))
    }

    @Test
    fun aChangedOuterWallOrAccuracyRequiresANewCheck() {
        val plate = plate(10)
        BodyCheck.findings(plate)
        assertTrue(FirstExit.proves(plate, fit))
        val other = remake(plate, assertNotNull(plate.faceCalled(FaceName("bar.bottom"))))
        assertFalse(FirstExit.proves(other, fit))
        assertFalse(FirstExit.proves(plate, fit.copy(linear = fit.linear * 2.0)))
        assertEquals(BodyCheck.findings(Body(other.faces.toList())), BodyCheck.findings(other))
    }
}
