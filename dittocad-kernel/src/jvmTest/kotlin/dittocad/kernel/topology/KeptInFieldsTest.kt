package dittocad.kernel.topology

import dittocad.kernel.geometry.Basis
import dittocad.kernel.mesh.FaceMesh
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What is worked out of an edge or a face is kept in fields of its own, never in a lazy value each: a lazy value and the
 * function it holds took more than the value kept, and the RC buggy's 145 thousand edges and 85 thousand faces held 1.2
 * million of them at rest, 2 million lazy values in all (2026-11-27); so is what is worked out of a spline's knots and of a
 * face's mesh, another half million. The surface or curve of a moved body's face or edge, worked out when first read, is
 * the one lazy each keeps.
 */
class KeptInFieldsTest {
    private fun laziesOf(type: Class<*>): List<String> =
        type.declaredFields.filter { Lazy::class.java.isAssignableFrom(it.type) && it.name != "made" }.map { it.name }

    @Test
    fun edgesFacesAndWhatTheyShareKeepNoLazyValue() {
        val kinds = listOf(Edge::class.java, Face::class.java, FaceWork::class.java, Basis::class.java, FaceMesh::class.java)
        val held = kinds.associate { it.simpleName to laziesOf(it) }
        assertEquals(kinds.associate { it.simpleName to emptyList<String>() }, held)
    }
}
