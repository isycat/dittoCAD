package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Public
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.DialogWidth
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.ItemList
import com.isycat.compose.ditto.ListItem
import com.isycat.compose.ditto.LoadingMark
import com.isycat.compose.ditto.NoticeBar
import com.isycat.compose.ditto.Tone
import dittocad.github.Given
import dittocad.github.Repository
import dittocad.model.document.ProjectFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Test tag of the dialog that connects a repository on GitHub. */
const val GITHUB_DIALOG = "github-dialog"

/** Opening a project from a repository on GitHub, and putting the document in front into one. */
object GitHubCommands {
    const val OPEN = "document.open-from-github"
    const val CONNECT = "document.connect-repository"
    const val DISCONNECT = "document.disconnect-repository"
    private val FILE: String get() = Language.spoken.file()

    val ALL: List<Command> get() = listOf(
        Command(OPEN, Language.spoken.githubOpen(), FILE, Icons.Outlined.CloudDownload, available = {
            it.gitHubOffered
        }) { it.connectGitHub(null) },
        Command(CONNECT, Language.spoken.githubConnectRepository(), FILE, Icons.Outlined.CloudUpload, available = { it.canConnect() }) {
            it.connectGitHub(it.document)
        },
        Command(DISCONNECT, Language.spoken.githubDisconnect(), FILE, Icons.Outlined.CloudOff, available = {
            it.repositoryInFront() != null
        }) {
            it.git.pendingDialog = GitDialogState.Disconnect(checkNotNull(it.repositoryInFront()), it.git.snapshot?.changes?.size ?: 0)
        },
    )
}

/** Whether the document in front can go into a repository: where one is offered, and it is in none yet, here or on GitHub. */
private fun Workspace.canConnect() =
    gitHubOffered && canSave() && document?.place?.let(::isOnGitHub) != true && git.activeForFront() == null

/** The repository on GitHub the document in front is in; null where it is in none. */
private fun Workspace.repositoryInFront(): String? = document?.place?.let(GitHubPlace::of)?.name

/** Asks for a repository on GitHub: to put [saving] in as a project, or where it is null to open a project from. */
internal fun Workspace.connectGitHub(saving: Session?) {
    gitHubConnecting = GitHubConnecting(this, checkNotNull(gitHub), saving)
}

/**
 * Connecting a repository: GitHub asks the person which ones dittoCAD may reach, one of them is chosen here, and a
 * project in it opens, or [saving] is saved into it as one. Nothing but the working copy outlives the session.
 */
internal class GitHubConnecting(private val workspace: Workspace, private val gitHub: GitHub, val saving: Session?) {
    sealed interface Step {
        /** Says what GitHub will ask, before it does. */
        data object Start : Step

        /** GitHub's page is open, or it is being read. */
        data object Waiting : Step

        /** The person chooses repositories on GitHub's page, and says here when that is done. */
        data object Choosing : Step

        data class Repositories(val given: List<Given>) : Step {
            /** Each by its number, which is what is picked. */
            val byNumber = given.associateBy { it.id }
        }

        data class Projects(val repository: Repository, val roots: List<String>) : Step

        /** Where in [repository] the document goes, beside the projects at [roots]. */
        data class Directory(val repository: Repository, val roots: List<String>) : Step
    }

    var step: Step by mutableStateOf(Step.Start)
        private set
    var problem: String? by mutableStateOf(null)
    var picked: Long? by mutableStateOf(null)
    var pickedRoot: String? by mutableStateOf(null)
    var directory: String by mutableStateOf("")

    /** Why nothing can be saved in [directory] of what [on] holds; null where it can. */
    fun wrongDirectory(on: Step.Directory): String? {
        val under = directoryPath()
        val names = under.split('/').filter(String::isNotEmpty)
        return when {
            names.any { fileNameOf(it) != it || it == "." || it == ".." } -> Language.spoken.githubDirectoryInvalid()
            on.roots.any { it.substring(0, it.lastIndexOf('/') + 1) == under } -> Language.spoken.githubDirectoryTaken()
            else -> null
        }
    }

    private fun directoryPath() = directory.trim().trim('/').let { if (it.isEmpty()) "" else "$it/" }

    /** Lists the repositories the person gave access to; where they have just [chosen] on GitHub and it is one, goes on with it. */
    suspend fun list(chosen: Boolean = false) {
        val back = if (chosen) Step.Choosing else Step.Start
        var one = false
        val done = trying(back) {
            val given = gitHub.connection.repositories()
            val listed = Step.Repositories(given)
            one = given.size == 1
            picked = given.singleOrNull()?.id ?: picked?.takeIf { it in listed.byNumber }
            step = listed
        }
        if (done && chosen && one) connect()
    }

    /** Opens GitHub's page where the person chooses which repositories dittoCAD may reach. */
    suspend fun choose() {
        trying(step) {
            gitHub.connection.choose()
            step = Step.Choosing
        }
    }

