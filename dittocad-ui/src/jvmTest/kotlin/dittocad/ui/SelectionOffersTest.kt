package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BlendFeature
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.ImageFeature
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.addingAssembly
import dittocad.model.evaluation.movingPart
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * docs/ux-standards.md §14: every kind of selection offers in the action bar exactly the actions that act on it, no
 * fewer (a missing one fails) and no more (one that would do nothing for it fails). The matrix is the standard's
 * table, read row for row: each selection it lists is picked here and offers exactly what its row lists.
 */
class SelectionOffersTest {
    @Test
    fun everySelectionOffersExactlyWhatActsOnIt() {
        val table = standardsTable()
        assertEquals(PICKS.keys, table.keys, "a row of the standard's table for every selection picked here, and none other")
        val wrong = table.mapNotNull { (selection, offers) ->
            val offered = fixture.offered(PICKS.getValue(selection))
            val missing = offers - offered
            val extra = offered - offers
            if (missing.isEmpty() && extra.isEmpty()) null else "$selection: missing $missing, offered and not listed $extra"
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    /** The table of docs/ux-standards.md §14: each selection, and the titles of the actions it offers. */
    private fun standardsTable(): Map<String, Set<String>> =
        File(STANDARDS).readLines().dropWhile { !it.startsWith(SECTION) }.drop(1).takeWhile { !it.startsWith("## ") }
            .filter { it.startsWith("| ") && !it.startsWith("| Selection") }
            .associate { line -> line.split("|").map(String::trim).let { it[1] to it[2].split(", ").filter(String::isNotEmpty).toSet() } }

    /** The sample model, with construction points, planes and a line, a sketch and an element beside it. */
    private class Fixture {
        private var made = SampleModel.document()

        private fun add(name: String, datum: Datum) = made.adding(name, ConstructionFeature(datum)).let { (part, id) ->
            made = part
            id
        }

        val pointA = add("a", Datum.Point(listOf("10 mm", "10 mm", "40 mm")))
        val pointB = add("b", Datum.Point(listOf("30 mm", "10 mm", "40 mm")))
        val pointC = add("c", Datum.Point(listOf("30 mm", "30 mm", "40 mm")))
        val high = add("high", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm")))
        val higher = add("higher", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "60 mm")))
        val front = add("front", Datum.Plane(SketchPlane.XZ))
        val side = add("side", Datum.Plane(SketchPlane.YZ))
        val upright = add("upright", Datum.Line(Axis.Z, listOf("10 mm", "10 mm", "0 mm")))
        val sketch = made.adding("outline", SketchFeature(lines(listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 10.0, 0.0 to 10.0), closed = true)))
            .let { (part, id) ->
                made = part
                id
            }
        val element = made.addingElement("boss").let { (part, id) ->
            made = part
            id
        }
        val disc = made.adding(
            "disc",
            ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "5 mm", origin = listOf("100 mm", "100 mm", "0 mm")),
            element = element,
        ).let { (part, id) ->
            made = part
            id
        }

