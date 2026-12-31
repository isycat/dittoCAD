package dittocad.ui

import dittocad.kernel.check.MassProperties
import dittocad.kernel.construct.Shells
import dittocad.kernel.geometry.Plane
import dittocad.model.document.BodyId
import dittocad.model.document.DocumentFormat
import dittocad.model.document.FaceMoveFeature
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The reference composite (2026-11-20): a plate, a block beside it and a second block, grouped with Combine children on,
 * a plate apart from them, and a hole cut through where the plate and the block meet, made after them. Every face of the one solid drags,
 * by what made it, or, with the composite's contents locked, by a face move after it; the hole's wall is the hole's to size, locked or not; grouping leaves the hole cutting the one solid with nothing said
 * against it.
 */
class CompositeFaceDragTest {
    private fun session(grouped: Boolean = true, holeUnlocked: Boolean = false): Session {
        val hole = if (holeUnlocked) HOLE.replace("8 mm\"", "8 mm\", \"drivable\": true") else HOLE
        val text = DOCUMENT.replace(HOLE, hole)
            .let { if (grouped) it else it.replace(Regex(""",\s*"element": "E1""""), "") }
            .replace("ELEMENTS", if (grouped) """[{ "id": "E1", "name": "element 1" }]""" else "[]")
        return Session(DocumentFormat.decode(text), "asd")
    }

    private fun Session.volume() = evaluation.solids.values.sumOf { MassProperties.of(it).volume }

    @Test
    fun groupingLeavesTheHoleCuttingWithNothingSaid() {
        val session = session(grouped = false)
        val hole = session.part.features.single { it.name == "through hole" }.id
        assertEquals(2, session.evaluation.targetsOf(hole)?.targets?.size, "it cuts the plate and the block")
        session.view.select(rowsOf(session.part.features.filter { it.name in GROUPED }.map { Selection.Feature(it.id) }))
        session.group()
        assertEquals(2, session.evaluation.bodies.size, "the grouped pieces one solid, the other plate apart")
        assertNull(session.targetChangeOf(hole), "the hole still cuts all it cut: nothing to say")
    }

    @Test
    fun aBlendOnADetachedBlockBuildsOnThatBlockAloneNotOnTheHole() {
        val session = session()
        val plate2 = session.part.features.single { it.name == "plate 2" }
        val top = session.scene.faces.first { makerOf(it) == plate2.id && it.face.name.value.endsWith(".top") }
        session.view.select(top)
        val chamfer = assertNotNull(session.chamferPickedEdge("2 mm"), "a chamfer of the detached block's edge")
        session.view.select(Selection.Feature(chamfer))
        assertEquals(
            mapOf<Selection, RowRelation>(Selection.Feature(plate2.id) to RowRelation.BUILT_ON),
            session.relations(null),
            "the hole on the other solid is no dependency of it",
        )
    }

    @Test
    fun theHolesWallSizesTheHole() {
        val session = session()
        val hole = session.part.features.single { it.name == "through hole" }
        val wall = session.scene.faces.first { makerOf(it) == hole.id && it.face.surface !is Plane }
        session.view.select(wall)
        val (feature, _) = assertNotNullPair(handlesShown(session))
        assertEquals(hole.id, feature, "the hole's own radius, never a face move of the composite")
    }

    @Test
    fun aLockedHoleRadiusBlocksTheWallsDrag() {
        val session = session()
        val hole = session.part.features.single { it.name == "through hole" }
        val wall = session.scene.faces.first { makerOf(it) == hole.id && it.face.surface !is Plane }
        val before = session.document
        session.view.select(wall)
        assertEquals("hole", session.pickedFaceLockedBy(), "the radius is the locked parameter's")
        session.dragPickedFace(3.0)
        assertEquals(before.parts.single().features, session.part.features, "nothing reshaped, nothing added")
        assertEquals(before.parts.single().parameters, session.part.parameters, "the parameter kept")
    }

    @Test
    fun theHolesWallDraggedEitherWaySetsTheHolesRadiusAlone() {
        listOf(-3.0, 3.0).forEach { by ->
            val session = session(holeUnlocked = true)
            val hole = session.part.features.single { it.name == "through hole" }
            val wall = session.scene.faces.first { makerOf(it) == hole.id && it.face.surface !is Plane }
            val before = session.part.features
            session.view.select(wall)
            assertTrue(session.dragPickedFace(by), "the wall drags")
            assertEquals(before, session.part.features, "no extension, no cut: the hole's own radius changed")
            val radius = session.part.parameters.single { it.name == "hole" }.expression
            assertTrue(radius != "8 mm", "dragged $by: the hole's radius is $radius")
        }
    }

    @Test
    fun everyFlatFaceOfTheCompositeReachesBothWays() {
        val session = session()
        val stuck = session.scene.faces.filter { it.face.surface is Plane && session.compositeOf(it) != null }.mapNotNull { face ->
            val name = face.face.name
            // As the face's arrow finds how far it can go: from the solid a new move of it would apply to.
            val before = session.view.beforeMoves.of(
                session.evaluation,
                session.part,
                BeforeMoves.Asked(name, BodyId(face.body), null, session.faceMoveLevel(name)),
            )
            val reach = Shells.moveRange(before ?: session.view.shown.body(face.body)!!.body, name)
            "$name reaches only $reach".takeUnless { reach.start < -1.0 && reach.endInclusive > 1.0 }
        }
        assertTrue(stuck.isEmpty(), stuck.joinToString("\n"))
    }

    @Test
    fun everyFlatFaceOfTheCompositeDrags() = listOf(false, true).forEach { locked ->
        val count = session().scene.faces.size
        val failed = (0 until count).mapNotNull { index ->
            val session = session()
            session.setContentsLocked(session.part.elements.single().id, locked)
            val face = session.scene.faces[index]
            if (face.face.surface !is Plane || session.compositeOf(face) == null) return@mapNotNull null
            val volume = session.volume()
            val before = session.part.features
            session.view.select(face)
            val dragged = session.dragPickedFace(2.0)
            val moved = session.part.features.filter { it.definition is FaceMoveFeature }
            when {
                !dragged -> "${face.face.name}: no handle"
                session.evaluation.problems.isNotEmpty() -> "${face.face.name}: ${session.evaluation.problems.map { it.said }}"
                abs(session.volume() - volume) < 1.0 -> "${face.face.name}: the solid did not change"
                locked && (moved.size != 1 || before != session.part.features - moved.toSet()) -> "${face.face.name}: ${moved.size} moved"
                !locked && moved.any { it.element != null } -> "${face.face.name}: a face move among the children"
                !locked && moved.isNotEmpty() -> "${face.face.name}: a face move, not what made it"
                else -> null
            }
        }
        assertTrue(failed.isEmpty(), "contents locked $locked:\n" + failed.joinToString("\n"))
    }

    private fun <A, B> assertNotNullPair(pair: Pair<A, B>?): Pair<A, B> = assertNotNull(pair)

    private companion object {
        val GROUPED = setOf("plate", "block", "block 2")
        const val HOLE = """{ "name": "hole", "expression": "8 mm" }"""

        const val DOCUMENT = """
        {
            "format": "dittocad",
            "version": 134,
            "parts": [{
                "id": "P1",
                "name": "Part 1",
                "parameters": [
                    { "name": "thickness", "expression": "20 mm", "drivable": true },
                    { "name": "hole", "expression": "8 mm" }
                ],
                "features": [
                    {
                        "id": "F1", "name": "plate",
                        "definition": { "kind": "extrude", "profile": { "kind": "rectangle", "width": "70 mm", "height": "40 mm" }, "distance": "thickness" },
                        "element": "E1"
                    },
                    {
                        "id": "F2", "name": "block",
                        "definition": { "kind": "code", "source": "val size by param(40.mm)\nval block by volume(box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n" },
                        "element": "E1"
                    },
                    {
                        "id": "F3", "name": "through hole",
                        "definition": {
                            "kind": "extrude", "profile": { "kind": "circle", "radius": "hole" }, "distance": "-40 mm",
                            "origin": ["70 mm", "20 mm", "30 mm"], "operation": { "kind": "cut" }
                        }
                    },
                    {
                        "id": "F4", "name": "block 2",
                        "definition": { "kind": "code", "source": "val size by param(40.mm)\nval block by volume(box(size, size, 20.mm).move(70.mm, 0.mm, 0.mm))\n" },
                        "element": "E1",
                        "location": ["128.5 mm", "13.5 mm", "10 mm"],
                        "origin": ["90 mm", "20 mm", "10 mm"]
                    },
                    {
                        "id": "F5", "name": "plate 2",
                        "definition": { "kind": "extrude", "profile": { "kind": "rectangle", "width": "70 mm", "height": "40 mm" }, "distance": "thickness" },
                        "location": ["38 mm", "-22 mm", "10 mm"],
                        "origin": ["35 mm", "20 mm", "10 mm"]
                    }
                ],
                "nextFeature": 6,
                "elements": ELEMENTS,
                "nextElement": 2
            }]
        }
        """
    }
}