    /** Connects the repository picked, and finds the projects in it. */
    suspend fun connect() {
        val from = step as? Step.Repositories ?: return
        val given = from.byNumber[picked] ?: return
        trying(from) {
            val repository = gitHub.connect(given)
            val roots = repository.projects()
            when {
                saving != null -> {
                    directory = if (roots.any { '/' !in it }) fileNameOf(saving.title) else ""
                    step = Step.Directory(repository, roots)
                }
                roots.size == 1 -> open(repository, roots.single())
                roots.isEmpty() -> {
                    step = from
                    problem = Language.spoken.githubNoProjects(repository = given.name, app = APP_NAME)
                }
                else -> step = Step.Projects(repository, roots)
            }
        }
    }

    fun open(repository: Repository, root: String) {
        close()
        workspace.files?.request(FileRequest.OpenAt(GitHubPlace(repository.copy.link.name, root).toString()))
    }

    /** Saves the document into [on]'s repository as a project; it is on GitHub once it is committed. */
    fun save(on: Step.Directory) {
        close()
        val place = GitHubPlace(on.repository.copy.link.name, directoryPath() + ProjectFiles.ROOT).toString()
        workspace.files?.request(FileRequest.Save(checkNotNull(saving), ask = false, project = place))
        workspace.panels.show(Panel.GIT)
    }

    fun close() {
        gitHub.connection.cancel()
        workspace.gitHubConnecting = null
    }

    /** Does [work], waited for; what keeps it from being done is said on [back]. Whether it was done. */
    private suspend fun trying(back: Step, work: suspend () -> Unit): Boolean {
        problem = null
        step = Step.Waiting
        val why = whyNotOnGitHub(work) ?: return true
        problem = why
        step = back
        return false
    }
}

/** What the dialog asks at [this] step, its title. */
private fun GitHubConnecting.Step.question(): String = when (this) {
    is GitHubConnecting.Step.Repositories -> if (given.isEmpty()) {
        Language.spoken.githubAccessQuestion(APP_NAME)
    } else {
        Language.spoken.githubWhichRepository()
    }
    is GitHubConnecting.Step.Projects -> Language.spoken.githubWhichProject(repository.copy.link.name)
    is GitHubConnecting.Step.Directory -> Language.spoken.githubDirectoryQuestion(repository.copy.link.name)
    else -> Language.spoken.githubAccessQuestion(APP_NAME)
}

/** The dialog that connects a repository, a step at a time. */
@Composable
internal fun GitHubDialog(connecting: GitHubConnecting) {
    val scope = rememberCoroutineScope()
    val problem: @Composable () -> Unit = {
        connecting.problem?.let { NoticeBar(it, Modifier.fillMaxWidth(), tone = Tone.Failed, inPanel = true) }
    }
    when (val step = connecting.step) {
        GitHubConnecting.Step.Start -> Connect(connecting, Language.spoken.githubContinue(), { scope.launch { connecting.list() } }) {
            problem()
            Asked(Language.spoken.githubAccessDetail(APP_NAME))
        }
        GitHubConnecting.Step.Waiting -> Connect(connecting, Language.spoken.githubContinue(), {}, enabled = false) { Waiting() }
        GitHubConnecting.Step.Choosing -> Connect(connecting, Language.spoken.githubChosen(), {
            scope.launch { connecting.list(chosen = true) }
        }) {
            problem()
            Asked(Language.spoken.githubChoosingDetail())
        }
        is GitHubConnecting.Step.Repositories -> Repositories(connecting, step, scope, problem)
        is GitHubConnecting.Step.Projects -> Connect(
            connecting,
            Language.spoken.open(),
            { connecting.pickedRoot?.let { connecting.open(step.repository, it) } },
            enabled = connecting.pickedRoot != null,
        ) {
            ItemList(
                step.roots.map {
                    ListItem(it, projectTitleOf("${step.repository.copy.link.name}/$it"), about = it, icon = Icons.Outlined.Inventory2)
                },
                connecting.pickedRoot,
                { connecting.pickedRoot = it ?: connecting.pickedRoot },
                oneColumn = true,
            )
        }
        is GitHubConnecting.Step.Directory -> {
            val wrong = connecting.wrongDirectory(step)
            Connect(connecting, Language.spoken.save(), { connecting.save(step) }, enabled = wrong == null) {
                Asked(Language.spoken.githubDirectoryDetail())
                AskedName(Language.spoken.githubDirectory(), connecting.directory, {
                    connecting.directory = it
                }, Language.spoken.githubDirectoryTop(), wrong)
            }
        }
    }
}

