package dittocad.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.isycat.compose.code.CodeTheme
import com.isycat.compose.code.CodeThemes

/** The code theme scripts are edited in, as the window provides it; null until it is made. */
val LocalCodeTheme = staticCompositionLocalOf<CodeTheme?> { null }

/**
 * The code theme scripts are edited in, among moonshine's ([CodeThemes]): isycat at first, the scheme this machine's
 * JetBrains IDE uses (on the desktop), and themes imported from files. The choice, and every theme imported, are kept in
 * [preferences]; a choice kept from an earlier set of themes is carried over to its counterpart.
 */
class CodeThemeChoice(private val preferences: Preferences) {
    /** The id of the theme chosen. */
    var chosen: String by mutableStateOf(preferences[KEY]?.let { CodeThemes.carriedOver(it, DEFAULT) } ?: DEFAULT)
        private set

    /** The theme chosen, once made. */
    var theme: CodeTheme? by mutableStateOf(null)
        private set

    /** The themes to choose among, as last looked for: the bundled and imported ones until the machine's have been. */
    var choices: List<CodeThemes.Choice> by mutableStateOf(CodeThemes.builtIn + imported())
        private set

    private fun importedNames(): List<String> = preferences[IMPORTED]?.lines()?.filter(String::isNotBlank).orEmpty()

    private fun imported(): List<CodeThemes.Choice> =
        importedNames().mapNotNull { name -> preferences["$IMPORTED.$name"]?.let { text -> CodeThemes.imported(name, text) } }

    /** Looks for every theme to choose among again, the machine's IDEs' too. */
    suspend fun look() {
        choices = CodeThemes.choices(imported())
    }

    /** Makes the theme chosen; where it cannot be made any more (an IDE's theme since removed or changed), isycat. */
    suspend fun load() {
        val choice = choiceOf(chosen) ?: run {
            look()
            choiceOf(chosen)
        }
        theme = runCatching { checkNotNull(choice).load() }.getOrElse { CodeThemes.builtIn.associateBy { it.id }.getValue(DEFAULT).load() }
    }

    /** The choice of id [id] among [choices], found by a map of them made again only when they change. */
    internal fun choiceOf(id: String): CodeThemes.Choice? {
        val all = choices
        return (byId?.takeIf { it.first === all }?.second ?: all.asReversed().associateBy { it.id }.also { byId = all to it })[id]
    }

    private var byId: Pair<List<CodeThemes.Choice>, Map<String, CodeThemes.Choice>>? = null

    /** Edits scripts in [choice] from now on. */
    suspend fun choose(choice: CodeThemes.Choice) {
        theme = choice.load()
        chosen = choice.id
        preferences[KEY] = choice.id
    }

    /**
     * Imports the theme the file [fileName] holds as [text]: a JetBrains scheme, a VS Code theme or VS Code settings;
     * kept, listed among the others and chosen. Throws where the file is none of them, and keeps nothing then.
     */
    suspend fun import(fileName: String, text: String) {
        val made = CodeThemes.load(fileName, text)
        preferences["$IMPORTED.$fileName"] = text
        preferences[IMPORTED] = (importedNames() - fileName + fileName).joinToString("\n")
        val choice = CodeThemes.imported(fileName, text)
        choices = choices.filterNot { it.id == choice.id } + choice
        theme = made
        chosen = choice.id
        preferences[KEY] = choice.id
    }

    /**
     * Asks [files] for a code theme's file, a JetBrains scheme, a VS Code theme or VS Code settings, and imports it; why it
     * could not be imported, or null when it was or the user cancelled.
     */
    suspend fun importFrom(files: DocumentFiles?): String? {
        val picked = runCatching { files?.pickText(Language.spoken.importACodeTheme(), Language.spoken.codeThemes(), THEME_EXTENSIONS) }
            .getOrElse { return it.message ?: Language.spoken.theFileCouldNotBeRead() } ?: return null
        return runCatching {
            import(picked.name, picked.text)
        }.exceptionOrNull()?.let { Language.spoken.isNotATheme(picked.name, it.message.toString()) }
    }

    private companion object {
        // What a code theme's file is: a JetBrains scheme, or VS Code's theme or settings.
        val THEME_EXTENSIONS = listOf("icls", "xml", "json", "jsonc")
        const val DEFAULT = CodeThemes.ISYCAT_ID
        const val KEY = "code.theme"
        const val IMPORTED = "code.theme.imported"
    }
}
