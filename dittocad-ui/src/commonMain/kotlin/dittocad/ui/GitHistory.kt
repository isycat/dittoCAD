package dittocad.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Badge
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.ScrollColumn
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** The branch's commits, newest first, beside the lines that join them, and the picked one under them. */
@Composable
internal fun ColumnScope.GitHistoryTab(workspace: Workspace, session: Session, active: ActiveGitProject, snapshot: GitRepoSnapshot) {
    val git = workspace.git
    val rows = remember(snapshot.commits) { CadGitMapper.computeGraphLanes(snapshot.commits) }
    if (rows.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(18.dp), Alignment.Center) { Caption(Language.spoken.gitNoCommits()) }
        return
    }
    val now = remember(snapshot) { Clock.System.now() }
    val lanes = rows.maxOf { it.laneCount }.coerceAtLeast(LEAST_LANES)
    val step = minOf(LANE_STEP, LANES_ROOM / lanes)
    HintedLazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), after = 0.dp) {
        itemsIndexed(rows, key = { _, row -> row.commit.hash }) { at, row ->
            val last = at == rows.lastIndex
            Row(Modifier.fillMaxWidth()) {
                CommitLanes(
                    row,
                    step,
                    ends = last && !snapshot.hasMoreCommits,
                    Modifier.size(
                        LANE_INSET + step * lanes,
                        GIT_PIECE + PIECE_GAP,
                    ),
                )
                CommitPiece(
                    row.commit,
                    CommitAge.of(row.commit.dateIso, now).told(),
                    git.selectedCommitHash == row.commit.hash,
                    at == 0,
                    last,
                ) { git.toggleCommit(row.commit.hash) }
            }
        }
        if (snapshot.hasMoreCommits) {
            item(key = GIT_LOAD_MORE) {
                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp), Alignment.Center) {
                    Button(
                        Language.spoken.gitLoadMore(),
                        {
                            git.commitPage += GitController.COMMIT_PAGE
                            git.requestRefresh()
                        },
                        Modifier.testTag(GIT_LOAD_MORE),
                        kind = ButtonKind.Text,
                        enabled = !git.busy,
                    )
                }
            }
        }
    }
    snapshot.commits.firstOrNull { it.hash == git.selectedCommitHash }?.let { commit ->
        ScrollColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
            CommitDetail(workspace, session, commit, CommitAge.of(commit.dateIso, now).toldWithTime()) { path ->
                CadGitMapper.mapPath(path, snapshot.projectSubdir, active.rootFileName, session.document)
            }
        }
    }
}

