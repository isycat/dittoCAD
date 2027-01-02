package dittocad.desktop

import dittocad.exchange.step.SolidUse
import dittocad.exchange.step.StepException
import dittocad.exchange.step.StepSplit
import dittocad.kernel.math.Transform
import dittocad.kernel.math.Vec3
import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.evaluation.Joining
import dittocad.model.exchange.StepDocuments
import dittocad.revision.BUILD_LABEL
import dittocad.ui.AbsentBoards
import dittocad.ui.BoardChoice
import dittocad.ui.BoardProject
import dittocad.ui.BoardReader
import dittocad.ui.BoardSnapshot
import dittotrace.board.ExtrudedModel
import dittotrace.board.Footprint
import dittotrace.board.fabrication.ExportStamp
import dittotrace.board.fabrication.step.ModelSource
import dittotrace.board.fabrication.step.StepOptions
import dittotrace.board.fabrication.step.boardStepFile
import dittotrace.board.project.OpenedBoard
import dittotrace.board.rules.RuleBook
import dittotrace.board.view.BoardView
import dittotrace.board.view.FootprintItem
import dittotrace.board.view.ViaItem
import dittotrace.expressions.Surroundings
import dittotrace.geometry.Point
import dittotrace.model.Uuid
import dittotrace.project.Project
import dittotrace.project.ProjectBoard
import dittotrace.project.ProjectError
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/** Read a single saved snapshot. Models resolve inside that snapshot, never against the machine's files. */
internal object TraceBoards : BoardReader {
    override fun read(bytes: ByteArray, selection: List<BoardLink>): List<BoardSource> = snapshotAt(null, bytes, selection).complete()

    override fun snapshotAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): BoardSnapshot =
        projectAt(place, bytes).read(selection)

    override fun projectAt(place: String?, bytes: ByteArray): BoardProject = from {
        require(Project.isProject(bytes)) { "Expected a project saved as one file" }
        Project.read(bytes)
    }

    fun from(snapshot: () -> Project): BoardProject = reading {
        val saved = snapshot()
        val choices = saved.head.boards.map { BoardChoice(BoardLink(it.file, it.scope.variant.ifEmpty { null }), it.name) }
        BoardProject(choices) { selection -> reading { saved.sources(selection, choices) } }
    }

    private fun <T> reading(read: () -> T): T = try {
        read()
    } catch (failed: ProjectError) {
        throw IllegalArgumentException(failed.message, failed)
    } catch (failed: StepException) {
        throw IllegalArgumentException(failed.message, failed)
    }

    private fun Project.sources(selection: List<BoardLink>, choices: List<BoardChoice>): BoardSnapshot {
        if (selection.isEmpty()) {
            val board = requireNotNull(head.boards.singleOrNull()) { "Expected one board in ${head.name}" }
            return BoardSnapshot(listOf(source(board, board.scope.variant)), choices = choices)
        }
        val byFile = head.boards.associateBy { it.file }
        val missing = selection.filterTo(mutableSetOf()) { it.board !in byFile }
        val available = selection.mapNotNull { key ->
            byFile[key.board]?.let { source(it, key.variant.orEmpty()) }
        }
        return BoardSnapshot(available, missing.takeIf { it.isNotEmpty() }?.let { AbsentBoards(head.name, it) }, choices)
    }

    private fun Project.source(board: ProjectBoard, variant: String): BoardSource {
        val opened = openBoard(board, World, variant)
        require(variant.isEmpty() || variant == board.scope.variant || variant in opened.board.variants) {
            "${board.name} has no variant $variant"
        }
        val components = opened.board.all<Footprint>()
        val step = boardStepFile(
            opened.rules.withBodies(components),
            StepOptions(hasUnfitted = false, hasViaHoles = true),
            ExportStamp(Instant.now().toString(), BUILD_LABEL, application = "dittoCAD"),
            ModelSource { path -> files[path.removePrefix("\${KIPRJMOD}/")] },
        )
        require(step.problems.isEmpty()) {
            step.problems.joinToString { problem ->
                listOf(problem.reference, problem.path, problem.kind.name).filter(String::isNotEmpty).joinToString(" ")
            }
        }
        val uses = StepSplit.of(step.file.content.decodeToString(), board.name)
        return opened.boardSource(board, variant, uses, components)
    }
}

private fun RuleBook.withBodies(parts: List<Footprint>): RuleBook {
    val plain = parts.filter { it.models.isEmpty() && it.height > 0 }
    if (plain.isEmpty()) return this
    val board = facts.board
    val raised = board.edited {
        plain.forEach { part ->
            this[board.handles.getValue(part.id)] = part.copy(models = listOf(ExtrudedModel(part.id, part.height)))
        }
    }
    return after(raised)
}

