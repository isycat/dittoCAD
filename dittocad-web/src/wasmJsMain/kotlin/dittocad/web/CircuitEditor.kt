package dittocad.web

import com.isycat.compose.ditto.SettingsSection
import com.isycat.editormodule.extension.EditorDocument
import com.isycat.editormodule.extension.EditorExtension
import com.isycat.editormodule.extension.EditorExtensionHost
import com.isycat.editormodule.extension.EditorModuleApi
import com.isycat.editormodule.frame.PageGuest
import com.isycat.editormodule.host.ActionBarPiece
import dittocad.ui.HostedEditor
import dittocad.ui.SettingsPages
import dittotrace.app.DesignFiles
import dittotrace.app.SaveWish
import dittotrace.app.savingOf
import toolkit.appshell.PreferencesPage

internal class CircuitEditor : EditorExtension {
    override val id = "dittotrace"
    override val name = "dittoTRACE"
    override val apiVersion = EditorModuleApi.VERSION
    private val guest = PageGuest("./circuits/dittotrace.mjs")
    val editor = HostedEditor(
        fileType = guest.fileType(
            id = DesignFiles.ID,
            name = DesignFiles.NAME,
            icon = DesignFiles.icon,
            extensions = DesignFiles.extensions,
            imports = DesignFiles.imports,
            saveTypes = SaveWish.OF_COMPUTER.types,
            saveTitle = DesignFiles.SAVE_TITLE,
        ),
        newTitle = "New design",
        menu = { _, rows -> guest.menu(rows) },
        searchables = { guest.searchables() },
        noticeTop = { guest.noticeTop },
        actionBar = ActionBarPiece(emptyList(), emptyList()),
        pages = { listOf(preferences()) },
    )

    override fun install(host: EditorExtensionHost) {
        host.files(editor.fileType)
    }

    fun holds(document: EditorDocument?): Boolean = guest.holds(document)

    private fun preferences() = PreferencesPage.of(
        name,
        DesignFiles.icon,
        "Circuit designs and boards",
        id = id,
        pages = guest.pages().filterNot { it.id == SettingsPages.GENERAL.id },
    ) {
        listOf(SettingsSection("Files", listOf(savingOf(SaveWish.OF_COMPUTER))))
    }
}
