package dittocad.desktop

import dittocad.model.document.BoardLink
import dittocad.model.document.BoardSource
import dittocad.ui.BoardProject
import dittocad.ui.BoardReader
import dittocad.ui.BoardSnapshot
import dittocad.ui.DesktopFiles
import dittotrace.project.ProjectHead
import dittotrace.project.isHeadFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.nio.file.Path

internal class TraceLinks : BoardReader {
    private val projects = MutableStateFlow(Links())

    override fun read(bytes: ByteArray, selection: List<BoardLink>): List<BoardSource> = TraceBoards.read(bytes, selection)

    override fun snapshotAt(place: String?, bytes: ByteArray, selection: List<BoardLink>): BoardSnapshot =
        projectAt(place, bytes).read(selection)

    override fun projectAt(place: String?, bytes: ByteArray): BoardProject {
        if (place == null || !isHeadFile(bytes)) {
            return TraceBoards.projectAt(place, bytes).also {
                if (place != null) projects.update { links -> links.without(place) }
            }
        }
        val file = Path.of(place).toAbsolutePath()
        require(file.fileName == Path.of(ProjectHead.FILE)) { "Select ${ProjectHead.FILE} in the project directory" }
        return TraceBoards.from {
            TraceDirectory(file.parent).snapshot { watch ->
                projects.update { it.read(place, watch) }
            }
        }
    }

    fun changes(files: DesktopFiles, places: Set<String>): Flow<String> = channelFlow {
        projects.update { it.copy(places = places, sources = it.sources.filterKeys(places::contains)) }
        projects.map { it.active().mapValues { (_, watch) -> watch.paths } }.distinctUntilChanged().collectLatest { related ->
            val sources = places.flatMap { place ->
                val paths = related[place].orEmpty() + setOf(Path.of(place).toAbsolutePath())
                paths.map { it to place }
            }
            files.changesTo(sources.groupBy({ it.first }, { it.second })) {
                projects.value.active().filter { (place, watch) -> watch.changedIn(Path.of(place).toAbsolutePath().parent) }.keys
            }.collect { send(it) }
        }
    }.flowOn(Dispatchers.IO)

    /** Only open links and the project just picked, until the import adds its link. */
    private data class Links(val places: Set<String> = emptySet(), val sources: Map<String, ProjectWatch> = emptyMap()) {
        fun active() = sources.filterKeys(places::contains)

        fun read(place: String, watch: ProjectWatch): Links {
            val previous = sources[place]?.paths.orEmpty()
            val next = if (!watch.complete && previous.containsAll(watch.paths)) watch.copy(paths = previous) else watch
            return if (next == sources[place]) this else copy(sources = active() + (place to next))
        }

        fun without(place: String) = if (place in sources) copy(sources = sources - place) else this
    }
}
