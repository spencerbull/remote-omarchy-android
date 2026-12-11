package com.omarchy.gliff.input

import android.view.KeyEvent

/**
 * Linux input-event-codes (`evdev`) constants and mappings from Android `KeyEvent` / IME text.
 * Matches `gliff-server`'s `zwp_virtual_keyboard_v1` + `zwlr_virtual_pointer_v1` input codes.
 */
object Evdev {
    // Pointer buttons (linux/input-event-codes.h)
    const val BTN_LEFT = 0x110
    const val BTN_RIGHT = 0x111
    const val BTN_MIDDLE = 0x112
    const val BTN_SIDE = 0x113
    const val BTN_EXTRA = 0x114

    // Core keys
    const val KEY_ESC = 1
    const val KEY_1 = 2
    const val KEY_2 = 3
    const val KEY_3 = 4
    const val KEY_4 = 5
    const val KEY_5 = 6
    const val KEY_6 = 7
    const val KEY_7 = 8
    const val KEY_8 = 9
    const val KEY_9 = 10
    const val KEY_0 = 11
    const val KEY_MINUS = 12
    const val KEY_EQUAL = 13
    const val KEY_BACKSPACE = 14
    const val KEY_TAB = 15
    const val KEY_Q = 16
    const val KEY_W = 17
    const val KEY_E = 18
    const val KEY_R = 19
    const val KEY_T = 20
    const val KEY_Y = 21
    const val KEY_U = 22
    const val KEY_I = 23
    const val KEY_O = 24
    const val KEY_P = 25
    const val KEY_LEFTBRACE = 26
    const val KEY_RIGHTBRACE = 27
    const val KEY_ENTER = 28
    const val KEY_LEFTCTRL = 29
    const val KEY_A = 30
    const val KEY_S = 31
    const val KEY_D = 32
    const val KEY_F = 33
    const val KEY_G = 34
    const val KEY_H = 35
    const val KEY_J = 36
    const val KEY_K = 37
    const val KEY_L = 38
    const val KEY_SEMICOLON = 39
    const val KEY_APOSTROPHE = 40
    const val KEY_GRAVE = 41
    const val KEY_LEFTSHIFT = 42
    const val KEY_BACKSLASH = 43
    const val KEY_Z = 44
    const val KEY_X = 45
    const val KEY_C = 46
    const val KEY_V = 47
    const val KEY_B = 48
    const val KEY_N = 49
    const val KEY_M = 50
    const val KEY_COMMA = 51
    const val KEY_DOT = 52
    const val KEY_SLASH = 53
    const val KEY_RIGHTSHIFT = 54
    const val KEY_LEFTALT = 56
    const val KEY_SPACE = 57
    const val KEY_CAPSLOCK = 58
    const val KEY_F1 = 59
    const val KEY_F2 = 60
    const val KEY_F3 = 61
    const val KEY_F4 = 62
    const val KEY_F5 = 63
    const val KEY_F6 = 64
    const val KEY_F7 = 65
    const val KEY_F8 = 66
    const val KEY_F9 = 67
    const val KEY_F10 = 68
    const val KEY_NUMLOCK = 69
    const val KEY_SCROLLLOCK = 70
    const val KEY_KP7 = 71
    const val KEY_KP8 = 72
    const val KEY_KP9 = 73
    const val KEY_KPMINUS = 74
    const val KEY_KP4 = 75
    const val KEY_KP5 = 76
    const val KEY_KP6 = 77
    const val KEY_KPPLUS = 78
    const val KEY_KP1 = 79
    const val KEY_KP2 = 80
    const val KEY_KP3 = 81
    const val KEY_KP0 = 82
    const val KEY_KPDOT = 83
    const val KEY_F11 = 87
    const val KEY_F12 = 88
    const val KEY_KPENTER = 96
    const val KEY_RIGHTCTRL = 97
    const val KEY_KPSLASH = 98
    const val KEY_SYSRQ = 99
    const val KEY_RIGHTALT = 100
    const val KEY_HOME = 102
    const val KEY_UP = 103
    const val KEY_PAGEUP = 104
    const val KEY_LEFT = 105
    const val KEY_RIGHT = 106
    const val KEY_END = 107
    const val KEY_DOWN = 108
    const val KEY_PAGEDOWN = 109
    const val KEY_INSERT = 110
    const val KEY_DELETE = 111
    const val KEY_PAUSE = 119
    const val KEY_LEFTMETA = 125
    const val KEY_RIGHTMETA = 126
    const val KEY_COMPOSE = 127
    const val KEY_KPASTERISK = 55

