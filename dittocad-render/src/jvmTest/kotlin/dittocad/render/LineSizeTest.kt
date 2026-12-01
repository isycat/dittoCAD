package dittocad.render

import kotlin.math.acos
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A line is held once on the GPU and once in its body's pack, the RC buggy's lines some 95 MB of packs alone: its ends
 * are its floats, its two normals one float each and its kind folded into the first ([TurnCode]), so it takes eleven
 * floats where it took sixteen.
 */
class LineSizeTest {
    @Test
    fun aLineTakesItsEndsFacesAndSlotAndOneFloatANormal() {
        // Two ends of three, two faces, a slot, and a float for each normal.
        assertEquals((2 * 3 + 2 + 1 + 2) * Float.SIZE_BYTES, LineCorner.structSize, "bytes a line")
    }

    @Test
    fun aNormalAndKindComeBackFromTheirCode() {
        val random = Random(7)
        // An axis step of the octahedron is 2 / 2045 of its span; a normal comes back within a few of them, as an angle.
        val most = 4 * 2.0 / 2045
        repeat(10_000) { index ->
            val (x, y, z) = Triple(random.nextFloat() * 2 - 1, random.nextFloat() * 2 - 1, random.nextFloat() * 2 - 1)
            val length = sqrt(x * x + y * y + z * z)
            val kind = index % 3
            val code = TurnCode.of(x / length, y / length, z / length, kind)
            assertEquals(kind, TurnCode.kindOf(code), "kind")
            val back = TurnCode.normalOf(code)
            val cos = (back[0] * x + back[1] * y + back[2] * z) / length
            assertTrue(acos(cos.coerceIn(-1f, 1f)) <= most, "normal ($x, $y, $z) came back as ${back.toList()}")
        }
        listOf(0, 1, 2).forEach { kind ->
            val none = TurnCode.of(0f, 0f, 0f, kind)
            assertEquals(kind, TurnCode.kindOf(none))
            assertEquals(listOf(0f, 0f, 0f), TurnCode.normalOf(none).toList(), "no normal")
        }
        listOf(floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, -1f, 0f)).forEach { axis ->
            val back = TurnCode.normalOf(TurnCode.of(axis[0], axis[1], axis[2]))
            assertTrue((0..2).all { kotlin.math.abs(back[it] - axis[it]) < 1e-3f }, "axis ${axis.toList()} came back as ${back.toList()}")
        }
    }
}