@Composable
private fun Repositories(
    connecting: GitHubConnecting,
    step: GitHubConnecting.Step.Repositories,
    scope: CoroutineScope,
    problem: @Composable () -> Unit,
) {
    val choose: () -> Unit = { scope.launch { connecting.choose() } }
    if (step.given.isEmpty()) {
        Connect(connecting, Language.spoken.githubChooseOnGithub(), choose) {
            problem()
            Asked(Language.spoken.githubNoneGivenDetail(), Language.spoken.githubNoneGiven(APP_NAME))
        }
        return
    }
    Connect(
        connecting,
        Language.spoken.githubConnect(),
        { scope.launch { connecting.connect() } },
        enabled = connecting.picked != null,
        aside = { Button(Language.spoken.githubAnother(), choose, kind = ButtonKind.Text) },
    ) {
        problem()
        ItemList(
            step.given.map { ListItem(it.id, it.name, icon = if (it.private) Icons.Outlined.Lock else Icons.Outlined.Public) },
            connecting.picked,
            { connecting.picked = it ?: connecting.picked },
            oneColumn = true,
        )
    }
}

@Composable
private fun Connect(
    connecting: GitHubConnecting,
    main: String,
    onMain: () -> Unit,
    enabled: Boolean = true,
    aside: @Composable RowScope.() -> Unit = {},
    content: @Composable () -> Unit,
) = AnswerDialog(
    connecting.step.question(),
    connecting::close,
    main,
    onMain,
    Modifier.testTag(GITHUB_DIALOG),
    width = DialogWidth.Form,
    enabled = enabled,
    aside = aside,
) { content() }

@Composable
private fun Waiting() = Row(Modifier.padding(vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    LoadingMark(size = 20.dp)
    Text(Language.spoken.githubWaiting(), style = Ditto.type.body)
}

/** Asks GitHub again for access to the project's repository, where signing in has ended, then goes on with what needed it. */
@Composable
internal fun GitHubSignInDialog(gitHub: GitHub, dialog: GitDialogState.SignIn, close: () -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    var waiting by remember(dialog) { mutableStateOf(false) }
    var problem by remember(dialog) { mutableStateOf<String?>(null) }
    val name = checkNotNull(GitHubPlace.of(dialog.repoRoot)).name
    AnswerDialog(
        Language.spoken.githubSignInQuestion(name),
        {
            gitHub.connection.cancel()
            close()
        },
        Language.spoken.githubContinue(),
        {
            waiting = true
            problem = null
            scope.launch {
                problem = whyNotOnGitHub { gitHub.connection.signIn(checkNotNull(gitHub.repository(name)).copy.link.number) }
                if (problem == null) dialog.again() else waiting = false
            }
        },
        modifier,
        width = DialogWidth.Form,
        enabled = !waiting,
    ) {
        problem?.let { NoticeBar(it, Modifier.fillMaxWidth(), tone = Tone.Failed, inPanel = true) }
        if (waiting) Waiting() else Asked(Language.spoken.githubSignInDetail(APP_NAME))
    }
}

/** Asks before the repository is let go of here: its documents stay open, saved nowhere. */
@Composable
internal fun GitHubDisconnectDialog(workspace: Workspace, dialog: GitDialogState.Disconnect, close: () -> Unit, modifier: Modifier) {
    val scope = rememberCoroutineScope()
    val gitHub = checkNotNull(workspace.gitHub)
    AnswerDialog(
        Language.spoken.githubDisconnectQuestion(dialog.repository),
        close,
        Language.spoken.githubDisconnectNow(),
        {
            close()
            // Closing the dialog ends what it started, so this is the panel's own work.
            workspace.git.enqueue { workspace.disconnect(dialog.repository) }
        },
        modifier,
        kind = if (dialog.uncommitted > 0) ButtonKind.Danger else ButtonKind.Main,
        width = DialogWidth.Form,
        aside = { Button(Language.spoken.githubPermissions(), { scope.launch { gitHub.connection.choose() } }, kind = ButtonKind.Text) },
    ) {
        if (dialog.uncommitted >
            0
        ) {
            NoticeBar(
                Language.spoken.githubDisconnectUncommitted(dialog.uncommitted),
                Modifier.fillMaxWidth(),
                tone = Tone.Warning,
                inPanel = true,
            )
        }
        Asked(Language.spoken.githubDisconnectDetail(APP_NAME))
    }
}

/** Lets go of the repository [name]: what is open from it stays open, saved nowhere, so nothing in it is lost. */
internal suspend fun Workspace.disconnect(name: String) {
    documents.filter { session -> session.place?.let(GitHubPlace::of)?.name.equals(name, ignoreCase = true) }.forEach { session ->
        val place = checkNotNull(session.place)
        // Open as it was, all of it unsaved.
        session.markSaved(session.title, null, session.savedDocument.copy(parts = emptyList()))
        files?.remember(place, keep = false)
    }
    if (!checkNotNull(gitHub).disconnect(name)) {
        notices.notify(shown, Notice(Language.spoken.githubDisconnectUntold(name), failed = false))
    }
}

/** Finds out whether signing in to GitHub is offered where this dittoCAD runs. */
@Composable
internal fun GitHubOffer(workspace: Workspace) {
    val gitHub = workspace.gitHub ?: return
    LaunchedEffect(gitHub) { workspace.gitHubOffered = gitHub.connection.offered() }
}
