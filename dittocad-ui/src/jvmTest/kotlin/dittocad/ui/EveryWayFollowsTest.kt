package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Plane
import dittocad.kernel.math.Vec3
import dittocad.model.document.Axis
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionFeature
import dittocad.model.document.Datum
import dittocad.model.document.ExtrudeFeature
import dittocad.model.document.FeatureId
import dittocad.model.document.HandleOwner
import dittocad.model.document.Operation
import dittocad.model.document.Part
import dittocad.model.document.ProfileDefinition
import dittocad.model.document.SketchPlane
import dittocad.model.evaluation.DatumGeometry
import dittocad.viewport.EdgeKey
import dittocad.viewport.FaceKey
import dittocad.viewport.VertexKey
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * CON-03 (Model: links, one link mechanism): every construction way ties what it makes to what was picked, volume and
 * construction picks alike. Each way is run on its picks, then everything picked is moved together; what it made moves
 * just as far, turned none, as anything tied to what it was made from does.
 */
class EveryWayFollowsTest {
    private var part = Part()
        .adding("plate", ExtrudeFeature(ProfileDefinition.Rectangle("60 mm", "40 mm"), "20 mm")).first
        .adding("hole", ExtrudeFeature(ProfileDefinition.Circle("8 mm"), "-10 mm", origin = HOLE, operation = Operation.Cut())).first

    private fun add(name: String, datum: Datum): FeatureId = part.adding(name, ConstructionFeature(datum)).let { (next, id) ->
        part = next
        id
    }

