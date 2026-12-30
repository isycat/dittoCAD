package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.mesh.FaceMesh
import dittocad.kernel.mesh.Tessellator
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Picking packs each face's box as outward-rounded floats (never per-face [dittocad.kernel.math.Aabb] objects) and
 * builds triangle trees only for the large faces a ray actually reaches: warming bodies builds 0 triangle trees, and
 * warming along a ray builds the same count whether the scene has 10 or 1,000 unrelated round bodies.
 */
class PickingHeldJvmTest {
    private val grey = Rgb(202, 209, 238)
    private val cylinder = Solids.cylinder(0.9, 1.2, "cyl", Frame.WORLD).orThrow()
    private val fineMesh = Tessellator(chordTolerance = 0.001).mesh(cylinder).orThrow()

    private fun sceneOf(count: Int): Scene = Scene(
        (0 until count).map { i ->
            val at = Frame.WORLD.copy(origin = Vec3((i % ROW) * PITCH, (i / ROW) * PITCH, 0.0))
            val body = Solids.cylinder(0.9, 1.2, "c$i", at).orThrow()
            // Distinct BodyMesh instances with translated copies of one mesh's faces, so each body has its own BodyFaces.
            val shift = at.origin
            val faces = fineMesh.faces.map { face ->
                FaceMesh(face.face, face.positions.map { it + shift }, face.normals, face.triangles)
            }
            SceneBody("c$i", body, BodyMesh(faces, emptyList()), grey)
        },
    )

    @Test
    fun aFaceLayerHoldsNoAabbOrDoubleArraysAndPacksUnderFiftySixBytesAFace() {
        val lows = DoubleArray(FACES * BoxTree.AXES) { (it / BoxTree.AXES).toDouble() }
        val highs = DoubleArray(FACES * BoxTree.AXES) { (it / BoxTree.AXES) + 1.0 }
        val meshes = List(FACES) { fineMesh.faces.first() }
        val layer = FaceLayer(IntArray(FACES) { it }, meshes, lows, highs)
        val arrays = arraysHeld(layer.tree) + mapOf(
            layer.faceLows to layer.faceLows.size.toLong() * Float.SIZE_BYTES,
            layer.faceHighs to layer.faceHighs.size.toLong() * Float.SIZE_BYTES,
        )
        assertTrue(arrays.keys.none { it is DoubleArray }, "no DoubleArray held for face bounds or tree")
        assertEquals(0, countObjectsOf(layer, "Aabb", meshes), "no Aabb objects held in FaceLayer")
        val bytes = arrays.values.sum()
        assertTrue(bytes < BYTES_PER_FACE * FACES, "$bytes bytes held for $FACES face bounds and tree")
    }

    @Test
    fun warmingAlongARayBuildsOnlyTouchedFaceTreesInTenAndThousandBodyScenes() {
        val ray = Ray(Vec3(0.0, 0.0, 10.0), Vec3(0.0, 0.0, -1.0))
        fun measure(count: Int): Int {
            val picking = Picking(sceneOf(count))
            picking.warmBodies { true }
            assertEquals(0, picking.totalTriangleTrees, "$count bodies: warmBodies builds no triangle trees")
            val coldBefore = picking.coldHits
            picking.hitAt(ray, warmOnly = true)
            assertTrue(picking.coldHits > coldBefore, "$count bodies: warmOnly records a cold large face")
            assertEquals(0, picking.totalTriangleTrees, "$count bodies: warmOnly builds no triangle trees")
            assertTrue(picking.warmAlong(ray), "$count bodies: warmAlong builds the reached face's tree")
            val built = picking.totalTriangleTrees
            assertTrue(built in 1..MAX_TOUCHED_TREES, "$count bodies: built $built triangle trees along one ray")
            val coldAfter = picking.coldHits
            assertEquals(picking.hitAt(ray), picking.hitAt(ray, warmOnly = true), "$count bodies: warmOnly now hits")
            assertEquals(coldAfter, picking.coldHits, "$count bodies: no further cold hits on the warmed face")
            assertEquals(built, picking.totalTriangleTrees, "$count bodies: no extra trees built on repeat hit")
            return built
        }
        assertEquals(measure(FEW), measure(MANY), "triangle trees built do not grow from $FEW to $MANY unrelated bodies")
    }

    private fun countObjectsOf(root: Any, simpleName: String, stop: Collection<Any>): Int {
        val seen = IdentityHashMap<Any, Unit>().apply { stop.forEach { put(it, Unit) } }
        val pending = ArrayDeque<Any>().apply { add(root) }
        var found = 0
        while (pending.isNotEmpty()) {
            val at = pending.removeFirst()
            if (seen.put(at, Unit) != null) continue
            if (at.javaClass.simpleName == simpleName) found++
            if (at is Array<*>) {
                at.forEach { it?.let(pending::addLast) }
            } else if (at.javaClass.name.startsWith("dittocad.")) {
                generateSequence<Class<*>>(at.javaClass) { it.superclass }
                    .flatMap { it.declaredFields.asSequence() }
                    .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }
                    .forEach { field ->
                        field.isAccessible = true
                        field.get(at)?.let(pending::addLast)
                    }
            }
        }
        return found
    }

    private companion object {
        const val FACES = 1000
        const val BYTES_PER_FACE = 56L
        const val FEW = 10
        const val MANY = 1000
        const val ROW = 32
        const val PITCH = 5.0
        const val MAX_TOUCHED_TREES = 3
    }
}
