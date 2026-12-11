package com.omarchy.gliff.input

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.omarchy.gliff.protocol.ClientMsg

/**
 * Sticky modifier state controlled by the Hyprland / Omarchy accessory bar.
 */
data class StickyModifiers(
    val superKey: Boolean = false,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
) {
    fun hasAny(): Boolean = superKey || ctrl || alt || shift
}

/**
 * Sends evdev key chords from both soft keyboards (IME) and hardware/Bluetooth keyboards,
 * merging sticky modifiers from the Omarchy accessory bar and tracking held physical keys so
 * focus loss never leaves a modifier stuck on the remote Hyprland seat.
 */
class KeySender(
    private val sendMsg: (ClientMsg) -> Unit,
    private val getSticky: () -> StickyModifiers,
    private val clearSticky: () -> Unit,
) {
    private val heldHardwareKeys = LinkedHashSet<Int>()

    fun sendText(text: CharSequence) {
        val sticky = getSticky()
        var usedSticky = false
        for (ch in text) {
            val stroke = Evdev.fromAsciiChar(ch) ?: continue
            val needShift = stroke.shift || sticky.shift
            val mods = sticky.copy(shift = needShift)
            pressModifiers(mods)
            sendMsg(ClientMsg.Key(stroke.code, pressed = true))
            sendMsg(ClientMsg.Key(stroke.code, pressed = false))
            releaseModifiers(mods)
            if (sticky.hasAny()) usedSticky = true
        }
        if (usedSticky) clearSticky()
    }

    fun tapEvdev(code: Int, extraMods: StickyModifiers = StickyModifiers()) {
        val sticky = getSticky()
        val combined = StickyModifiers(
            superKey = sticky.superKey || extraMods.superKey,
            ctrl = sticky.ctrl || extraMods.ctrl,
            alt = sticky.alt || extraMods.alt,
            shift = sticky.shift || extraMods.shift,
        )
        pressModifiers(combined)
        sendMsg(ClientMsg.Key(code, pressed = true))
        sendMsg(ClientMsg.Key(code, pressed = false))
        releaseModifiers(combined)
        if (sticky.hasAny()) clearSticky()
    }

    fun handleHardwareKey(event: KeyEvent): Boolean {
        val code = Evdev.fromAndroidKeyCode(event.keyCode) ?: return false
        return when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount == 0) {
                    val isModifier = isModifierEvdev(code)
                    val sticky = if (!isModifier) getSticky() else StickyModifiers()
                    if (sticky.hasAny()) {
                        // Combine sticky on-screen modifiers (e.g. SUPER when Android intercepts
                        // physical Super) with the Bluetooth keyboard key press.
                        pressModifiers(sticky)
                        sendMsg(ClientMsg.Key(code, pressed = true))
                        sendMsg(ClientMsg.Key(code, pressed = false))
                        releaseModifiers(sticky)
                        clearSticky()
                        return true
                    }
                    heldHardwareKeys.add(code)
                    sendMsg(ClientMsg.Key(code, pressed = true))
                }
                true
            }
            KeyEvent.ACTION_UP -> {
                if (heldHardwareKeys.remove(code)) {
                    sendMsg(ClientMsg.Key(code, pressed = false))
                }
                true
            }
            else -> false
        }
    }

    /** Release any physical/Bluetooth keys still held (e.g. on focus loss or disconnect). */
    fun releaseAllHeld() {
        if (heldHardwareKeys.isEmpty()) return
        val snapshot = heldHardwareKeys.toList()
        heldHardwareKeys.clear()
        for (code in snapshot) {
            sendMsg(ClientMsg.Key(code, pressed = false))
        }
    }

    private fun isModifierEvdev(code: Int): Boolean =
        code == Evdev.KEY_LEFTCTRL ||
            code == Evdev.KEY_RIGHTCTRL ||
            code == Evdev.KEY_LEFTSHIFT ||
            code == Evdev.KEY_RIGHTSHIFT ||
            code == Evdev.KEY_LEFTALT ||
            code == Evdev.KEY_RIGHTALT ||
            code == Evdev.KEY_LEFTMETA ||
            code == Evdev.KEY_RIGHTMETA

    private fun pressModifiers(m: StickyModifiers) {
        if (m.superKey) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTMETA, pressed = true))
        if (m.ctrl) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTCTRL, pressed = true))
        if (m.alt) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTALT, pressed = true))
        if (m.shift) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTSHIFT, pressed = true))
    }

    private fun releaseModifiers(m: StickyModifiers) {
        if (m.shift) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTSHIFT, pressed = false))
        if (m.alt) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTALT, pressed = false))
        if (m.ctrl) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTCTRL, pressed = false))
        if (m.superKey) sendMsg(ClientMsg.Key(Evdev.KEY_LEFTMETA, pressed = false))
    }
}

/**
 * Invisible focusable View that hosts an Android `InputConnection` so Gboard / soft keyboards
 * stream text and control keys directly into gliff's remote Hyprland session.
 */
class SoftKeyboardInputView(
    context: Context,
    private val keySender: KeySender,
) : View(context) {

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun showKeyboard() {
        requestFocus()
        post {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.restartInput(this)
            imm.showSoftInput(this, 0)
        }
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor(): Boolean = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        return object : BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (!text.isNullOrEmpty()) {
                    keySender.sendText(text)
                }
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength.coerceIn(0, 16)) {
                    keySender.tapEvdev(Evdev.KEY_BACKSPACE)
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (keySender.handleHardwareKey(event)) return true
                return super.sendKeyEvent(event)
            }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keySender.handleHardwareKey(event)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keySender.handleHardwareKey(event)) return true
        return super.onKeyUp(keyCode, event)
    }
}