        private val secondBoss = made.addingElement("boss 2").let { (part, id) ->
            made = part
            id
        }
        private val secondDisc = made.adding(
            "disc 2",
            ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "5 mm", origin = listOf("130 mm", "100 mm", "0 mm")),
            element = secondBoss,
        ).let { (part, id) ->
            made = part
            id
        }

        // A fillet of both discs whole, each in an element of its own.
        val across = made.adding("rounds", BlendFeature(emptyList(), "1 mm", bodies = listOf(BodyId(disc.value), BodyId(secondDisc.value))))
            .let { (part, id) ->
                made = part
                id
            }

        val image = made.adding("plan", ImageFeature(onePixel(), width = "20 mm")).let { (part, id) ->
            made = part
            id
        }

        val session = Session(made, SampleModel.TITLE)
        val workspace = Workspace(session)
        val plate = FeatureId("F1")
        private val pickables = Pickables(session.view.shown)

        fun corner(x: Double, y: Double, z: Double): VertexKey = session.evaluation.solids.getValue(BodyId("F1")).edges
            .flatMap { listOf(it.startVertex, it.endVertex) }.first { it.position == Vec3(x, y, z) }.let { VertexKey("F1", it, emptySet()) }

        fun edge(from: Vec3, to: Vec3): EdgeKey = pickables.edges.map { it.key }.first { key ->
            key.body == "F1" && key.edge.curve is Line &&
                setOf(key.edge.startVertex.position, key.edge.endVertex.position) == setOf(from, to)
        }

        val rim: EdgeKey get() = pickables.edges.map { it.key }.first { it.body == "F1" && it.edge.curve is Circle }

        fun face(normal: Vec3, through: Vec3): FaceKey = session.view.shown.faces.first { key ->
            val plane = key.face.surface as? Plane
            key.body == "F1" && plane != null && (plane.frame.z.normalized() cross normal).length < 1e-9 &&
                kotlin.math.abs((through - plane.frame.origin) dot normal) < 1e-9
        }

        val hole: FaceKey get() = session.view.shown.faces.first { it.body == "F1" && it.face.surface is Cylinder }

        fun offered(pick: Fixture.() -> Selection): Set<String> {
            session.view.select(pick())
            return workspace.offers.now(workspace).map { it.second.title }.toSet()
        }
    }

    private val fixture = Fixture()

    companion object {
        private const val STANDARDS = "../docs/ux-standards.md"
        private const val SECTION = "## 14."

        private fun row(selection: String, pick: Fixture.() -> Selection) = selection to pick

        private val TOP = Vec3(0.0, 0.0, 1.0)
        private val FRONT = Vec3(0.0, -1.0, 0.0)
        private val LEFT = Vec3(-1.0, 0.0, 0.0)
        private val BOTTOM = Vec3(0.0, 0.0, -1.0)
        private val ORIGIN = Vec3.ZERO
        private val X_END = Vec3(70.0, 0.0, 0.0)
        private val Y_END = Vec3(0.0, 40.0, 0.0)
        private val UP_END = Vec3(0.0, 0.0, 20.0)
        private val TOP_FAR = Vec3(70.0, 40.0, 20.0)
        private val BACK_TOP = Vec3(0.0, 40.0, 20.0)

        /** How each kind of selection in the standard's table is picked in the fixture. */
        private val PICKS: Map<String, Fixture.() -> Selection> = mapOf(
            row("1 vertex") {
                Selection.Vertices(listOf(corner(0.0, 0.0, 0.0)))
            },
            row("2 vertices") {
                Selection.Vertices(listOf(corner(0.0, 0.0, 0.0), corner(70.0, 40.0, 20.0)))
            },
            row("3 vertices") {
                Selection.Vertices(listOf(corner(0.0, 0.0, 0.0), corner(70.0, 0.0, 0.0), corner(0.0, 40.0, 0.0)))
            },
            row("4 vertices") {
                Selection.Vertices(listOf(corner(0.0, 0.0, 0.0), corner(70.0, 0.0, 0.0), corner(0.0, 40.0, 0.0), corner(70.0, 40.0, 0.0)))
            },
            row("1 construction point") {
                Selection.Feature(pointA)
            },
            row("2 construction points") {
                picked(datums = listOf(pointA, pointB))
            },
            row("3 construction points") {
                picked(datums = listOf(pointA, pointB, pointC))
            },
            row("vertex and construction point") {
                picked(vertices = listOf(corner(0.0, 0.0, 0.0)), datums = listOf(pointA))
            },
            row("1 straight edge") {
                Selection.Edges(listOf(edge(ORIGIN, X_END)))
            },
            row("2 straight edges meeting") {
                Selection.Edges(listOf(edge(ORIGIN, X_END), edge(ORIGIN, Y_END)))
            },
            row("2 straight edges apart, not in one plane") {
                Selection.Edges(listOf(edge(ORIGIN, X_END), edge(UP_END, BACK_TOP)))
            },
            row("circle edge") {
                Selection.Edges(listOf(rim))
            },
            row("straight edge and vertex off it") {
                picked(edges = listOf(edge(ORIGIN, X_END)), vertices = listOf(corner(0.0, 40.0, 20.0)))
            },
            row("flat face") {
                Selection.Faces(listOf(face(TOP, TOP_FAR)))
            },
            row("2 flat faces meeting") {
                Selection.Faces(listOf(face(TOP, TOP_FAR), face(FRONT, ORIGIN)))
            },
            row("2 parallel flat faces") {
                Selection.Faces(listOf(face(TOP, TOP_FAR), face(BOTTOM, ORIGIN)))
            },
            row("3 flat faces meeting") {
                Selection.Faces(listOf(face(TOP, TOP_FAR), face(FRONT, ORIGIN), face(LEFT, ORIGIN)))
            },
            row("cylindrical face") {
                Selection.Faces(listOf(hole))
            },
            row("flat and cylindrical face") {
                Selection.Faces(listOf(face(TOP, TOP_FAR), hole))
            },
            row("flat face and vertex") {
                picked(faces = listOf(face(TOP, TOP_FAR)), vertices = listOf(corner(0.0, 0.0, 0.0)))
            },
            row("construction plane") {
                Selection.Feature(high)
            },
            row("image") {
                Selection.Feature(image)
            },
            row("2 construction planes meeting") {
                picked(datums = listOf(high, front))
            },
            row("2 parallel construction planes") {
                picked(datums = listOf(high, higher))
            },
            row("3 construction planes meeting") {
                picked(datums = listOf(high, front, side))
            },
            row("construction plane and flat face") {
                picked(faces = listOf(face(FRONT, ORIGIN)), datums = listOf(high))
            },
            row("construction line") {
                Selection.Feature(upright)
            },
            row("construction line and plane") {
                picked(datums = listOf(upright, high))
            },
            row("construction line and point") {
                picked(datums = listOf(upright, pointB))
            },
            row("construction line and flat face") {
                picked(faces = listOf(face(TOP, TOP_FAR)), datums = listOf(upright))
            },
            row("construction plane and point") {
                picked(datums = listOf(high, pointA))
            },
            row("volume") {
                Selection.Body(BodyId("F1"))
            },
            row("extrusion") {
                Selection.Feature(plate)
            },
            row("volume and flat face") {
                Selection.Rows(listOf(Selection.Body(BodyId("F1")), Selection.Faces(listOf(face(TOP, TOP_FAR)))))
            },
            row("volume and cylindrical face") {
                Selection.Rows(listOf(Selection.Body(BodyId("F1")), Selection.Faces(listOf(hole))))
            },
            row("volume and straight edge") {
                Selection.Rows(listOf(Selection.Body(BodyId("F1")), Selection.Edges(listOf(edge(ORIGIN, Vec3(0.0, 0.0, 20.0))))))
            },
            row("volume and construction plane") {
                Selection.Rows(listOf(Selection.Feature(plate), Selection.Feature(high)))
            },
            row("volume and construction line") {
                Selection.Rows(listOf(Selection.Feature(plate), Selection.Feature(upright)))
            },
            row("2 volumes") {
                Selection.Rows(listOf(Selection.Feature(plate), Selection.Feature(disc)))
            },
            row("flat face and straight edge") {
                picked(faces = listOf(face(TOP, TOP_FAR)), edges = listOf(edge(ORIGIN, Vec3(0.0, 0.0, 20.0))))
            },
            row("sketch") {
                Selection.Feature(sketch)
            },
            row("element") {
                Selection.Element(element)
            },
            row("fillet across elements") {
                Selection.Feature(across)
            },
            row("part") { Selection.Part(session.active) },
            row("assembly") {
                if (session.document.assemblies.isEmpty()) {
                    val (added, id) = session.document.addingAssembly("Kit")
                    session.changeDocument(added.movingPart(session.active, id))
                }
                Selection.Assembly(session.document.assemblies.single().id)
            },
        )
    }
}
