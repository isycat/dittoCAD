package dittocad.model

import dittocad.model.document.DocumentFormat
import dittocad.model.evaluation.Evaluator
import dittocad.model.files.CAT_DOOR_INNER_CORNER_CHAMFER
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Report 86 (BR-02): a chamfer on the cat door handle's inner rim along one rounded corner alone, its edge running on
 * smoothly into the straight rim edges either side not chamfered. As a fillet chosen on part of a tangent chain does, it
 * runs out along them, where the sloping top hands it over from the corner's round onto the side wall, and never refuses.
 */
class CatDoorCornerChamferTest {
    private val corner = """{
                                "first": "F2.top",
                                "second": "F4.F3[F2.side1|F2.side2]"
                            }"""

    private fun volumeWith(inner: List<String>): Pair<Double, List<String>> {
        val document = CAT_DOOR_INNER_CORNER_CHAMFER.replace(corner, inner.joinToString(",") { """{"first": "F2.top", "second": "$it"}""" })
        val evaluation = Evaluator().evaluate(DocumentFormat.decode(document).parts.single())
        return evaluation.bodies.values.sumOf { it.properties.volume } to evaluation.problems.map { it.said.toString() }
    }

    @Test
    fun aChamferOnPartOfATangentChainRunsOutAlongTheEdgesBeyond() {
        val (alone, problems) = volumeWith(listOf("F4.F3[F2.side1|F2.side2]"))
        assertEquals(emptyList(), problems)
        val (rimOnly) = volumeWith(emptyList())
        val (chain, chainProblems) = volumeWith(listOf("F4.F3[F2.side1|F2.side2]", "F4.F2.side1", "F4.F2.side2"))
        assertEquals(emptyList(), chainProblems)
        // The corner's own cut, at the least a half square of 0.5 mm along a quarter of the 10 mm round, and less than
        // the chamfer of the whole chain, which runs on the whole length of the edges the corner's runs out along.
        val cut = rimOnly - alone
        assertTrue(cut > 0.5 * 0.5 / 2 * (PI / 2 * 10.0) && cut < rimOnly - chain, "the corner's chamfer takes $cut mm³")
    }

    /** Report 87 (BR-10): the whole body chamfered, its smooth edges, where its rounds meet their sides, left as they are. */
    @Test
    fun aWholeBodyChamferLeavesTheLinesWhereRoundsMeetTheirSides() {
        val picked = "[\n                            $corner\n                        ]"
        val document = CAT_DOOR_INNER_CORNER_CHAMFER.replace(picked, "[],\n\"bodies\": [\"F2\"]")
        assertTrue(document != CAT_DOOR_INNER_CORNER_CHAMFER, "the corner edge is replaced by the body")
        val evaluation = Evaluator().evaluate(DocumentFormat.decode(document).parts.single())
        assertEquals(emptyList(), evaluation.problems.map { it.said.toString() })
    }
}
