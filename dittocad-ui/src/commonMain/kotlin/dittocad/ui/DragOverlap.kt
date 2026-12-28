package dittocad.ui

import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.topology.PlacedOverlap
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.PlacedPartBoxes
import kotlin.concurrent.Volatile

internal class DragOverlap(private val session: Session) {
    private class Step(
        val document: Document,
        val evaluated: Evaluated,
        val before: PlacedPartBoxes?,
        val moving: Set<PartId>,
        val together: Boolean,
        val words: Pair<String, String>,
    )

    private class Reading(val a: PartId, val b: PartId, val answer: Outcome<Double>)

    private class Measured(val boxes: PlacedPartBoxes?, val readings: List<Reading>)

    @Volatile
    private var latest: Step? = null
    private var busy = false

    var compared = 0
        private set

    fun clear() {
        latest = null
    }

    fun request(moving: Set<PartId>, together: Boolean) {
        val words = session.view.partDragSays ?: return
        val document = session.document
        if (!session.checksCollisions || document.ignoreOverlaps) return
        val step = Step(document, session.evaluated, session.keptBoxes, moving, together, words)
        latest = step
        if (!busy) start(step)
    }

    private fun start(step: Step) {
        busy = true
        session.evaluations.runAside({ measure(step) }) { measured ->
            busy = false
            val next = latest ?: return@runAside
            if (next !== step) start(next) else show(step, measured)
        }
    }

    private fun show(step: Step, measured: Measured) {
        latest = null
        if (session.document !== step.document || !session.gesturing || session.view.partDragSays != step.words) return
        if (!session.checksCollisions) return
        session.keptBoxes = measured.boxes
        compared += measured.readings.size
        val details = measured.readings.mapNotNull { words(it, step) }
        if (details.isNotEmpty()) {
            val note = step.words.second + ": " + details.joinToString()
            session.view.partDragSays = step.words.first to note
        }
    }

    private fun measure(step: Step): Measured {
        if (latest !== step) return Measured(null, emptyList())
        val document = step.document
        val boxes = PlacedPartBoxes.of(
            document,
            { step.evaluated.resultOf(it)?.evaluation?.bodies?.values.orEmpty() },
            { step.evaluated.resultOf(it)?.evaluation ?: it },
            step.evaluated.parts,
            step.before,
        )
        return Measured(boxes, readings(step, boxes))
    }

    private fun readings(step: Step, boxes: PlacedPartBoxes): List<Reading> {
        val document = step.document
        val pairs = buildList {
            for (a in step.moving) {
                if (searchIgnores(document, a)) continue
                val one = boxes[a] ?: continue
                boxes.overlapping(one.box, 0.0) { b, _ ->
                    val both = b in step.moving
                    if (both && (step.together || document.partPlaces.getValue(a) >= document.partPlaces.getValue(b))) return@overlapping
                    if (!searchIgnores(document, b)) add(a to b)
                }
            }
        }
        val search = PlacedOverlap { latest === step }
        return pairs.sortedBy { document.partPlaces.getValue(it.second) }.map { (a, b) ->
            if (latest !== step) return emptyList()
            val answer = search.volume(
                checkNotNull(step.evaluated.resultOf(a)).solids,
                checkNotNull(step.evaluated.resultOf(b)).solids,
                checkNotNull(boxes[a]).at,
                checkNotNull(boxes[b]).at,
            ) ?: return emptyList()
            Reading(a, b, answer)
        }
    }

    private fun words(reading: Reading, step: Step): String? {
        val a = step.document.part(reading.a).name
        val b = step.document.part(reading.b).name
        return when (val answer = reading.answer) {
            is Outcome.Done -> answer.value.takeIf { it > 0.0 }?.let {
                val parts = if (step.moving.size == 1) "in $b" else "$a, $b"
                "$parts (${Language.spoken.overlap()}: ${Units.shown.volume(it)})"
            }
            is Outcome.Failed -> Language.spoken.andCouldNotBeCompared(a, b, answer.failure.message)
        }
    }
}
