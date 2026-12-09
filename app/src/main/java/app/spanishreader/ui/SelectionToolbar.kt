package app.spanishreader.ui

import android.content.ClipboardManager
import android.content.Context
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus

/**
 * Replaces the standard text-selection menu in the reader with
 * Dictionary / Parsing (both offline) / AI (Define, Translate, Explain) / Copy / Select all.
 *
 * Compose doesn't hand the selected text to a custom toolbar, so for these
 * actions we trigger Copy and read the text back from the clipboard.
 */
class ReaderTextToolbar(
    private val view: View,
    private val onLookup: (String, LookupTab) -> Unit,
    private val onAi: (String) -> Unit,
) : TextToolbar {

    private var actionMode: ActionMode? = null
    private var rect: Rect = Rect.Zero
    private var onCopy: (() -> Unit)? = null
    private var onSelectAll: (() -> Unit)? = null

    override var status: TextToolbarStatus = TextToolbarStatus.Hidden
        private set

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        this.rect = rect
        onCopy = onCopyRequested
        onSelectAll = onSelectAllRequested
        val mode = actionMode
        if (mode == null) {
            status = TextToolbarStatus.Shown
            actionMode = view.startActionMode(callback, ActionMode.TYPE_FLOATING)
        } else {
            mode.invalidate()
            mode.invalidateContentRect()
        }
    }

    override fun hide() {
        status = TextToolbarStatus.Hidden
        actionMode?.finish()
        actionMode = null
    }

    private fun clipboardText(): String {
        val cm = view.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        return cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(view.context)?.toString().orEmpty()
    }

    private val callback = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            populate(menu)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            menu.clear()
            populate(menu)
            return true
        }

        private fun populate(menu: Menu) {
            if (onCopy != null) {
                menu.add(Menu.NONE, ID_DICTIONARY, 0, "Dictionary")
                menu.add(Menu.NONE, ID_PARSING, 1, "Parsing")
                menu.add(Menu.NONE, ID_AI, 2, "AI")
                menu.add(Menu.NONE, ID_COPY, 10, android.R.string.copy)
            }
            if (onSelectAll != null) menu.add(Menu.NONE, ID_SELECT_ALL, 11, android.R.string.selectAll)
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (val id = item.itemId) {
                ID_COPY -> onCopy?.invoke()
                ID_SELECT_ALL -> {
                    onSelectAll?.invoke()
                    return true      // keep the menu open on the larger selection
                }
                ID_DICTIONARY, ID_PARSING, ID_AI -> {
                    onCopy?.invoke()
                    val text = clipboardText().replace(Regex("\\s+"), " ").trim()
                    if (text.isNotEmpty()) when (id) {
                        ID_DICTIONARY -> onLookup(text, LookupTab.Dictionary)
                        ID_PARSING -> onLookup(text, LookupTab.Parsing)
                        else -> onAi(text)
                    }
                }
                else -> return false
            }
            hide()
            return true
        }

        override fun onDestroyActionMode(mode: ActionMode) {
            actionMode = null
            status = TextToolbarStatus.Hidden
        }

        override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
            outRect.set(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
        }
    }

    private companion object {
        const val ID_DICTIONARY = 97
        const val ID_PARSING = 98
        const val ID_AI = 99
        const val ID_COPY = 100
        const val ID_SELECT_ALL = 101
    }
}