    data class KeyStroke(val code: Int, val shift: Boolean = false)

    /** Map Android `KeyEvent.KEYCODE_*` to Linux evdev keycode. */
    fun fromAndroidKeyCode(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_ESCAPE -> KEY_ESC
        KeyEvent.KEYCODE_1 -> KEY_1
        KeyEvent.KEYCODE_2 -> KEY_2
        KeyEvent.KEYCODE_3 -> KEY_3
        KeyEvent.KEYCODE_4 -> KEY_4
        KeyEvent.KEYCODE_5 -> KEY_5
        KeyEvent.KEYCODE_6 -> KEY_6
        KeyEvent.KEYCODE_7 -> KEY_7
        KeyEvent.KEYCODE_8 -> KEY_8
        KeyEvent.KEYCODE_9 -> KEY_9
        KeyEvent.KEYCODE_0 -> KEY_0
        KeyEvent.KEYCODE_MINUS -> KEY_MINUS
        KeyEvent.KEYCODE_EQUALS -> KEY_EQUAL
        KeyEvent.KEYCODE_DEL -> KEY_BACKSPACE
        KeyEvent.KEYCODE_TAB -> KEY_TAB
        KeyEvent.KEYCODE_Q -> KEY_Q
        KeyEvent.KEYCODE_W -> KEY_W
        KeyEvent.KEYCODE_E -> KEY_E
        KeyEvent.KEYCODE_R -> KEY_R
        KeyEvent.KEYCODE_T -> KEY_T
        KeyEvent.KEYCODE_Y -> KEY_Y
        KeyEvent.KEYCODE_U -> KEY_U
        KeyEvent.KEYCODE_I -> KEY_I
        KeyEvent.KEYCODE_O -> KEY_O
        KeyEvent.KEYCODE_P -> KEY_P
        KeyEvent.KEYCODE_LEFT_BRACKET -> KEY_LEFTBRACE
        KeyEvent.KEYCODE_RIGHT_BRACKET -> KEY_RIGHTBRACE
        KeyEvent.KEYCODE_ENTER -> KEY_ENTER
        KeyEvent.KEYCODE_NUMPAD_ENTER -> KEY_KPENTER
        KeyEvent.KEYCODE_NUM_LOCK -> KEY_NUMLOCK
        KeyEvent.KEYCODE_SCROLL_LOCK -> KEY_SCROLLLOCK
        KeyEvent.KEYCODE_SYSRQ -> KEY_SYSRQ
        KeyEvent.KEYCODE_BREAK -> KEY_PAUSE
        KeyEvent.KEYCODE_NUMPAD_0 -> KEY_KP0
        KeyEvent.KEYCODE_NUMPAD_1 -> KEY_KP1
        KeyEvent.KEYCODE_NUMPAD_2 -> KEY_KP2
        KeyEvent.KEYCODE_NUMPAD_3 -> KEY_KP3
        KeyEvent.KEYCODE_NUMPAD_4 -> KEY_KP4
        KeyEvent.KEYCODE_NUMPAD_5 -> KEY_KP5
        KeyEvent.KEYCODE_NUMPAD_6 -> KEY_KP6
        KeyEvent.KEYCODE_NUMPAD_7 -> KEY_KP7
        KeyEvent.KEYCODE_NUMPAD_8 -> KEY_KP8
        KeyEvent.KEYCODE_NUMPAD_9 -> KEY_KP9
        KeyEvent.KEYCODE_NUMPAD_DIVIDE -> KEY_KPSLASH
        KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> KEY_KPASTERISK
        KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> KEY_KPMINUS
        KeyEvent.KEYCODE_NUMPAD_ADD -> KEY_KPPLUS
        KeyEvent.KEYCODE_NUMPAD_DOT -> KEY_KPDOT
        KeyEvent.KEYCODE_CTRL_LEFT -> KEY_LEFTCTRL
        KeyEvent.KEYCODE_CTRL_RIGHT -> KEY_RIGHTCTRL
        KeyEvent.KEYCODE_A -> KEY_A
        KeyEvent.KEYCODE_S -> KEY_S
        KeyEvent.KEYCODE_D -> KEY_D
        KeyEvent.KEYCODE_F -> KEY_F
        KeyEvent.KEYCODE_G -> KEY_G
        KeyEvent.KEYCODE_H -> KEY_H
        KeyEvent.KEYCODE_J -> KEY_J
        KeyEvent.KEYCODE_K -> KEY_K
        KeyEvent.KEYCODE_L -> KEY_L
        KeyEvent.KEYCODE_SEMICOLON -> KEY_SEMICOLON
        KeyEvent.KEYCODE_APOSTROPHE -> KEY_APOSTROPHE
        KeyEvent.KEYCODE_GRAVE -> KEY_GRAVE
        KeyEvent.KEYCODE_SHIFT_LEFT -> KEY_LEFTSHIFT
        KeyEvent.KEYCODE_SHIFT_RIGHT -> KEY_RIGHTSHIFT
        KeyEvent.KEYCODE_BACKSLASH -> KEY_BACKSLASH
        KeyEvent.KEYCODE_Z -> KEY_Z
        KeyEvent.KEYCODE_X -> KEY_X
        KeyEvent.KEYCODE_C -> KEY_C
        KeyEvent.KEYCODE_V -> KEY_V
        KeyEvent.KEYCODE_B -> KEY_B
        KeyEvent.KEYCODE_N -> KEY_N
        KeyEvent.KEYCODE_M -> KEY_M
        KeyEvent.KEYCODE_COMMA -> KEY_COMMA
        KeyEvent.KEYCODE_PERIOD -> KEY_DOT
        KeyEvent.KEYCODE_SLASH -> KEY_SLASH
        KeyEvent.KEYCODE_ALT_LEFT -> KEY_LEFTALT
        KeyEvent.KEYCODE_ALT_RIGHT -> KEY_RIGHTALT
        KeyEvent.KEYCODE_SPACE -> KEY_SPACE
        KeyEvent.KEYCODE_CAPS_LOCK -> KEY_CAPSLOCK
        KeyEvent.KEYCODE_F1 -> KEY_F1
        KeyEvent.KEYCODE_F2 -> KEY_F2
        KeyEvent.KEYCODE_F3 -> KEY_F3
        KeyEvent.KEYCODE_F4 -> KEY_F4
        KeyEvent.KEYCODE_F5 -> KEY_F5
        KeyEvent.KEYCODE_F6 -> KEY_F6
        KeyEvent.KEYCODE_F7 -> KEY_F7
        KeyEvent.KEYCODE_F8 -> KEY_F8
        KeyEvent.KEYCODE_F9 -> KEY_F9
        KeyEvent.KEYCODE_F10 -> KEY_F10
        KeyEvent.KEYCODE_F11 -> KEY_F11
        KeyEvent.KEYCODE_F12 -> KEY_F12
        KeyEvent.KEYCODE_MOVE_HOME -> KEY_HOME
        KeyEvent.KEYCODE_DPAD_UP -> KEY_UP
        KeyEvent.KEYCODE_PAGE_UP -> KEY_PAGEUP
        KeyEvent.KEYCODE_DPAD_LEFT -> KEY_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> KEY_RIGHT
        KeyEvent.KEYCODE_MOVE_END -> KEY_END
        KeyEvent.KEYCODE_DPAD_DOWN -> KEY_DOWN
        KeyEvent.KEYCODE_PAGE_DOWN -> KEY_PAGEDOWN
        KeyEvent.KEYCODE_INSERT -> KEY_INSERT
        KeyEvent.KEYCODE_FORWARD_DEL -> KEY_DELETE
        KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_SEARCH -> KEY_LEFTMETA
        KeyEvent.KEYCODE_META_RIGHT -> KEY_RIGHTMETA
        KeyEvent.KEYCODE_MENU -> KEY_COMPOSE
        else -> null
    }

