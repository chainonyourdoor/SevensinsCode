package com.sevensins.code.ui.terminal

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.inputmethod.InputMethodManager
import com.termux.terminal.TerminalEmulator
import com.termux.terminal.TerminalSession
import com.termux.terminal.TerminalSessionClient
import com.termux.view.TerminalView
import com.termux.view.TerminalViewClient

class NativeTerminalBackend(
    val terminal: TerminalView,
    val activity: Activity,
    initialFontSizePx: Int,
    private val readCtrl: () -> Boolean,
    private val readAlt: () -> Boolean,
    private val onSessionFinished: () -> Unit = {},
    private val onFontSizeChanged: (Int) -> Unit = {}
) : TerminalViewClient, TerminalSessionClient {

    var currentFontSizePx: Float = initialFontSizePx.toFloat()

    override fun onTextChanged(changedSession: TerminalSession) {
        terminal.onScreenUpdated()
    }

    override fun onTitleChanged(changedSession: TerminalSession) {}

    override fun onSessionFinished(finishedSession: TerminalSession) {
        terminal.onScreenUpdated()
    }

    override fun onCopyTextToClipboard(session: TerminalSession, text: String) {
        val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("SevensinsCode Terminal", text))
    }

    override fun onPasteTextFromClipboard(session: TerminalSession) {
        val cb = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cb.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() ?: return
        if (text.isNotBlank() && terminal.mEmulator != null) {
            terminal.mEmulator.paste(text)
        }
    }

    override fun onBell(session: TerminalSession) {}
    override fun onColorsChanged(session: TerminalSession) {}
    override fun onTerminalCursorStateChange(state: Boolean) {}
    override fun getTerminalCursorStyle(): Int = TerminalEmulator.DEFAULT_TERMINAL_CURSOR_STYLE

    override fun logError(tag: String?, message: String?) { Log.e(tag.orEmpty(), message.orEmpty()) }
    override fun logWarn(tag: String?, message: String?) { Log.w(tag.orEmpty(), message.orEmpty()) }
    override fun logInfo(tag: String?, message: String?) { Log.i(tag.orEmpty(), message.orEmpty()) }
    override fun logDebug(tag: String?, message: String?) { Log.d(tag.orEmpty(), message.orEmpty()) }
    override fun logVerbose(tag: String?, message: String?) { Log.v(tag.orEmpty(), message.orEmpty()) }
    override fun logStackTraceWithMessage(tag: String?, message: String?, e: Exception?) {
        Log.e(tag.orEmpty(), message.orEmpty())
        e?.printStackTrace()
    }
    override fun logStackTrace(tag: String?, e: Exception?) { e?.printStackTrace() }

    override fun onScale(scale: Float): Float {
        when {
            scale > 1.08f -> {
                currentFontSizePx = (currentFontSizePx + 2f).coerceAtMost(64f)
                terminal.setTextSize(currentFontSizePx.toInt())
                onFontSizeChanged(currentFontSizePx.toInt())
                return 1.0f
            }
            scale < 0.92f -> {
                currentFontSizePx = (currentFontSizePx - 2f).coerceAtLeast(18f)
                terminal.setTextSize(currentFontSizePx.toInt())
                onFontSizeChanged(currentFontSizePx.toInt())
                return 1.0f
            }
        }
        return scale
    }

    override fun onSingleTapUp(e: MotionEvent) {
        val keyboard = terminal.resources.configuration.keyboard
        if (keyboard == Configuration.KEYBOARD_NOKEYS || keyboard == Configuration.KEYBOARD_12KEY) {
            showSoftInput()
        }
    }

    override fun shouldBackButtonBeMappedToEscape(): Boolean = false
    override fun shouldEnforceCharBasedInput(): Boolean = true
    override fun shouldUseCtrlSpaceWorkaround(): Boolean = true
    override fun isTerminalViewSelected(): Boolean = true
    override fun copyModeChanged(copyMode: Boolean) {}

    override fun onKeyDown(keyCode: Int, e: KeyEvent, session: TerminalSession): Boolean {
        if (keyCode == KeyEvent.KEYCODE_ENTER && !session.isRunning) {
            onSessionFinished()
            return true
        }
        return false
    }

    override fun onKeyUp(keyCode: Int, e: KeyEvent): Boolean = false
    override fun onLongPress(event: MotionEvent): Boolean = false

    override fun readControlKey(): Boolean = readCtrl()
    override fun readAltKey(): Boolean = readAlt()
    override fun readShiftKey(): Boolean = false
    override fun readFnKey(): Boolean = false

    override fun onCodePoint(codePoint: Int, ctrlDown: Boolean, session: TerminalSession): Boolean = false

    override fun onEmulatorSet() {
        if (terminal.mEmulator != null) {
            terminal.setTerminalCursorBlinkerState(true, true)
        }
    }

    fun showSoftInput() {
        terminal.requestFocus()
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.showSoftInput(terminal, InputMethodManager.SHOW_IMPLICIT)
    }

    fun hideSoftInput() {
        val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(terminal.windowToken, 0)
    }
}
