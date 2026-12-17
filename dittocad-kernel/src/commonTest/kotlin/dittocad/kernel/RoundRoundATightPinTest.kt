package dittocad.kernel

import dittocad.kernel.blend.Blends
import dittocad.kernel.boolean.Booleans
import dittocad.kernel.construct.railOf
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.written
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Face
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PLATE = 10.0
private const val THICK = 2.0
private const val TALL = 3.0

private const val ROUND = 0.3

/** A pin hardly wider than the round, so that the round bends along it more than half as sharply as across, the other way. */
private const val PIN = 0.5

/**
 * A file's round written as a B-spline round a pin hardly wider than the round (as Wabeco Boitier's 0.3 rounds round
 * its pins): along the pin the round bends near as sharply as across, but the other way, so its edge on the pin is one
 * of its rails, not an end, as its edge on the plate is; its ends, cut square across it, are no rails.
 */
class RoundRoundATightPinTest {
    /** Half a plate with a pin standing on it, the pin's foot rounded and the round written as a file writes it. */
    private fun round(): Face {
        val plate = box(PLATE, PLATE, THICK, Vec3(-PLATE / 2, -PLATE / 2, -THICK), "plate")
        val pin = cylinder(PIN, TALL + 1.0, Frame(Vec3(0.0, 0.0, -1.0), Vec3.X, Vec3.Y), "pin")
        val both = Booleans.union(plate, pin).orThrow()
        val foot = both.edges.single { abs(it.midpoint.z) < 1e-9 && it.midpoint.length < 2 * PIN }
        val rounded = Blends.fillet(both, listOf(foot), ROUND, "r").orThrow()
        val half = Booleans.intersect(rounded, box(PLATE, PLATE, PLATE, Vec3(-PLATE / 2, 0.0, -PLATE / 2), "half")).orThrow()
        val round = half.faces.single { it.surface is Torus }
        return Face((round.surface as Torus).written(round.edges.first().midpoint, !round.forward), round.forward, round.loops, round.name)
    }

    @Test
    fun itsEdgeOnAPinHardlyWiderThanItIsARail() {
        val round = round()
        val (along, across) = round.edges.partition { edge -> (edge.curve as? Circle)?.frame?.z?.let { abs(it.z) > 0.5 } == true }
        assertEquals(2, along.size, "the round runs along the plate and the pin")
        along.forEach { assertTrue(railOf(it, round), "its edge at radius ${(it.curve as Circle).radius} is a rail") }
        across.forEach { assertTrue(!railOf(it, round), "its end at ${it.midpoint} is no rail") }
    }
}
