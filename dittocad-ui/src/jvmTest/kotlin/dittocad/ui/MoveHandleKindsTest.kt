package dittocad.ui

import dittocad.model.document.Axis
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.document.DraftFeature
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FaceReference
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.MirrorFeature
import dittocad.model.document.PatternFeature
import dittocad.model.document.Placement
import dittocad.model.document.PlaneCutFeature
import dittocad.model.document.PlaneReference
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchDefinition
import dittocad.model.document.SketchFeature
import dittocad.model.document.SketchPlane
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every selectable thing with a placement shows the move handle when selected and moves by it (owner reports 273,
 * 180, 185, 208): each kind listed here, so a new kind cannot go without.
 */
class MoveHandleKindsTest {
    private val plate = FeatureId("F1")
    private val block = FeatureId("F2")

    private fun Session.added(name: String, definition: FeatureDefinition): Selection {
        add(name, definition)
        return Selection.Feature(part.features.last().id)
    }

    /** Every kind of thing that has a placement, by what it is, selected as a user selects it. */
    private fun kinds(): Map<String, Session.() -> Selection> = mapOf(
        "an extrusion of a rectangle" to { Selection.Feature(plate) },
        "an extrusion of a circle" to {
            added("pin", ExtrudeFeature(ProfileDefinition.Circle("5 mm"), "10 mm", origin = listOf("0 mm", "0 mm", "20 mm")))
        },
        "a code volume" to { Selection.Feature(block) },
        "a sketch on a principal plane" to { added("sketch", SketchFeature(SketchDefinition())) },
        "a construction plane" to
            { added("plane", ConstructionFeature(Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "5 mm")))) },
        "a construction line" to { added("line", ConstructionFeature(Datum.Line(Axis.X))) },
        "a construction ray" to { added("ray", ConstructionFeature(Datum.Line(Axis.X, runs = Direction.ALONG))) },
        "a construction point" to { added("point", ConstructionFeature(Datum.Point())) },
        "a draft's neutral plane" to { added("draft", DraftFeature(listOf(FaceReference("F1.side0")))) },
        "a pattern's centre" to { added("ring", PatternFeature(plate, Placement.Around(Axis.Z))) },
        "a mirror's principal plane" to { added("mirror", MirrorFeature(plate, PlaneReference.Principal(SketchPlane.YZ))) },
        "a cut by a principal plane" to { added("slice", PlaneCutFeature(PlaneReference.Principal(SketchPlane.YZ))) },
        "an element made of a code volume" to {
            makeElementOf(block)
            view.selection
        },
        "an element holding elements" to {
            makeElementOf(block)
            val inner = (view.selection as Selection.Element).id
            val (withOuter, outer) = part.addingElement("outer")
            change(withOuter.copy(elements = withOuter.elements.map { if (it.id == inner) it.copy(parent = outer) else it }))
            Selection.Element(outer)
        },
    )

    @Test
    fun everyKindWithAPlacementShowsTheMoveHandleAndMovesByIt() {
        val missing = kinds().mapNotNull { (kind, select) ->
            val fresh = Session(SampleModel.document(), SampleModel.TITLE)
            fresh.takeKind(kind, select)
        }
        assertEquals(emptyList(), missing, "kinds without a working move handle")
    }

    /** What is wrong with [kind]'s move handle in this sample, or null where it shows and moves. */
    private fun Session.takeKind(kind: String, select: Session.() -> Selection): String? {
        view.select(select())
        val (key, handles) = handlesShown(this) ?: return "$kind: no handles"
        val arrow = handles.firstOrNull { it.gizmoAxis != null } ?: return "$kind: no move handle among ${handles.map { it.name }}"
        val before = document
        arrow.drag(arrow.length + 5.0)?.let { dragTo(key, it) }
        return "$kind: a drag changed nothing".takeIf { document == before }
    }

    @Test
    fun theListNamesEveryKind() {
        assertEquals(KINDS, kinds().size, "every kind with a placement is listed")
    }

    private companion object {
        // Extrusions of a rectangle and a circle, code, a sketch, four kinds of construction geometry, a draft, a
        // pattern, a mirror, a cut by a plane, and two kinds of element. The part being edited is the frame the view
        // draws in, so it has no move handle there; another part moves where the parts stand together.
        const val KINDS = 14
    }
}
