package dittocad.ui

import dittocad.model.document.Anchor
import dittocad.model.document.HandleNames
import dittocad.model.evaluation.Tie

/**
 * The link parts of the construction ways [ConstructionTies] leaves (CON-03; Model: links, one link mechanism): lines
 * through a point, parallel, normal and midway; a plane through three points; points midway between and at the
 * centroid of points. Null where a pick is one no link names, the way then placing it by numbers alone.
 */
internal object MoreConstructionTies {
    fun lineThroughPoint(session: Session): List<Tie>? = session.pickedPlaces().points.singleOrNull()?.let(::located)

    fun lineParallel(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        ties(picked.points.singleOrNull(), picked.lines.singleOrNull())
    }

    fun lineNormal(session: Session): List<Tie>? = session.pickedPlaces().let { picked ->
        ties(picked.points.singleOrNull(), picked.planes.singleOrNull())
    }

    fun lineMidway(session: Session): List<Tie>? = session.pickedPlaces().lines.takeIf { it.size == 2 }?.let { (a, b) ->
        ties(Anchor.Between(session.active, listOf(a ?: return null, b ?: return null)), a)
    }

    /** At the first point, square to the ways to the other two, its own X aimed at the second, as the plane is made. */
    fun planeThroughPoints(session: Session): List<Tie>? = session.pickedPlaces().points.takeIf { it.size == THREE }?.let { points ->
        val (a, b, c) = points.map { it ?: return null }
        val ways = listOf(b, c).map { Anchor.Between(session.active, listOf(a, it)) }
        val square = Anchor.Square(session.active, ways)
        ties(a, square)?.plus(Tie(listOf(HandleNames.AIMING), b))
    }

    fun pointMidway(session: Session): List<Tie>? = session.pickedPlaces().points.takeIf { it.size == 2 }?.let { (a, b) ->
        located(Anchor.Between(session.active, listOf(a ?: return null, b ?: return null)))
    }

    /** The centroid of the points, each taken in turn: the k-th pulls the centroid of those before it a k-th of the way to it. */
    fun pointAtCentroid(session: Session): List<Tie>? = session.pickedPlaces().points.takeIf { it.size >= THREE }?.let { points ->
        val all = points.map { it ?: return null }
        located(
            all.drop(1).foldIndexed(all.first()) { index, centroid, next ->
                Anchor.Between(session.active, listOf(centroid, next), share = 1.0 / (index + 2))
            },
        )
    }

    private const val THREE = 3
}
