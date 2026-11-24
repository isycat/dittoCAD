package dittocad.ui

import dittocad.model.document.DocumentFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/**
 * A block snapped to a corner of a plate's end that a hole split stands apart from the hole: the list does not say it
 * builds on the hole, and the hole goes below it where it is dropped.
 */
class SplitFaceSnapRowsTest {
    private fun Session.names() = listed(null).map { row -> part.feature((row as Selection.Feature).id).name }

    private fun Session.row(name: String) = Selection.Feature(part.features.single { it.name == name }.id)

    @Test
    fun theHoleMovesEitherSideOfTheBlockSnappedToACornerOfAFaceItSplit() {
        val session = Session(DocumentFormat.decode(FILE), "smoke")
        assertEquals(listOf("plate", "block", "through hole"), session.names(), "the block stands right after the plate it is snapped to")
        session.view.select(session.row("block"))
        assertNull(session.relations(null)[session.row("through hole")], "the block does not build on the hole")
        for (expected in listOf(listOf("plate", "through hole", "block"), listOf("plate", "block", "through hole"))) {
            val drop = Drop.Beside(session.row("block"), after = expected.last() == "through hole")
            val placed = assertIs<RowPlace.To>(session.place(session.row("through hole"), drop), "the hole goes where it is dropped")
            session.change(placed.part)
            assertEquals(expected, session.names())
            assertEquals(emptyList(), session.evaluation.problems)
        }
    }

    private companion object {
        val FILE = """
{
    "format": "dittocad",
    "version": 134,
    "parts": [
        {
            "id": "P1",
            "name": "Part 1",
            "parameters": [
                {
                    "name": "thickness",
                    "expression": "20 mm"
                },
                {
                    "name": "hole",
                    "expression": "8 mm"
                }
            ],
            "features": [
                {
                    "id": "F1",
                    "name": "plate",
                    "definition": {
                        "kind": "extrude",
                        "profile": {
                            "kind": "rectangle",
                            "width": "70 mm",
                            "height": "40 mm"
                        },
                        "distance": "thickness"
                    }
                },
                {
                    "id": "F2",
                    "name": "block",
                    "definition": {
                        "kind": "code",
                        "source": "val size by param(40.mm)\nval block by volume(box(size, size, 20.mm))\n"
                    },
                    "location": [
                        "90 mm",
                        "20 mm",
                        "10 mm"
                    ],
                    "origin": [
                        "20 mm",
                        "20 mm",
                        "10 mm"
                    ]
                },
                {
                    "id": "F3",
                    "name": "through hole",
                    "definition": {
                        "kind": "extrude",
                        "profile": {
                            "kind": "circle",
                            "radius": "hole"
                        },
                        "distance": "-40 mm",
                        "origin": [
                            "70 mm",
                            "20 mm",
                            "30 mm"
                        ],
                        "operation": {
                            "kind": "cut"
                        }
                    }
                }
            ],
            "nextFeature": 4
        }
    ],
    "snapLinks": [
        {
            "handle": {
                "part": "P1",
                "of": {
                    "kind": "feature",
                    "feature": "F2"
                },
                "names": [
                    "Location x",
                    "Location y",
                    "Location z"
                ],
                "from": [
                    -20.0,
                    -20.0,
                    -10.0
                ]
            },
            "to": {
                "kind": "corner",
                "part": "P1",
                "faces": [
                    {
                        "body": "F1",
                        "made": "F1.bottom"
                    },
                    {
                        "body": "F1",
                        "made": "F1.side0"
                    },
                    {
                        "body": "F1",
                        "made": "F1.side1~[F3.side0]#0"
                    }
                ],
                "near": [
                    70.0,
                    0.0,
                    0.0
                ]
            }
        }
    ]
}
        """.trimIndent()
    }
}
