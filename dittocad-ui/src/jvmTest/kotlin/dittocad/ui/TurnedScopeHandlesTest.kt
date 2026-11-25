package dittocad.ui

import dittocad.kernel.math.Vec3
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.Element
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureDefinition
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.sphere
import dittocad.viewport.Annotation
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A rectangle, a circle and a ball drawn within an element that is turned show their size handles and sizes where the
 * volume stands, turned with the element, as the engine builds it: each handle on a face of the volume, pointing out of
 * it, and each size on the volume's box.
 */
class TurnedScopeHandlesTest {
    private fun sessionWith(definition: FeatureDefinition): Pair<Session, FeatureId> {
        val (withElement, element) = Part().addingElement("turned")
        val turned = withElement.copy(elements = withElement.elements.map { if (it.id == element) turnedAboutX(it) else it })
        val (part, feature) = turned.adding("made", definition, element = element)
        return Session(part, "turned") to feature
    }

    private fun turnedAboutX(element: Element) =
        element.copy(location = listOf("5 mm", "0 mm", "0 mm"), rotation = listOf("90 deg", "0 deg", "0 deg"))

    /** The size handles [feature] shows, each checked to stand on a face of what it makes, pointing out of it there. */
    private fun assertHandlesOnTheVolume(session: Session, feature: FeatureId, names: Set<String>) {
        session.view.select(Selection.Feature(feature))
        val body = session.evaluation.bodies.getValue(BodyId(feature.value))
        val handles = handlesShown(session)?.second.orEmpty().filter { it.name in names }
        assertTrue(handles.isNotEmpty(), "size handles shown")
        handles.forEach { handle ->
            val on = body.faces.any { face ->
                val surface = face.surface
                abs(surface.signedDistance(handle.at)) <= ON &&
                    (face.normalAt(handle.at) dot handle.direction.normalized()) >= 1 - ON
            }
            assertTrue(on, "${handle.name} at ${handle.at} pointing ${handle.direction} lies on the volume, ${body.bounds}")
        }
    }

    @Test
    fun aRectanglesSizeHandlesStandOnItsVolumeTurnedWithItsElement() {
        val (session, post) = sessionWith(ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "6 mm"), "20 mm"))
        val bounds = session.evaluation.bodies.getValue(BodyId(post.value)).bounds
        assertEquals(-20.0, bounds.min.y, 1e-9, "the element turns the post's sweep to -y")
        assertHandlesOnTheVolume(session, post, SIZES)
    }

    @Test
    fun aCirclesSizeHandlesStandOnItsVolumeTurnedWithItsElement() {
        val circle = ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "20 mm", origin = listOf("1 mm", "2 mm", "3 mm"))
        val (session, post) = sessionWith(circle)
        assertHandlesOnTheVolume(session, post, SIZES)
    }

    @Test
    fun aConstructionPointsMoveHandleStandsWhereItsOwnLocationCarriesIt() {
        val (made, point) = Part().adding("mark", ConstructionFeature(Datum.Point(listOf("1 mm", "2 mm", "3 mm"))))
        val part = made.updating(point) { it.copy(location = listOf("10 mm", "0 mm", "0 mm")) }
        val session = Session(part, "carried")
        val arrows = handlesOf(session, session.active, HandleOwner.Feature(point)).filter { it.name in HandleName.ORIGIN }
        assertEquals(3, arrows.size)
        arrows.forEach { arrow -> assertTrue((arrow.at - Vec3(11.0, 2.0, 3.0)).length <= ON, "${arrow.name} at ${arrow.at}") }
    }

    @Test
    fun anOriginsMoveHandleStandsWhereTheOriginIsWithArrowsAlongTheElementsAxes() {
        val circle = ExtrudeFeature(ProfileDefinition.Circle("4 mm"), "20 mm", origin = listOf("1 mm", "2 mm", "3 mm"))
        val (session, post) = sessionWith(circle)
        val arrows = handlesOf(session, session.active, HandleOwner.Feature(post)).filter { it.name in HandleName.ORIGIN }
        assertEquals(3, arrows.size)
        arrows.forEach { arrow ->
            // Turned a quarter about X from (5, 0, 0): its own (1, 2, 3) stands at (6, -3, 2), its own y up z and z along -y.
            assertTrue((arrow.at - Vec3(6.0, -3.0, 2.0)).length <= ON, "${arrow.name} at ${arrow.at}")
        }
        val turned = listOf(Vec3.X, Vec3(0.0, 0.0, 1.0), Vec3(0.0, -1.0, 0.0))
        arrows.forEachIndexed { axis, arrow ->
            assertTrue((arrow.direction - turned[axis]).length <= ON, "${arrow.name} along ${arrow.direction}")
        }
    }

    @Test
    fun aBallsRadiusHandleStandsOnItsSurfaceTurnedWithItsElement() {
        val (session, ball) = sessionWith(sphere("5 mm", listOf("0 mm", "0 mm", "10 mm")))
        assertHandlesOnTheVolume(session, ball, setOf(HandleName.RADIUS))
    }

    @Test
    fun aRectanglesSizesLieOnItsVolumeTurnedWithItsElement() {
        val (session, post) = sessionWith(ExtrudeFeature(ProfileDefinition.Rectangle("10 mm", "6 mm"), "20 mm"))
        val box = session.evaluation.bodies.getValue(BodyId(post.value)).bounds
        val made = session.part.feature(post)
        val sizes =
            drivenSizes(made, session.evaluation.parameters.inScope, session.view.camera, scope = session.evaluation.frameOf(made.element))
        assertEquals(3, sizes.size, "width, height and distance")
        sizes.flatMap { it.annotation.ends() }.forEach { point -> assertTrue(box.contains(point, ON), "$point within $box") }
    }

    private fun Annotation.ends(): List<Vec3> = when (this) {
        is Annotation.Span -> listOf(from, to)
        is Annotation.Radius -> listOf(centre, to)
        is Annotation.Note -> listOf(at)
        is Annotation.Angle -> listOf(vertex)
    }

    private companion object {
        val SIZES = setOf(
            HandleName.DISTANCE,
            HandleName.WIDTH,
            HandleName.HEIGHT,
            HandleName.RADIUS,
            HandleName.WIDTH_START,
            HandleName.HEIGHT_START,
            HandleName.START,
        )
        const val ON = 1e-6
    }
}
