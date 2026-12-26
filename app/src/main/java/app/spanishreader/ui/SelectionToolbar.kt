package app.spanishreader.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import app.spanishreader.data.AiAction

/**
 * Replaces the standard text-selection menu in the reader with
 * Look up (offline dictionary) / Translate / Simplify / Parse / Define / Anki word / Copy / Select all,
 * followed by the other apps' text actions the standard menu shows (Google Translate, ...).
 *
 * Compose doesn't hand the selected text to a custom toolbar, so for these
 * actions we trigger Copy and read the text back from the clipboard.
 */
class ReaderTextToolbar(
    private val view: View,
    private val onLookup: (String) -> Unit,
    private val onAiAction: (AiAction, String) -> Unit,
    private val onAnki: (String) -> Unit,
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

    /** Apps that take selected text (ACTION_PROCESS_TEXT), as the standard menu lists them. */
    private val textApps: List<ResolveInfo> by lazy {
        val pm = view.context.packageManager
        val probe = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(probe, 0)
            .filter { it.activityInfo.exported && it.activityInfo.packageName != view.context.packageName }
            .sortedBy { it.loadLabel(pm).toString() }
    }

    private fun sendToApp(app: ResolveInfo, text: String) {
        val intent = Intent(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .setClassName(app.activityInfo.packageName, app.activityInfo.name)
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        runCatching { view.context.startActivity(intent) }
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
                menu.add(Menu.NONE, ID_LOOKUP, 0, "Look up")
                AiAction.entries.forEachIndexed { i, a -> menu.add(Menu.NONE, i, i + 1, a.label) }
                menu.add(Menu.NONE, ID_ANKI, 9, "Anki word")
                menu.add(Menu.NONE, ID_COPY, 10, android.R.string.copy)
            }
            if (onSelectAll != null) menu.add(Menu.NONE, ID_SELECT_ALL, 11, android.R.string.selectAll)
            if (onCopy != null) {
                val pm = view.context.packageManager
                textApps.forEachIndexed { i, app ->
                    menu.add(Menu.NONE, ID_APPS + i, 20 + i, app.loadLabel(pm))
                }
            }
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (val id = item.itemId) {
                ID_COPY -> onCopy?.invoke()
                ID_LOOKUP -> {
                    onCopy?.invoke()
                    val text = clipboardText().replace(Regex("\\s+"), " ").trim()
                    if (text.isNotEmpty()) onLookup(text)
                }
                ID_ANKI -> {
                    onCopy?.invoke()
                    val text = clipboardText().trim()
                    if (text.isNotEmpty()) onAnki(text)
                }
                ID_SELECT_ALL -> {
                    onSelectAll?.invoke()
                    return true      // keep the menu open on the larger selection
                }
                in ID_APPS until ID_APPS + textApps.size -> {
                    onCopy?.invoke()
                    val text = clipboardText().trim()
                    if (text.isNotEmpty()) sendToApp(textApps[id - ID_APPS], text)
                }
                else -> {
                    val action = AiAction.entries.getOrNull(id) ?: return false
                    onCopy?.invoke()
                    val text = clipboardText().replace(Regex("\\s+"), " ").trim()
                    if (text.isNotEmpty()) onAiAction(action, text)
                }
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
        const val ID_LOOKUP = 99
        const val ID_COPY = 100
        const val ID_SELECT_ALL = 101
        const val ID_ANKI = 102
        const val ID_APPS = 200
    }
}
