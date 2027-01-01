package dittocad.ui

import androidx.compose.runtime.snapshotFlow
import com.isycat.editormodule.host.DocumentRecovery
import com.isycat.editormodule.host.HostDocuments
import com.isycat.editormodule.host.KEEP_UNSAVED_MILLIS
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import toolkit.files.FilePath
import toolkit.files.shown

/**
 * Unsaved work in the projects [documents] holds, and in pieces of them, kept against a crash as the host keeps a
 * file's: a copy of each, its whole document in one `.dittocad`, written every [KEEP_UNSAVED_MILLIS] it changed in, into
 * [recovery]'s directory and never the project's. Saved, closed or let go, its copy goes. What a run that crashed or was
 * killed left is offered back in the host's own offer ([HostDocuments.offerLeft]); [recovery] tells such a run from one
 * still running, and gives its work to one window alone.
 *
 * What it does grows with the document edited, once an interval, off the window's thread: no other document is read.
 */
class ProjectRecovery(private val documents: HostDocuments, private val recovery: DocumentRecovery) {
    private val scope = documents.documentContext.scope
    private val type = documents.extensions.files.filterIsInstance<DocumentType>().single()

    /** What each document's copy holds. In [turn], one keeping or clearing at a time. */
    private val copied = HashMap<HostedDocument, Document>()
    private val turn = Mutex()
    private var failing = false

    private val unsaved: List<HostedDocument>
        get() = documents.documents.filterIsInstance<HostedDocument>().filter { it.dirty && it.inProject }

    /** Offers back what was left, then keeps the work unsaved, for as long as the program runs. On the interface's thread. */
    suspend fun run(): Unit = coroutineScope {
        launch { offerLeft() }
        launch { snapshotFlow { unsaved.toSet() }.collect { turn.withLock { clear() } } }
        while (true) {
            delay(KEEP_UNSAVED_MILLIS)
            keep()
        }
    }

    /** Writes a copy of each project's unsaved work that changed since its last, and clears those no longer unsaved. */
    suspend fun keep() = turn.withLock {
        clear()
        unsaved.forEach { document ->
            val saving = document.session.saving()
            if (copied[document] != saving) copy(document, saving)
        }
    }

    /** Clears every copy this run made, as the program quits with nothing unsaved. */
    suspend fun close() = turn.withLock {
        copied.clear()
        withContext(documents.platform.opening) {
            ended { recovery.close() }
        }.onFailure { documents.log.warning("Could not delete kept work: ${it.message}") }
        Unit
    }

    private suspend fun copy(document: HostedDocument, saving: Document) {
        val title = document.title
        val place = document.session.place?.let(FilePath::of)
        val copy = recovery.copyOf(document, FileForm.PART.extension)
        withContext(documents.platform.opening) {
            ended {
                copy.parent?.let { documents.platform.files.makeDirectories(it) }
                documents.platform.files.write(copy, DocumentFormat.encode(saving).encodeToByteArray())
                recovery.noted(copy, place, title, type.id)
            }
        }.onSuccess {
            copied[document] = saving
            failing = false
        }.onFailure { failure ->
            documents.log.warning("Could not keep $title's unsaved work: ${failure.message}")
            // Said once, until keeping works again.
            if (!failing) documents.problem = Language.spoken.unsavedWorkNotKept(title = title, why = whyOf(failure))
            failing = true
        }
    }

    private suspend fun clear() {
        val saved = copied.keys - unsaved.toSet()
        if (saved.isEmpty()) return
        copied -= saved
        val files = saved.flatMap(recovery::forget)
        withContext(documents.platform.opening) { ended { recovery.delete(files) } }
            .onFailure { documents.log.warning("Could not delete kept work: ${it.message}") }
    }

    /** Offers back the work runs no longer running left, each run's taken whole. */
    suspend fun offerLeft() {
        withContext(documents.platform.opening) { ended { recovery.left() } }
            .onFailure { documents.log.warning("Could not read the work left unsaved: ${it.message}") }
            .getOrDefault(emptyList()).groupBy { it.copy.parent }.values
            .forEach { left -> LeftRun(left).works.forEach(documents::offerLeft) }
    }

    /** The work one run [left]: taken from it all at once, as its directory is, and gone once each piece is answered. */
    private inner class LeftRun(private val left: List<DocumentRecovery.Kept>) {
        private var waiting = left.size
        private val taken = scope.async(start = CoroutineStart.LAZY) {
            withContext(documents.platform.opening) { ended { recovery.claim(left) } }
                .onFailure { documents.log.warning("Could not take the work left unsaved: ${it.message}") }.getOrDefault(emptyList())
        }

        val works = left.mapIndexed { index, work ->
            HostDocuments.LeftWork(
                work.title,
                open = {
                    scope.launch {
                        // None where another window took it first.
                        val mine = taken.await()
                        mine.getOrNull(index)?.let { open(it) }
                        if (--waiting == 0) {
                            // Kept again as this run's before what it was opened from goes.
                            keep()
                            release(mine)
                        }
                    }
                },
                letGo = { if (--waiting == 0) scope.launch { release(left) } },
            )
        }
    }

    private suspend fun release(work: List<DocumentRecovery.Kept>) {
        withContext(documents.platform.opening) { ended { recovery.release(work) } }
            .onFailure { documents.log.warning("Could not delete kept work: ${it.message}") }
    }

    /** One piece of work opens at a time, so that two runs' of one project find the tab the first of them opened. */
    private val opening = Mutex()

    /** Opens [work] as its project with that work unsaved, one step to undo; in its tab where the project is open already. */
    private suspend fun open(work: DocumentRecovery.Kept) = opening.withLock {
        val open = documents.documents.filterIsInstance<HostedDocument>()
            .firstOrNull { document -> work.file != null && document.session.place?.let(FilePath::of) == work.file }
        val context = documents.moduleContext
        withContext(documents.platform.opening) {
            ended { if (open == null) type.recover(context, work.copy, work.file) to null else open to type.kept(context, work.copy) }
        }.onSuccess { (document, kept) ->
            val session = (document as HostedDocument).session
            if (kept != null && kept != session.document) session.changeDocument(kept, refreshing = true)
            documents.show(document, type)
        }.onFailure { failure ->
            val aside = withContext(documents.platform.opening) { ended { recovery.setAside(work) } }.getOrDefault(work.copy)
            documents.log.error("The unsaved work in ${work.title} does not open", failure)
            documents.problem = Language.spoken.unsavedWorkDoesNotOpen(title = work.title, why = whyOf(failure), place = aside.shown)
        }
    }

    private fun whyOf(failure: Throwable): String = documents.platform.reason(failure) ?: failure::class.simpleName.orEmpty()

    private inline fun <T> ended(work: () -> T): Result<T> =
        runCatching(work).onFailure { if (it is CancellationException || it !is Exception) throw it }
}
