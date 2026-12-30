package dittocad.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.isycat.compose.components.inFrameOfItsOwn
import com.isycat.compose.ditto.ButtonGroup
import com.isycat.compose.ditto.Choice
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Keycaps
import com.isycat.compose.ditto.Option
import com.isycat.compose.ditto.SelectField
import com.isycat.compose.ditto.Setting
import com.isycat.compose.ditto.SettingsSection
import com.isycat.compose.ditto.Switch
import com.isycat.compose.ditto.settingWidth

/**
 * Collects the settings under one heading, [group], as the host's Preferences lists and searches them, each in
 * dittoCAD's look: found by its title, by the heading and by other words for either ([otherWords]).
 */
internal class SettingRows(private val workspace: Workspace, private val group: String) {
    private val rows = mutableListOf<Setting>()

    /**
     * A setting: its [title], and its [control] in the column the page keeps for them; found by [others] too. Where it is
     * not as it starts, [first] says how that is, and [back] puts it so. Its title's tooltip says what it is [about].
     */
    fun row(
        title: String,
        others: List<String> = emptyList(),
        first: String? = null,
        back: () -> Unit = {},
        about: String = "",
        control: @Composable RowScope.() -> Unit,
    ) {
        rows += Setting(title, about, others = otherWords(title, group) + others, default = first, onDefault = back) {
            DittoLocals(workspace) { Sought(workspace, title) { Row(verticalAlignment = Alignment.CenterVertically, content = control) } }
        }
    }

    /** A shared [setting], with this section's search words and dittoCAD's locals. */
    fun add(setting: Setting) = row(setting.name, setting.others, setting.default, setting.onDefault, setting.about, setting.value)

    /** A setting that is on or off, [first] at the start, as a switch tagged [tag]. */
    fun switch(title: String, checked: Boolean, first: Boolean, tag: String, about: String = "", onChange: (Boolean) -> Unit) = row(
        title,
        first = (if (first) Language.spoken.on() else Language.spoken.off()).takeIf { checked != first },
        back = { onChange(first) },
        about = about,
    ) { Switch(checked, onChange, title, Modifier.testTag(tag)) }

    /** A setting that is one of a few [options], each by its name and all in sight; the group is tagged [tag]. */
    fun <T> choice(title: String, options: List<Pair<T, String>>, chosen: Chosen<T>, tag: String, choose: (T) -> Unit) =
        row(title, first = firstOf(options, chosen), back = { choose(chosen.first) }) {
            ButtonGroup(options.map { (option, name) -> Choice(option, name) }, chosen.now, choose, Modifier.testTag(tag))
        }

    /** A setting that is one of the [options] a list opens with, its field tagged [tag]. */
    fun <T> select(title: String, options: List<Pair<T, String>>, chosen: Chosen<T>, tag: String, choose: (T) -> Unit) =
        row(title, first = firstOf(options, chosen), back = { choose(chosen.first) }) {
            SelectField(
                options.map { (option, name) ->
                    Option(option, name)
                },
                chosen.now,
                choose,
                title,
                Modifier.width(settingWidth).testTag(tag),
            )
        }

    private fun <T> firstOf(options: List<Pair<T, String>>, chosen: Chosen<T>) =
        options.firstOrNull { it.first == chosen.first }?.second.takeIf { chosen.now != chosen.first }

    /**
     * A value typed in its field as any is, kept as [definition], [first] at the start, where [check] takes it, given to
     * [onCommit]; blank, the field says [placeholder]. Found by [others] too.
     */
    fun value(
        title: String,
        definition: String,
        first: String,
        check: (String) -> FieldCheck,
        onCommit: (String) -> Unit,
        placeholder: String = "",
        others: List<String> = emptyList(),
    ) = row(title, others, first.ifEmpty { placeholder }.takeIf { definition != first }, { onCommit(first) }) {
        ValueField(title, definition, check, onCommit, Modifier.width(settingWidth), placeholder)
    }

    /** A setting that draws all of its row, its name in it, found by [title] and by [others] too. */
    fun whole(title: String, others: List<String> = emptyList(), content: @Composable ColumnScope.() -> Unit) {
        rows += Setting(title, others = otherWords(title, group) + others, row = {
            DittoLocals(workspace) { Sought(workspace, title) { Column(content = content) } }
        })
    }

    /** What was collected, as the page's section, [action] at the end of its heading and the [notes] standing under it. */
    fun section(notes: List<String>, action: (@Composable () -> Unit)?, keys: List<String> = emptyList()): SettingsSection =
        SettingsSection(
            group,
            rows,
            action = action?.let { shown -> { DittoLocals(workspace, shown) } },
            more = if (notes.isEmpty() && keys.isEmpty()) {
                null
            } else {
                {
                    DittoLocals(workspace) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            notes.forEach { Caption(it) }
                            // Keys are only ever shown as keycaps, never written into a sentence.
                            if (keys.isNotEmpty()) Keycaps(keys)
                        }
                    }
                }
            },
        )
}

/** The settings [rows] adds under the heading [group], with [action] at its end and [notes] under them, then [keys] as keycaps. */
internal fun settingsUnder(
    workspace: Workspace,
    group: String,
    notes: List<String> = emptyList(),
    action: (@Composable () -> Unit)? = null,
    keys: List<String> = emptyList(),
    rows: SettingRows.() -> Unit,
): SettingsSection = SettingRows(workspace, group).apply(rows).section(notes, action, keys)

/**
 * The [control] of the setting [title]: where the settings were opened to show it, as its command does
 * ([Workspace.settingSought]), it is scrolled to and lit for a moment.
 */
@Composable
private fun Sought(workspace: Workspace, title: String, control: @Composable () -> Unit) {
    val place = remember { BringIntoViewRequester() }
    val light = remember { Animatable(0f) }
    LaunchedEffect(workspace.settingSought) {
        if (workspace.settingSought != title) return@LaunchedEffect
        inFrameOfItsOwn()
        place.bringIntoView()
        light.snapTo(SOUGHT_LIGHT)
        light.animateTo(0f, tween(SOUGHT_MILLIS))
        workspace.settingSought = null
    }
    val lit = Ditto.colors.primary.copy(alpha = light.value)
    Box(Modifier.bringIntoViewRequester(place).background(lit, RoundedCornerShape(SOUGHT_CORNER))) { control() }
}

private val SOUGHT_CORNER = 8.dp
private const val SOUGHT_LIGHT = 0.4f
private const val SOUGHT_MILLIS = 1500

/** What a setting is [now], and what it is at the [first], which it goes back to. */
class Chosen<T>(val now: T, val first: T)
