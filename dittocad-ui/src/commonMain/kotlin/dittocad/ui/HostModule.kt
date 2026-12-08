package dittocad.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ViewInAr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.isycat.editormodule.extension.DocumentContext
import com.isycat.editormodule.extension.DocumentSnapshot
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.FileDocumentType
import com.isycat.editormodule.extension.SaveOutcome
import dittocad.exchange.fileText
import dittocad.model.document.Document
import dittocad.model.document.DocumentFormat
import dittocad.model.document.Part
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import toolkit.files.FileKind
import toolkit.files.FilePath
import toolkit.files.FileStore
import toolkit.files.shown
import toolkit.ui.model.DocumentHistory

/**
 * dittoCAD as a module of the editor module host: the `.dittocad` file type, its documents opened, saved, saved as and
 * kept against a crash by the host, each a [Session] of [workspace], read and written as dittoCAD's own Open and Save
 * read and write them ([PartFiles]); its commands' keys and the scopes they act in, in the host's keymap ([CadKeys]).
 */
class DittoCadModule(private val workspace: Workspace) : EditorExtension {
    override val id = MODULE_ID
    override val name = "dittoCAD"

    override fun install(host: EditorExtensionHost) {
        host.files(DocumentType(workspace, files = checkNotNull(workspace.files) { NO_FILES }))
        // Its keys, each acting where it starts until made to act in any other of its scopes, the most particular first
        // (report 366); everywhere is the host's own.
        for (scope in KeyScope.entries) if (scope != KeyScope.ALL) host.keyScope(scope.host) { scope.isOn(workspace) }
        host.keys(workspace.keymap.declarations)
    }
}

/** The `.dittocad` file type: a document, a project or a piece of one, opened as dittoCAD's Open opens it. */
class DocumentType(private val workspace: Workspace, private val files: PartFiles) : FileDocumentType {
    override val id = TYPE_ID
    override val name: String get() = Language.spoken.dittocadParts()
    override val icon: ImageVector = Icons.Outlined.ViewInAr
    override val extensions = listOf(FileForm.PART.extension)

    override suspend fun open(context: DocumentContext, file: FilePath): EditorDocument {
        val opened = OpenedFile.of(file.name, context.files.read(file), file.shown)
        val session = onInterface(context) {
            try {
                files.sessionOf(opened)
            } catch (unreadable: FileFailure) {
                throw IllegalArgumentException(unreadable.message, unreadable)
            }
        }
        return HostedDocument(context, workspace, files, session, file)
    }

    override fun new(context: DocumentContext): EditorDocument {
        val session = Session(Part(), untitledTitle(), evaluations = workspace.evaluations)
        return HostedDocument(
            context,
            workspace,
            files,
            session,
            (context.workspace ?: FilePath.of("/")).resolve("${session.title}.$EXTENSION"),
        )
    }

    /**
     * The work [copy] kept of [file], as a document with that work unsaved, one step to undo back to [file] as it is saved,
     * or to an empty document where it was never saved.
     */
    override suspend fun recover(context: DocumentContext, copy: FilePath, file: FilePath?): EditorDocument {
        val kept = DocumentFormat.decode(fileText(context.files.read(copy)))
        val saved = file?.takeIf {
            context.files.kind(it) == FileKind.FILE
        }?.let { OpenedFile.of(it.name, context.files.read(it), it.shown) }
        val session = onInterface(context) {
            (saved?.let { files.sessionOf(it) } ?: Session(Part(), untitledTitle(), evaluations = workspace.evaluations))
                .also { it.changeDocument(kept) }
        }
        return HostedDocument(context, workspace, files, session, file ?: copy.sibling("${session.title}.$EXTENSION"))
    }

    private fun untitledTitle(): String = Language.spoken.untitled()

    // Sessions are made, and changed, on the interface's thread, as every edit of one is.
    private suspend fun <T> onInterface(context: DocumentContext, make: suspend () -> T): T =
        withContext(context.scope.coroutineContext.minusKey(Job)) { make() }
}

/**
 * [session] as a document of the host: its tab's title and whether it has changes its file does not hold are the
 * session's; Save, Save as and the copies kept against a crash write it as one `.dittocad` file ([snapshot]), and a
 * project or a piece of one is saved with its project, as dittoCAD's Save saves it ([saveAndWait]). The host's undo,
 * redo and History are the session's own history ([SessionHistory]).
 */
class HostedDocument(
    private val context: DocumentContext,
    private val workspace: Workspace,
    private val files: PartFiles,
    val session: Session,
    file: FilePath,
) : EditorDocument {
    init {
        workspace.adopt(session)
        files.readOn(session)
    }

    override var file: FilePath by mutableStateOf(file)
        private set
    override val untitled: Boolean get() = session.place == null
    override val title: String get() = session.title
    override val dirty: Boolean get() = session.dirty
    override val undo: DocumentHistory = SessionHistory(session)

    override fun save() {
        context.scope.launch { saveAndWait() }
    }

    override suspend fun saveAndWait(): SaveOutcome = try {
        if (files.saveNow(session)) SaveOutcome.Saved else SaveOutcome.NotSaved(Language.spoken.nameWasNotSaved(session.title))
    } catch (failed: FileFailure) {
        SaveOutcome.NotSaved(failed.message.orEmpty())
    }

    // A project's file, or a piece of one, is written with the rest of its project, as Save writes it ([saveAndWait]).
    override fun snapshot(): DocumentSnapshot? = if (files.inProject(session.place)) {
        null
    } else {
        DocumentText(session.document, DocumentFormat.encode(session.saving())) { taken, to ->
            file = to
            session.markSaved(to.nameWithoutExtension, to.shown, taken)
        }
    }

    @Composable
    override fun Content(modifier: Modifier) = Column(modifier) { KeptPartScreen(workspace, session, shown = true) }
}

/** A document's file as it stood, [taken], its [text] written whole; [saved] told once Save or Save as wrote it. */
private class DocumentText(private val taken: Document, private val text: String, private val saved: (Document, FilePath) -> Unit) :
    DocumentSnapshot {
    override suspend fun write(files: FileStore, file: FilePath) = files.write(file, text.encodeToByteArray())

    override fun savedAs(file: FilePath) = saved(taken, file)
}

private const val MODULE_ID = "dittocad"
private const val TYPE_ID = "dittocad.document"
private const val NO_FILES = "dittoCAD runs as a module of the host only where it has files"
private val EXTENSION: String get() = FileForm.PART.extension
