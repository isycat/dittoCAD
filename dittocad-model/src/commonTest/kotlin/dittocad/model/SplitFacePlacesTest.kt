package dittocad.model

import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.document.ProfileDefinition
import dittocad.model.evaluation.Evaluator
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.facePointAt
import dittocad.model.evaluation.linkReads
import dittocad.model.evaluation.point
import dittocad.model.evaluation.reads
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A place on a face a cut split lies where it lay before the cut wherever the face's surface alone finds it: a corner,
 * a round's centre, a point on the face. A link to such a place reads what made the face, never the cut that split it,
 * so what the link holds does not build on the cut. A point along an edge reads the cut that trims the edge.
 */
class SplitFacePlacesTest {
    private val plate = FeatureId("F1")
    private val hole = FeatureId("F2")
    private val body = BodyId("F1")

    /** A 70 × 40 × 20 plate, and a hole whose round side splits the plate's end at x = 70 in two. */
    private fun part(): Part = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("70 mm", "40 mm"), "20 mm")).first
        .adding(
            "through hole",
            ExtrudeFeature(
                ProfileDefinition.Circle("8 mm"),
                "-40 mm",
                origin = listOf("70 mm", "20 mm", "30 mm"),
                operation = Operation.Cut(),
            ),
        ).first

    private fun assertNear(expected: Vec3, actual: Vec3?, what: String) {
        assertNotNull(actual, what)
        assertTrue((expected - actual).length <= 1e-9, "$what: expected $expected, got $actual")
    }

    @Test
    fun aCornerOfASplitFaceReadsWhatMadeTheFaceAndNotTheCut() {
        val part = part()
        val evaluation = Evaluator().evaluate(part)
        assertTrue(evaluation.bodies.getValue(body).faces.any { "~" in it.name.value }, "the hole splits a face of the plate")
        val at = Vec3(70.0, 0.0, 0.0)
        val corner = assertNotNull(cornerAt(part.id, body, at, evaluation.bodies), "the plate's corner beside the hole")
        assertEquals(setOf(plate), corner.reads(), "the corner is the plate's, wherever the hole is")
        assertNear(at, corner.point(evaluation.bodies), "found where it was snapped")
        val plateAlone = Part().adding("plate", part.features.first().definition).first
        assertNear(at, corner.point(Evaluator().evaluate(plateAlone).bodies), "and without the hole")
    }

    @Test
    fun aPointOnASplitFaceReadsWhatMadeTheFaceAndNotTheCut() {
        val part = part()
        val evaluation = Evaluator().evaluate(part)
        val piece = evaluation.bodies.getValue(body).faces.first { "~" in it.name.value }
        val at = Vec3(70.0, 4.0, 10.0)
        val onFace = assertNotNull(facePointAt(part.id, body, piece, at, evaluation.bodies), "a point on a piece of the split end")
        assertEquals(setOf(plate), onFace.reads())
        assertNear(at, onFace.point(evaluation.bodies), "found where it was snapped")
    }

    @Test
    fun aPointAlongAnEdgeTheCutTrimsReadsTheCut() {
        val part = part()
        val evaluation = Evaluator().evaluate(part)
        val along = assertNotNull(
            edgePointAt(part.id, body, Vec3(70.0, 6.0, 0.0), 1.0, evaluation.bodies),
            "the trimmed bottom edge",
        )
        assertTrue(hole in along.reads(), "where it lies along the edge depends on the hole")
    }

    @Test
    fun aFileWhoseLinkNamedTheCutForACornerOpensWithTheLinkReadingTheFaceAlone() {
        val document = DocumentFormat.decode(FILE)
        val part = PartId("P1")
        val block = FeatureId("F2")
        val corner = assertIs<Anchor.Corner>(document.snapLinks.single().to)
        assertTrue(corner.faces.none { "F3" in it.made }, "named by whole faces: ${corner.faces}")
        assertEquals(mapOf(block to setOf(plate)), document.linkReads(part), "the block reads the plate's corner alone")
        assertEquals(setOf(plate), corner.reads())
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
