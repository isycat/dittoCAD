package dittocad.kernel

import dittocad.kernel.construct.Profile
import dittocad.kernel.construct.ProfileLoop
import dittocad.kernel.construct.Shells
import dittocad.kernel.construct.Solids
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.withLoops
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RimCarryTest {
    private fun sameLookups(body: Body) {
        assertTrue(body.usesOfHeld.isInitialized())
        val fresh = Body(body.faces)
        assertEquals(fresh.facesOf.toList(), body.facesOf.toList())
        assertEquals(fresh.usesOf.toList(), body.usesOf.toList())
        assertEquals(fresh.facesAt.toList(), body.facesAt.toList())
        val shells = body.shelledHeld.value
        assertEquals(fresh.shells.size, shells.count)
        assertEquals(fresh.shelledHeld.value.troubled, shells.troubled)
        body.faces.forEach { face ->
            assertEquals(fresh.facesCalled(face.name), body.facesCalled(face.name))
            assertEquals(fresh.facesAnswering(face.name), body.facesAnswering(face.name))
            assertEquals(shells.shellOf(body.faces.first()), shells.shellOf(face))
        }
    }

    @Test
    fun repeatedWallMovesKeepTheLookupsOfUnchangedHoles() {
        val rim = ProfileLoop.Round(Vec2(0.0, 0.0), 20.0)
        val holes = listOf(-5.0, 5.0).map { ProfileLoop.Round(Vec2(it, 0.0), 1.0) }
        val plate = Solids.extrude(Profile(rim, holes), Frame.WORLD, 10.0, "plate").orThrow()
        val wall = plate.faces.single { (it.surface as? Cylinder)?.radius == rim.radius }.name
        plate.usesOf
        plate.facesCalled(wall)
        plate.facesAnswering(wall)
        val moved = listOf(0.2, 0.3).fold(plate) { body, distance ->
            Shells.moveFace(body, wall, distance).orThrow().also {
                assertNotNull(it.descent?.rims)
                sameLookups(it)
            }
        }
        val hole = moved.faces.first { (it.surface as? Cylinder)?.radius == 1.0 }
        val opened = Shells.moveFace(moved, hole.name, -0.2).orThrow()
        assertNotNull(opened.descent?.rims)
        sameLookups(opened)
        val changed = assertNotNull(opened.faceCalled(hole.name))
        val remade = carriedBody(opened, mapOf(changed to listOf(changed.withLoops(changed.loops))), emptyList())
        sameLookups(remade)
        val caps = remade.faces.filter { it.loops.size == holes.size + 1 }
        assertEquals(2, caps.size)
        sameLookups(carriedBody(remade, caps.associateWith { listOf(it.withLoops(it.loops)) }, emptyList()))
    }
}
