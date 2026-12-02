package dittocad.kernel.topology

import dittocad.kernel.Alone
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.AtRest
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * What is worked out of a face, its rim, tiles, strays and points inside, and what is kept with its edges, their drawings
 * and sums, is let go at rest but that of the parts in use: worked out again, the same, when next asked for. The RC
 * buggy's parts held about 80 MB of them at rest, read as it opened and by nothing after.
 */
@Alone
class FaceWorkLetGoJvmTest {
    private fun cylinder(x: Double) = Solids.cylinder(5.0, 12.0, "pin", Frame(Vec3(x, 0.0, 0.0), Vec3.X, Vec3.Y)).orThrow()

    /** The faces whose rims are drawn in parameters: the round ones, as a plane's is not. */
    private fun Body.round() = faces.filter { it.surface !is Plane }

    /** The round faces' rims, and the volume: measuring it sums along the edges, which keep the sums. */
    private fun Body.rims() = round().map { face -> face.edges.map { it.toString() } to face.rim.held } to MassProperties.of(this).volume

    private fun Body.kept() = round().map { it.workHeld?.rimKnown == true } + edges.map { it.readsHeld != null }

    /**
     * How a mesh lies in its chart, which a drag's steps patch it by, is let go at rest but for the parts in use: a mesh no
     * drag patches is made anew if it ever is.
     */
    @Test
    fun howAMeshLiesInItsChartIsLetGoAtRestButForWhatIsKept() {
        val (used, unused) = cylinder(0.0) to cylinder(40.0)
        val (usedMesh, unusedMesh) = listOf(used, unused).map { Tessellator(0.01).mesh(it).orThrow() }
        assertTrue(usedMesh.faces.any { it.laid != null } && unusedMesh.faces.any { it.laid != null }, "laid as meshed")
        AtRest.forgetAllBut { listOf(used) }
        assertTrue(unusedMesh.faces.none { it.laid != null }, "let go at rest")
        assertTrue(usedMesh.faces.any { it.laid != null }, "what is kept stays")
    }

    /** A body's faces looked up by name and by edge are let go at rest but for the parts in use, and made again, the same. */
    @Test
    fun aBodysLookupsAreLetGoAtRestButForWhatIsKept() {
        val (used, unused) = cylinder(0.0) to cylinder(40.0)
        fun Body.asked() = edges.map { facesOn(it) } to faces.map { faceCalled(it.name) }
        val asked = { body: Body -> body.lookupsHeld.count { (it as Lazy<*>).isInitialized() } }
        val before = unused.asked()
        used.asked()
        assertTrue(asked(unused) > 0 && asked(used) > 0, "made as asked")
        AtRest.forgetAllBut { listOf(used) }
        assertEquals(0, asked(unused), "let go at rest")
        assertTrue(asked(used) > 0, "what is kept stays")
        assertEquals(before, unused.asked(), "made again, the same")
    }

    /** A face's own check reads its edges' strays from the face, and holds none of its own, so they go at rest with the face's work. */
    @Test
    fun aFacesOwnCheckHoldsNoStraysOnceLetGo() {
        val body = cylinder(0.0)
        assertTrue(BodyCheck.findings(body).isEmpty(), "a sound cylinder")
        val strays = body.faces.map { java.lang.ref.WeakReference(it.strays) }
        AtRest.forgetAllBut { emptyList() }
        repeat(COLLECTIONS) { System.gc() }
        assertTrue(strays.all { it.get() == null }, "the strays the check read are let go with the face's work")
    }

    @Test
    fun whatIsWorkedOutOfFacesAndKeptWithEdgesIsLetGoAtRestButThatOfWhatIsKept() {
        val (used, unused) = cylinder(0.0) to cylinder(40.0)
        val before = unused.rims()
        used.rims()
        assertTrue(unused.kept().all { it } && used.kept().all { it }, "worked out and kept as read")
        AtRest.forgetAllBut { listOf(used) }
        assertTrue(unused.kept().none { it }, "let go at rest: ${unused.kept()}")
        assertTrue(used.kept().all { it }, "what is kept stays")
        assertEquals(before, unused.rims(), "worked out again, the same")
        AtRest.forgetAllBut { emptyList() }
        assertTrue(used.kept().none { it }, "kept before, let go once no longer kept")
    }

    private companion object {
        /** Collections asked for, more than one, as one may leave what a reference let go of to the next. */
        const val COLLECTIONS = 3
    }
}