    /**
     * Map an ASCII character committed by the Android soft keyboard (IME) to an evdev keycode
     * plus Shift state under the server's default US XKB layout.
     */
    fun fromAsciiChar(ch: Char): KeyStroke? = when (ch) {
        in 'a'..'z' -> KeyStroke(letterEvdev(ch), shift = false)
        in 'A'..'Z' -> KeyStroke(letterEvdev(ch.lowercaseChar()), shift = true)
        '1' -> KeyStroke(KEY_1)
        '2' -> KeyStroke(KEY_2)
        '3' -> KeyStroke(KEY_3)
        '4' -> KeyStroke(KEY_4)
        '5' -> KeyStroke(KEY_5)
        '6' -> KeyStroke(KEY_6)
        '7' -> KeyStroke(KEY_7)
        '8' -> KeyStroke(KEY_8)
        '9' -> KeyStroke(KEY_9)
        '0' -> KeyStroke(KEY_0)
        '!' -> KeyStroke(KEY_1, shift = true)
        '@' -> KeyStroke(KEY_2, shift = true)
        '#' -> KeyStroke(KEY_3, shift = true)
        '$' -> KeyStroke(KEY_4, shift = true)
        '%' -> KeyStroke(KEY_5, shift = true)
        '^' -> KeyStroke(KEY_6, shift = true)
        '&' -> KeyStroke(KEY_7, shift = true)
        '*' -> KeyStroke(KEY_8, shift = true)
        '(' -> KeyStroke(KEY_9, shift = true)
        ')' -> KeyStroke(KEY_0, shift = true)
        '-' -> KeyStroke(KEY_MINUS)
        '_' -> KeyStroke(KEY_MINUS, shift = true)
        '=' -> KeyStroke(KEY_EQUAL)
        '+' -> KeyStroke(KEY_EQUAL, shift = true)
        '[' -> KeyStroke(KEY_LEFTBRACE)
        '{' -> KeyStroke(KEY_LEFTBRACE, shift = true)
        ']' -> KeyStroke(KEY_RIGHTBRACE)
        '}' -> KeyStroke(KEY_RIGHTBRACE, shift = true)
        '\\' -> KeyStroke(KEY_BACKSLASH)
        '|' -> KeyStroke(KEY_BACKSLASH, shift = true)
        ';' -> KeyStroke(KEY_SEMICOLON)
        ':' -> KeyStroke(KEY_SEMICOLON, shift = true)
        '\'' -> KeyStroke(KEY_APOSTROPHE)
        '"' -> KeyStroke(KEY_APOSTROPHE, shift = true)
        '`' -> KeyStroke(KEY_GRAVE)
        '~' -> KeyStroke(KEY_GRAVE, shift = true)
        ',' -> KeyStroke(KEY_COMMA)
        '<' -> KeyStroke(KEY_COMMA, shift = true)
        '.' -> KeyStroke(KEY_DOT)
        '>' -> KeyStroke(KEY_DOT, shift = true)
        '/' -> KeyStroke(KEY_SLASH)
        '?' -> KeyStroke(KEY_SLASH, shift = true)
        ' ' -> KeyStroke(KEY_SPACE)
        '\n', '\r' -> KeyStroke(KEY_ENTER)
        '\t' -> KeyStroke(KEY_TAB)
        else -> null
    }

    private fun letterEvdev(lower: Char): Int = when (lower) {
        'a' -> KEY_A
        'b' -> KEY_B
        'c' -> KEY_C
        'd' -> KEY_D
        'e' -> KEY_E
        'f' -> KEY_F
        'g' -> KEY_G
        'h' -> KEY_H
        'i' -> KEY_I
        'j' -> KEY_J
        'k' -> KEY_K
        'l' -> KEY_L
        'm' -> KEY_M
        'n' -> KEY_N
        'o' -> KEY_O
        'p' -> KEY_P
        'q' -> KEY_Q
        'r' -> KEY_R
        's' -> KEY_S
        't' -> KEY_T
        'u' -> KEY_U
        'v' -> KEY_V
        'w' -> KEY_W
        'x' -> KEY_X
        'y' -> KEY_Y
        'z' -> KEY_Z
        else -> error("Not a letter: $lower")
    }
}
