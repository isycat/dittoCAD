package dittocad.viewport

import dittocad.kernel.construct.Solids
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.mesh.Tessellator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Every face of a scene is numbered once, body after body, and found again from its body and face. */
class FaceIdsTest {
    @Test
    fun eachFaceIsFoundAgainByItsId() {
        val grey = Rgb(202, 209, 238)
        val bodies = List(3) { at ->
            val box = Solids.box(Vec3(1.0 + at, 2.0, 3.0), "box$at", Frame.WORLD).orThrow()
            SceneBody("box$at", box, Tessellator().mesh(box).orThrow(), grey)
        }
        val scene = Scene(bodies)
        val ids = scene.faces.map(scene::idOf)
        assertEquals((1..scene.faces.size).toList(), ids, "numbered from 1, in the order the faces are listed")
        scene.faces.forEach { key -> assertSame(key.face, scene.meshOf(key)?.face, "each face's own mesh") }
        assertEquals(0, scene.idOf(FaceKey("none", bodies[0].body.faces[0])), "a body the scene has not")
        assertEquals(scene.faces.size, scene.faceCount)
        assertEquals(scene.faces, ids.map { checkNotNull(scene.keyOf(it)) }, "each id leads back to its face")
        assertEquals(listOf(null, null), listOf(scene.keyOf(0), scene.keyOf(scene.faceCount + 1)), "no face past either end")
        // A scene that keeps two bodies' meshes and makes the third anew numbers the same faces the same.
        val moved = Solids.box(Vec3(3.0, 2.0, 3.0), "box2", Frame.WORLD).orThrow()
        val next = Scene(bodies.take(2) + SceneBody("box2", moved, Tessellator().mesh(moved).orThrow(), grey))
        assertEquals(ids.take(12), scene.faces.take(12).map(next::idOf), "the kept bodies' faces")
        assertEquals((13..18).toList(), next.faces.drop(12).map(next::idOf), "the new body's faces after them")
    }

    @Test
    fun aSceneMadeAnewNamesOnlyTheChangedBodysFaces() {
        val grey = Rgb(202, 209, 238)
        val bodies = List(3) { at ->
            val box = Solids.box(Vec3(1.0 + at, 2.0, 3.0), "box$at", Frame.WORLD).orThrow()
            SceneBody("box$at", box, Tessellator().mesh(box).orThrow(), grey)
        }
        val scene = Scene(bodies)
        scene.faces.toList()
        val moved = Solids.box(Vec3(3.0, 2.0, 3.0), "box2", Frame.WORLD).orThrow()
        val next = Scene(bodies.take(2) + SceneBody("box2", moved, Tessellator().mesh(moved).orThrow(), grey))
        val before = next.work.count
        next.faces.toList()
        assertEquals(6L, next.work.count - before, "faces named for the one body made anew")
        scene.faces.take(12).zip(next.faces.take(12)).forEach { (was, now) -> assertSame(was, now, "a kept body's face, named once") }
    }
}