private fun OpenedBoard.boardSource(
    design: ProjectBoard,
    variant: String,
    uses: List<SolidUse>,
    footprints: List<Footprint>,
): BoardSource {
    val base = "${texts.project.name}_PCB"
    val byReference = footprints.groupBy { it.reference }
    val keys = componentKeys(footprints)
    val products = uses.groupBy { requireNotNull(it.outerUse) { "A solid of ${design.name} has no placement" } }
    val body = products.filterKeys { it == base || (it.startsWith("${base}_") && it.substringAfterLast('_').toIntOrNull() != null) }
    require(body.isNotEmpty() && body.keys.none { it in byReference }) { "Cannot identify the base of ${design.name}" }
    val placed = (products - body.keys).map { (reference, solids) ->
        val item = requireNotNull(byReference[reference]?.singleOrNull()) { "Cannot identify $reference on ${design.name}" }
        BoardProduct(reference, keys.getValue(item.id), solids, item.frame())
    }
    val all = listOf(BoardProduct(design.name, null, body.values.flatten())) + placed
    val drills = rules.facts.view.drillNames(keys)
    val parts = all.mapIndexed { index, product -> product.part(design.file, PartId("P${index + 1}"), drills) }
    val places = parts.zip(all) { part, product -> Joining.placeOf(part.id, product.frame) }
    val document = Document(parts = parts, nextPart = parts.size + 1, places = places)
    val ids = parts.zip(all).mapNotNull { (part, product) -> product.key?.let { part.id to it } }.toMap()
    return BoardSource(design.file, variant.ifEmpty { null }, document, parts.first().id, ids)
}

/** Extrusions are written in sheet coordinates. The footprint, not its first solid, locates the component. */
private fun Footprint.frame(): Transform {
    val origin = Vec3(at.x / NANOMETRES_PER_MM, -at.y.toDouble() / NANOMETRES_PER_MM, 0.0)
    val turn = Transform.rotation(Vec3.Z, transform.rotation.radians)
    val side = if (layer.isBack) Transform.rotation(Vec3.X, kotlin.math.PI) else Transform.IDENTITY
    return Transform.translation(origin) after turn after side
}

private class BoardProduct(val name: String, val key: String?, val solids: List<SolidUse>, val frame: Transform = Transform.IDENTITY) {
    fun part(file: String, id: PartId, drills: Map<Point, String>) = StepDocuments.partOf(
        solids.map { use ->
            val at = frame.inverse() after use.placing
            if (key == null) {
                SolidUse(name, namedBoardFaces(use.step, drills), at, material = use.material)
            } else {
                SolidUse(name, use.step, at, packed = use.packed, material = use.material)
            }
        },
        file,
        name,
    ).copy(id = id)
}

private fun BoardView.drillNames(keys: Map<Uuid, String>): Map<Point, String> {
    val holes = buildList {
        this@drillNames.forEach { item ->
            if (item is ViaItem) {
                add(item.hole.segment.a to "via/${item.item.id}")
            } else if (item is FootprintItem) {
                val pads = item.pads
                val counts = pads.groupingBy { it.item.number }.eachCount()
                for (pad in pads) {
                    val segment = pad.hole?.segment ?: continue
                    if (segment.a != segment.b) continue
                    val number = pad.item.number.takeIf { it.isNotBlank() && counts[it] == 1 }
                    add(segment.a to number?.let { "${keys.getValue(item.item.id)}/pad/$it" })
                }
            }
        }
    }
    return holes.groupBy({ it.first }, { it.second }).mapNotNull { (at, names) -> names.singleOrNull()?.let { at to it } }.toMap()
}

private fun componentKeys(parts: List<Footprint>): Map<Uuid, String> {
    val paths = parts.groupingBy { it.origin.path }.eachCount()
    val ambiguous = paths.filterValues { it > 1 }.keys.mapNotNull { it.steps.lastOrNull() }.toSet()
    return parts.associate { part ->
        val path = part.origin.path
        val symbol = path.steps.lastOrNull()
        val key = when {
            symbol == null || symbol in ambiguous -> "footprint/${part.id}"
            else -> "sheet$path"
        }
        part.id to key
    }
}

private object World : Surroundings {
    override fun now() = Instant.now().epochSecond

    override fun clockOffset(time: Long) = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochSecond(time)).totalSeconds

    override fun random() = Random.nextDouble()
}
