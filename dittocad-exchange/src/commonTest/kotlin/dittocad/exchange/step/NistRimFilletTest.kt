package dittocad.exchange.step

import dittocad.kernel.blend.Blends
import dittocad.kernel.check.BodyCheck
import dittocad.kernel.check.MassProperties
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Torus
import dittocad.kernel.geometry.TracingWork
import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Report 395, NIST CTC-04 as a file writes it: a 0.3 mm fillet on the rim where the round boss of radius 25 meets the
 * top plane. A fillet between a plane and a cylinder square to it is a torus touching both along circles, so where it
 * meets them is known outright and nothing is traced: the fillet once traced those touching curves point by point and
 * took about 30 s on the whole part.
 */
class NistRimFilletTest {
    @Test
    fun aRimFilletBetweenTheTopAndTheBossIsATorusFoundWithoutTracing() {
        val body = StepImport.read(NIST_CTC_04_RIM).single().body
        val rim = body.edges.minBy { it.distanceTo(Vec3(175.850818, 530.227830, 30.0)) }
        assertIs<Circle>(rim.curve)
        val cells = TracingWork.cells
        val capPoints = TracingWork.capPoints
        val curvePoints = TracingWork.curvePoints
        val made = Blends.fillet(body, listOf(rim), RADIUS, "f", chain = true).orThrow()
        assertEquals(0L, TracingWork.cells - cells, "cells searched")
        assertEquals(0L, TracingWork.capPoints - capPoints, "points solved near a touching point")
        assertEquals(0L, TracingWork.curvePoints - curvePoints, "points of traced curves")
        assertEquals(emptyList(), BodyCheck.findings(made))
        assertEquals(1, made.faces.count { it.surface is Torus }, "the rim's round")
        // At least the rim's 30° arc is rounded, a section of r²(1 − π/4) along it; the chain goes on along the walls.
        val taken = MassProperties.of(body).volume - MassProperties.of(made).volume
        val arc = RADIUS * RADIUS * (1 - PI / 4) * BOSS * PI / 6
        assertTrue(taken > arc, "the fillet takes $taken mm³, its section along the arc $arc")
    }

    private companion object {
        const val RADIUS = 0.3
        const val BOSS = 25.0
    }
}
