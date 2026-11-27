package dittocad.kernel.geometry

import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a spline surface's spread keeps of each of its points is the point and its derivatives, not its parameters
 * again: the spread holds those as numbers already, and 225 thousand were kept twice on the RC buggy at rest
 * (2026-11-27).
 */
class SpreadValuesKeepNoParametersTest {
    @Test
    fun aSpreadValueKeepsNoParameters() {
        val objects = BSplineSurface.Value::class.java.declaredFields
            .filter { !Modifier.isStatic(it.modifiers) && !it.type.isPrimitive }
            .map { it.name }
        assertEquals(listOf("point", "du", "dv"), objects)
    }
}
