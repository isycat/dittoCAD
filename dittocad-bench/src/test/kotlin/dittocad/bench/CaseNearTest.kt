package dittocad.bench

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CaseNearTest {
    private fun case(extra: String) = FaceMoveCorpus.Case.of(
        0,
        Json.parseToJsonElement(
            """{"part": "P", "face": "F1.a", "other": "F1.b", "op": "create", "surface": "Plane", "by": 0.5, "ours": null, "group": 0$extra}""",
        ).jsonObject,
    )

    @Test
    fun aCaseNamesWhichOfTheEdgesBetweenItsFacesItMeansByAPointOnIt() =
        assertEquals(listOf(-0.8, -1.8349, -3.9192), case(""", "near": "-0.8,-1.8349,-3.9192"""").near)

    @Test
    fun aCaseWithNoPointMeansEveryEdgeBetweenItsFaces() = assertNull(case("").near)
}