    private val pointA = add("a", Datum.Point(listOf("10 mm", "10 mm", "40 mm")))
    private val pointB = add("b", Datum.Point(listOf("30 mm", "10 mm", "40 mm")))
    private val pointC = add("c", Datum.Point(listOf("10 mm", "30 mm", "40 mm")))
    private val high = add("high", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "50 mm")))
    private val higher = add("higher", Datum.Plane(SketchPlane.XY, listOf("0 mm", "0 mm", "60 mm")))
    private val front = add("front", Datum.Plane(SketchPlane.XZ, listOf("0 mm", "-10 mm", "0 mm")))
    private val side = add("side", Datum.Plane(SketchPlane.YZ, listOf("-10 mm", "0 mm", "0 mm")))
    private val upright = add("upright", Datum.Line(Axis.Z, listOf("10 mm", "10 mm", "0 mm")))
    private val beside = add("beside", Datum.Line(Axis.Z, listOf("30 mm", "10 mm", "0 mm")))
    private val across = add("across", Datum.Line(Axis.X, listOf("0 mm", "20 mm", "45 mm")))
    private val session = Session(part, "every way")
    private val workspace = Workspace(session)

    private val plate get() = session.evaluation.solids.getValue(BodyId("F1"))

    private fun corner(x: Double, y: Double, z: Double): VertexKey =
        VertexKey("F1", plate.edges.flatMap { listOf(it.startVertex, it.endVertex) }.first { it.position == Vec3(x, y, z) }, emptySet())

    private fun edge(from: Vec3, to: Vec3): EdgeKey = Pickables(session.view.shown).edges.map { it.key }.first { key ->
        key.body == "F1" && setOf(key.edge.startVertex.position, key.edge.endVertex.position) == setOf(from, to)
    }

    private fun flat(normal: Vec3, at: Double): FaceKey = session.scene.faces.first { key ->
        val plane = key.body == "F1" && key.face.surface is Plane
        plane && ((key.face.surface as Plane).frame.z.normalized() cross normal).length < NEAR &&
            abs(abs((key.face.surface as Plane).frame.origin dot normal) - at) < NEAR
    }

    private val round get() = session.scene.faces.first { it.body == "F1" && it.face.surface is Cylinder }

    private val rim get() = Pickables(session.view.shown).edges.map { it.key }
        .first { it.body == "F1" && (it.edge.curve as? Circle)?.frame?.origin?.z?.let { z -> abs(z - TOP) < NEAR } == true }

    private val rimPoint get() = VertexKey("F1", rim.edge.startVertex, emptySet())

    private val top get() = flat(Vec3.Z, TOP)
    private val left get() = flat(Vec3.X, 0.0)
    private val right get() = flat(Vec3.X, WIDTH)
    private val near get() = flat(Vec3.Y, 0.0)
    private val topFront get() = edge(Vec3(0.0, 0.0, TOP), Vec3(WIDTH, 0.0, TOP))
    private val topLeft get() = edge(Vec3(0.0, 0.0, TOP), Vec3(0.0, DEPTH, TOP))
    private val upLeft get() = edge(Vec3(0.0, 0.0, 0.0), Vec3(0.0, 0.0, TOP))
    private val upRight get() = edge(Vec3(WIDTH, 0.0, 0.0), Vec3(WIDTH, 0.0, TOP))
    private val far get() = corner(WIDTH, DEPTH, TOP)
    private val origin get() = corner(0.0, 0.0, 0.0)
    private val farBottom get() = corner(WIDTH, DEPTH, 0.0)

    /** Each way, by its command, with what it is run on picked from the volume, and from construction where it reads it. */
    private val ways: List<Triple<String, (() -> Selection)?, (() -> Selection)?>> = listOf(
        Triple(Commands.PLANE_ON_FACE, { picked(faces = listOf(top)) }, null),
        Triple(Commands.PLANE_THROUGH_POINTS, {
            picked(vertices = listOf(origin, far, farBottom))
        }, { picked(datums = listOf(pointA, pointB, pointC)) }),
        Triple(HoldTools.PLANE_THROUGH_LINE_AND_POINT, {
            picked(edges = listOf(topFront), vertices = listOf(far))
        }, { picked(datums = listOf(upright, pointB)) }),
        Triple(HoldTools.PLANE_THROUGH_LINES, { picked(edges = listOf(topFront, topLeft)) }, { picked(datums = listOf(upright, beside)) }),
        Triple(HoldTools.PLANE_NORMAL_TO_LINE, {
            picked(edges = listOf(topFront), vertices = listOf(far))
        }, { picked(datums = listOf(upright, pointB)) }),
        Triple(HoldTools.PLANE_PARALLEL_THROUGH_POINT, {
            picked(faces = listOf(left), vertices = listOf(far))
        }, { picked(datums = listOf(high, pointA)) }),
        Triple(HoldTools.PLANE_MIDWAY, { picked(faces = listOf(left, right)) }, { picked(datums = listOf(high, higher)) }),
        Triple(HoldTools.PLANE_MIDWAY, { picked(faces = listOf(top, near)) }, { picked(datums = listOf(high, front)) }),
        Triple(HoldTools.PLANE_AT_ANGLE, { picked(edges = listOf(topFront)) }, { picked(datums = listOf(across)) }),
        Triple(HoldTools.PLANE_OFFSET, null, { picked(datums = listOf(high)) }),
        Triple(HoldTools.PLANE_TANGENT, { picked(faces = listOf(round), vertices = listOf(far)) }, null),
        Triple(HoldTools.PLANE_SQUARE_TO_CURVE, { picked(edges = listOf(rim), vertices = listOf(rimPoint)) }, null),
        Triple(HoldTools.PLANE_OF_CIRCLE, { picked(edges = listOf(rim)) }, null),
        Triple(Commands.LINE_ALONG_EDGE, { picked(edges = listOf(topFront)) }, null),
        Triple(Commands.LINE_THROUGH_POINT, { picked(vertices = listOf(far)) }, { picked(datums = listOf(pointA)) }),
        Triple(HoldTools.LINE_FROM_POINTS, { picked(vertices = listOf(origin, far)) }, { picked(datums = listOf(pointA, pointB)) }),
        Triple(Commands.LINE_WHERE_PLANES_MEET, { picked(faces = listOf(top, near)) }, { picked(datums = listOf(high, front)) }),
        Triple(Commands.LINE_FROM_CYLINDER, { picked(faces = listOf(round)) }, null),
        Triple(Commands.LINE_FROM_CIRCLE, { picked(edges = listOf(rim)) }, null),
        Triple(HoldTools.LINE_NORMAL, { picked(faces = listOf(top), vertices = listOf(far)) }, { picked(datums = listOf(high, pointA)) }),
        Triple(HoldTools.LINE_NORMAL_TO_LINE, {
            picked(edges = listOf(topFront), vertices = listOf(far))
        }, { picked(datums = listOf(upright, pointB)) }),
        Triple(HoldTools.LINE_PARALLEL, {
            picked(edges = listOf(topFront), vertices = listOf(far))
        }, { picked(datums = listOf(upright, pointB)) }),
        Triple(HoldTools.LINE_MIDWAY, { picked(edges = listOf(upLeft, upRight)) }, { picked(datums = listOf(upright, beside)) }),
        Triple(HoldTools.LINE_TANGENT_TO_CURVE, { picked(edges = listOf(rim), vertices = listOf(rimPoint)) }, null),
        Triple(Commands.POINT_AT_CORNER, { picked(vertices = listOf(far)) }, null),
        Triple(Commands.POINT_AT_MIDPOINT, { picked(vertices = listOf(origin, far)) }, { picked(datums = listOf(pointA, pointB)) }),
        Triple(Commands.POINT_AT_CENTRE, { picked(faces = listOf(round)) }, null),
        Triple(Commands.POINT_AT_CENTROID, {
            picked(vertices = listOf(origin, far, farBottom))
        }, { picked(datums = listOf(pointA, pointB, pointC)) }),
        Triple(HoldTools.POINT_WHERE_LINE_MEETS_PLANE, {
            picked(faces = listOf(top), edges = listOf(upRight))
        }, { picked(datums = listOf(upright, high)) }),
        Triple(HoldTools.POINT_WHERE_PLANES_MEET, {
            picked(faces = listOf(top, left, near))
        }, { picked(datums = listOf(high, front, side)) }),
    )

    @Test
    fun everyWayIsListed() {
        val listed = ways.map { it.first }.toSet() + HoldTools.POINT_ALONG
        assertEquals(
            HoldTools.ALL.flatMap { tool ->
                tool.ways.map { it.id }
            }.toSet(),
            listed,
            "every way but point along an edge, which waits on a place for its portion",
        )
    }

    @Test
    fun everyWayFollowsWhatWasPicked() {
        val failed = ways.flatMap { (way, volume, construction) ->
            listOfNotNull(volume?.let { follows(way, it, "volume") }, construction?.let { follows(way, it, "construction") })
        }
        assertEquals(emptyList(), failed)
    }

    /** What goes wrong with [way] run on [picks] and everything moved, named by [what] was picked; null where it follows. */
    private fun follows(way: String, picks: () -> Selection, what: String): String? {
        val start = session.document
        val had = session.part.features.map { it.id }.toSet()
        return try {
            session.view.select(picks())
            workspace.runCommand(way)
            val made = session.part.features.last().id
            if (made in had) "made nothing" else followsWhenMoved(made)
        } finally {
            session.changeDocument(start)
        }?.let { "$way on $what picks: $it" }
    }

    /** What goes wrong with [made] once everything picked is moved; null where it moves with it. */
    private fun followsWhenMoved(made: FeatureId): String? {
        if (session.document.snapLinks.none { it.handle.of == HandleOwner.Feature(made) }) return "tied to nothing"
        val before = checkNotNull(session.evaluation.datums[made])
        session.change(moved(session.part))
        val after = session.evaluation.datums[made]
        return when {
            session.evaluation.problems.isNotEmpty() -> "${session.evaluation.problems}"
            after == null -> "placed nothing once moved"
            else -> mismatch(before, after)
        }
    }

    /** Everything picked moved by [BY]: the volume's plate and hole, and every construction element it was not made by a way. */
    private fun moved(now: Part): Part = now.copy(
        features = now.features.map { feature ->
            when (val definition = feature.definition) {
                is ExtrudeFeature -> feature.copy(definition = definition.copy(origin = shifted(definition.origin)))
                is ConstructionFeature -> when (val datum = definition.datum) {
                    is Datum.Point -> feature.copy(definition = ConstructionFeature(datum.copy(origin = shifted(datum.origin))))
                    is Datum.Plane -> feature.copy(definition = ConstructionFeature(datum.copy(origin = shifted(datum.origin))))
                    is Datum.Line -> feature.copy(definition = ConstructionFeature(datum.copy(origin = shifted(datum.origin))))
                    else -> feature
                }.takeIf { feature.id in original } ?: feature
                else -> feature
            }
        },
    )

    private val original = part.features.map { it.id }.toSet()

    private fun shifted(at: List<String>): List<String> = at.zip(listOf(BY.x, BY.y, BY.z)) { written, by -> "$written + $by mm" }

    /** How [after] is not [before] carried by [BY], turned none; null where it is. */
    private fun mismatch(before: DatumGeometry, after: DatumGeometry): String? {
        fun off(one: Vec3, other: Vec3) = (one - other).length > NEAR
        return when (before) {
            is DatumGeometry.Point -> "point at ${after.let { it as DatumGeometry.Point }.at}, not ${before.at + BY}"
                .takeIf { off((after as DatumGeometry.Point).at, before.at + BY) }
            is DatumGeometry.Line -> (after as DatumGeometry.Line).let { line ->
                val way = before.direction.normalized()
                val turned = off(line.direction.normalized(), way)
                val shifted = ((line.origin - (before.origin + BY)) cross way).length > NEAR
                "line through ${line.origin} along ${line.direction}, not ${before.origin + BY} along $way".takeIf { turned || shifted }
            }
            is DatumGeometry.Plane -> (after as DatumGeometry.Plane).frame.let { frame ->
                val normal = before.frame.z.normalized()
                val turned = off(frame.z.normalized(), normal) || off(frame.x.normalized(), before.frame.x.normalized())
                val shifted = abs((frame.origin - (before.frame.origin + BY)) dot normal) > NEAR
                "plane at ${frame.origin} facing ${frame.z}, not ${before.frame.origin + BY} facing $normal".takeIf { turned || shifted }
            }
        }
    }

    private fun abs(value: Double) = kotlin.math.abs(value)

    private companion object {
        val HOLE = listOf("30 mm", "20 mm", "20 mm")
        val BY = Vec3(5.0, 3.0, 2.0)
        const val TOP = 20.0
        const val WIDTH = 60.0
        const val DEPTH = 40.0
        const val NEAR = 1e-4
    }
}
