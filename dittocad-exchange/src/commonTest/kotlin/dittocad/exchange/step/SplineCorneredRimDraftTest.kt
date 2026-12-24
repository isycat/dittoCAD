package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A file writes the corners of a rounded rim on a sloping face as B-splines, between true cylinders along its sides. The
 * rim holds one radius, so it is taken off for a draft of the face and laid back round it.
 */
class SplineCorneredRimDraftTest {
    private val slope = PI / 60

    private fun drafted(body: Body, face: FaceName, pull: Frame): Body = Shells.draft(body, setOf(face), slope, pull).orThrow()

    private fun topOf(body: Body): Face = body.faces.filter { it.surface is Plane }.maxBy { it.bounds.center.z }

    private val read: Body = run {
        val block = Solids.box(Vec3(40.0, 30.0, 10.0), "box").orThrow()
        val uprights = (0..3).flatMap { Blends.edgesBetween(block, FaceName("box.side$it"), FaceName("box.side${(it + 1) % 4}")) }
        val cornered = Blends.fillet(block, uprights, 4.0, "corner").orThrow()
        val sloping = drafted(cornered, topOf(cornered).name, Frame(Vec3(20.0, 15.0, 10.0), Vec3.Z, Vec3.Y))
        val rimmed = Blends.fillet(sloping, topOf(sloping).edges, 1.0, "rim").orThrow()
        StepImport.read(StepExport.write("block", listOf(StepSolid("block", rimmed)), "2026-12-24T00:00:00")).single().body
    }

    @Test
    fun aRimWithSplineCornersIsLaidBackRoundADraftedFace() {
        val splines = read.faces.count { it.surface is BSplineSurface }
        assertTrue(splines > 0, "the file writes the rim's corners as B-splines")
        val top = topOf(read)
        val made = drafted(read, top.name, Frame(Vec3(20.0, 15.0, 10.0), Vec3.Z, Vec3.X))
        assertEquals(emptyList(), BodyCheck.findingsSince(made, listOf(read), Tolerance.DEFAULT).map { it.message })
        assertEquals(read.faces.size, made.faces.size, "no face is added beside the rim")
        val radii = made.faces.mapNotNull { (it.surface as? Cylinder)?.radius }.filter { it < 2.0 }
        assertEquals(4, radii.size, "the rim's straight sides are rounds still: $radii")
    }
}
