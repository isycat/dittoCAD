package dittocad.render

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A body's pack is kept as long as its mesh is, so its lists hold only what they are filled with: grown by doubling as
 * they were filled, and from a thousand lines or corners for a small body, the RC buggy's packs held 263 MB of lines.
 */
class PackSizeTest {
    @Test
    fun aPackHoldsNoRoomPastItsCornersAndLines() {
        val solid = Solids.cylinder(12.0, 40.0, "part", Frame(Vec3.ZERO, Vec3.X, Vec3.Y)).orThrow()
        val pack = BodyPack.of(Tessellator(0.01).mesh(solid).orThrow(), OutlineScratch())
        assertEquals(pack.faces.numVertices, pack.faces.vertexData.capacity, "corners")
        assertEquals(pack.faces.numIndices, pack.faces.indices.capacity, "indices")
        assertEquals(pack.lines.numInstances, pack.lines.maxInstances, "lines")
    }
}