@Composable
private fun CommitPiece(commit: GitCommit, age: String, lit: Boolean, first: Boolean, last: Boolean, onClick: () -> Unit) {
    val colors = Ditto.colors
    val quiet = if (lit) colors.onSecondaryContainer else colors.onSurfaceVariant
    val shape = if (lit) pieceShape(first = true, last = true) else pieceShape(first, last)
    Row(
        Modifier.fillMaxWidth().height(GIT_PIECE).clip(shape).background(if (lit) colors.secondaryContainer else Ditto.raised)
            .pointerTarget().clickable(onClick = onClick).padding(horizontal = 12.dp).testTag("$GIT_COMMIT_ROW:${commit.shortHash}"),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
                Text(
                    commit.subject,
                    Modifier.weight(1f, fill = false),
                    if (lit) colors.onSecondaryContainer else colors.onSurface,
                    style = Ditto.type.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                commit.refs.filter { it.kind != GitRefKind.HEAD }.ifEmpty { commit.refs }.take(REFS_SHOWN).forEach { Badge(it.name) }
            }
            Text(
                Language.spoken.gitCommitBy(commit.author, age),
                color = quiet,
                style = Ditto.type.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(commit.shortHash, color = quiet, style = Ditto.type.caption, fontFamily = FontFamily.Monospace, maxLines = 1)
    }
}

/** The lines that pass one commit, and its dot on the middle of its piece. The last commit of all has no line after it. */
@Composable
private fun CommitLanes(row: GraphRow, apart: Dp, ends: Boolean, modifier: Modifier) {
    val ground = Ditto.colors.surface
    val palette = GRAPH_PALETTE
    Canvas(modifier) {
        val step = apart.toPx()
        val middle = GIT_PIECE.toPx() / 2f
        val stroke = Stroke(LANE_WIDTH.toPx(), cap = StrokeCap.Round)
        fun at(lane: Int): Float = step * (lane + 1)
        fun edge(edge: GraphEdge, from: Float, to: Float) {
            val (start, end) = at(edge.fromLane) to at(edge.toLane)
            val bend = (from + to) / 2f
            val path = Path().apply {
                moveTo(start, from)
                cubicTo(start, bend, end, bend, end, to)
            }
            drawPath(path, palette[edge.colorIndex % palette.size], style = stroke)
        }
        row.incomingEdges.forEach { edge(it, 0f, middle) }
        if (!ends) row.outgoingEdges.forEach { edge(it, middle, size.height) }
        val dot = Offset(at(row.lane), middle)
        drawCircle(ground, DOT_ROOM.toPx(), dot)
        drawCircle(palette[row.colorIndex % palette.size], DOT.toPx(), dot)
    }
}

/** The picked commit: what can be done from it, and what it changed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CommitDetail(workspace: Workspace, session: Session, commit: GitCommit, age: String, itemOf: (String) -> CadGitItem) {
    val git = workspace.git
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val ask = { dialog: GitDialogState -> git.pendingDialog = dialog }
    Column(
        Modifier.fillMaxWidth().padding(
            top = 4.dp,
        ).background(Ditto.raised, RoundedCornerShape(10.dp)).padding(10.dp).testTag(GIT_COMMIT_DETAIL),
        Arrangement.spacedBy(4.dp),
    ) {
        Text(commit.subject, style = Ditto.type.body, fontWeight = FontWeight.SemiBold)
        Text(
            Language.spoken.gitCommitByAt(commit.author, age, commit.shortHash),
            style = Ditto.type.caption,
            color = Ditto.colors.onSurfaceVariant,
        )
        FlowRow(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
            Button(Language.spoken.gitBranchHere(), { ask(GitDialogState.NewBranch(startPoint = commit.hash)) }, enabled = !git.busy)
            Button(Language.spoken.gitTagCommit(), { ask(GitDialogState.NewTag(target = commit.hash)) }, enabled = !git.busy)
            Button(Language.spoken.gitRevert(), { ask(GitDialogState.RevertConfirm(commit)) }, enabled = !git.busy)
            Button(
                Language.spoken.gitCopyHash(),
                {
                    scope.launch {
                        clipboard.putPlainText(commit.hash)
                        workspace.notices.notify(workspace.shown, Notice(Language.spoken.gitHashCopied(commit.shortHash), failed = false))
                    }
                },
                icon = Icons.Outlined.ContentCopy,
            )
        }
        val files = git.commitFilesBySha[commit.hash]
        if (files == null || git.loadingKeys[commit.hash] == true) {
            Caption(Language.spoken.gitLoading())
            return@Column
        }
        GitHeading(Language.spoken.gitChangedItems(files.size))
        files.forEachIndexed { at, file ->
            val item = itemOf(file.path)
            val open = git.expandedCommitFile == commit.hash to file.path
            val key = GitController.commitDiffKey(commit.hash, file.path)
            val fold = { git.toggleCommitFileDiff(commit, file) }
            val pick = {
                selectCadItemInViewport(session, item)
                fold()
            }
            ItemPiece(item, file.kind, open, fold, pick, pieceShape(at == 0, at == files.lastIndex))
            if (open) DiffRows(git.diffsByKey[key], loading = git.loadingKeys[key] == true)
        }
    }
}

/** The lines are as wide in a history of one branch as in one of two. */
private const val LEAST_LANES = 2
private const val REFS_SHOWN = 2
private val LANE_STEP = 14.dp

/** The width all lines share: more of them stand closer together. */
private val LANES_ROOM = 70.dp
private val LANE_INSET = 10.dp
private val LANE_WIDTH = 2.dp
private val PIECE_GAP = 2.dp
private val DOT = 4.dp
private val DOT_ROOM = 6.dp
private val GRAPH_PALETTE = listOf(DittoColorScheme.primary, WarningColour, Included, Color(0xFF7FD1E8), Color(0xFFE89AC7))
