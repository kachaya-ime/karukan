package io.github.kachaya.karukan

import android.view.KeyEvent

/**
 * XKB keysym 定義および Android KeyEvent keyCode への変換ユーティリティ。
 * (from karukan-im/core/src/core/keycode.rs)
 */
object XkbKeysym {
    // Common key symbols (XKB keysym values)
    const val BACKSPACE = 0xFF08
    const val TAB = 0xFF09
    const val ISO_LEFT_TAB = 0xFE20
    const val RETURN = 0xFF0D
    const val ESCAPE = 0xFF1B
    const val DELETE = 0xFFFF

    // Cursor movement
    const val HOME = 0xFF50
    const val LEFT = 0xFF51
    const val UP = 0xFF52
    const val RIGHT = 0xFF53
    const val DOWN = 0xFF54
    const val PAGE_UP = 0xFF55
    const val PAGE_DOWN = 0xFF56
    const val END = 0xFF57

    // Modifiers
    const val SHIFT_L = 0xFFE1
    const val SHIFT_R = 0xFFE2
    const val CONTROL_L = 0xFFE3
    const val CONTROL_R = 0xFFE4
    const val ALT_L = 0xFFE9
    const val ALT_R = 0xFFEA
    const val META_L = 0xFFE7
    const val META_R = 0xFFE8
    const val SUPER_L = 0xFFEB
    const val SUPER_R = 0xFFEC
    const val HYPER_L = 0xFFED
    const val HYPER_R = 0xFFEE

    // Japanese keyboard keys (JIS layout)
    const val HENKAN = 0xFF23
    const val MUHENKAN = 0xFF22
    const val KATAKANA_HIRAGANA = 0xFF27
    const val ZENKAKU_HANKAKU = 0xFF29

    // Function keys
    const val F1 = 0xFFBE
    const val F2 = 0xFFBF
    const val F3 = 0xFFC0
    const val F4 = 0xFFC1
    const val F5 = 0xFFC2
    const val F6 = 0xFFC3
    const val F7 = 0xFFC4
    const val F8 = 0xFFC5
    const val F9 = 0xFFC6
    const val F10 = 0xFFC7
    const val F11 = 0xFFC8
    const val F12 = 0xFFC9

    // Space
    const val SPACE = 0x0020

    /**
     * XKB keysym から対応する Android の keyCode を取得します。
     */
    fun toKeyCode(keysym: Int): Int = when (keysym) {
        BACKSPACE -> KeyEvent.KEYCODE_DEL
        DELETE -> KeyEvent.KEYCODE_FORWARD_DEL
        TAB, ISO_LEFT_TAB -> KeyEvent.KEYCODE_TAB
        RETURN -> KeyEvent.KEYCODE_ENTER
        ESCAPE -> KeyEvent.KEYCODE_ESCAPE
        SPACE -> KeyEvent.KEYCODE_SPACE
        LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        UP -> KeyEvent.KEYCODE_DPAD_UP
        DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        HOME -> KeyEvent.KEYCODE_MOVE_HOME
        END -> KeyEvent.KEYCODE_MOVE_END
        PAGE_UP -> KeyEvent.KEYCODE_PAGE_UP
        PAGE_DOWN -> KeyEvent.KEYCODE_PAGE_DOWN
        in 'a'.code..'z'.code -> KeyEvent.KEYCODE_A + (keysym - 'a'.code)
        in 'A'.code..'Z'.code -> KeyEvent.KEYCODE_A + (keysym - 'A'.code)
        in '0'.code..'9'.code -> KeyEvent.KEYCODE_0 + (keysym - '0'.code)
        else -> 0
    }
}

/**
 * IPC通信で渡される修飾キーフラグ
 */
data class IpcKeyModifiers(
    val shiftKey: Boolean = false,
    val controlKey: Boolean = false,
    val altKey: Boolean = false,
    val superKey: Boolean = false
)

/**
 * IPC通信でやり取りされるキーイベントデータ。
 */
data class IpcKeyEventData(
    val keysym: Int,
    val modifiers: IpcKeyModifiers = IpcKeyModifiers(),
    val isPress: Boolean = true,
    val keyCode: Int = XkbKeysym.toKeyCode(keysym)
) {
    constructor(
        keysym: Int,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        superKey: Boolean = false,
        isPress: Boolean = true,
        keyCode: Int = XkbKeysym.toKeyCode(keysym)
    ) : this(
        keysym = keysym,
        modifiers = IpcKeyModifiers(shiftKey = shift, controlKey = ctrl, altKey = alt, superKey = superKey),
        isPress = isPress,
        keyCode = keyCode
    )

    val shift: Boolean get() = modifiers.shiftKey
    val ctrl: Boolean get() = modifiers.controlKey
    val alt: Boolean get() = modifiers.altKey
    val superKey: Boolean get() = modifiers.superKey
}

/**
 * 修飾キー情報を Android の [KeyEvent] metaState に変換します。
 */
fun IpcKeyModifiers.toMetaState(): Int {
    var meta = 0
    if (shiftKey) meta = meta or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
    if (controlKey) meta = meta or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    if (altKey) meta = meta or KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
    return meta
}

/**
 * Android の KeyEvent およびタッチ入力から XKB keysym / IpcKeyEventData へのマッパー。
 */
object KeyEventMapper {

    private object ScanCode {
        const val ZENKAKU_HANKAKU_ALT = 148
        const val ZENKAKU_HANKAKU = 41
        const val HENKAN = 92
        const val MUHENKAN = 94
        const val KATAKANA_HIRAGANA = 208
        const val YEN = 124
        const val RO = 89
    }

    private val scancodeToKeyCodeMap = mapOf(
        ScanCode.ZENKAKU_HANKAKU_ALT to KeyEvent.KEYCODE_ZENKAKU_HANKAKU,
        ScanCode.ZENKAKU_HANKAKU to KeyEvent.KEYCODE_ZENKAKU_HANKAKU,
        ScanCode.HENKAN to KeyEvent.KEYCODE_HENKAN,
        ScanCode.MUHENKAN to KeyEvent.KEYCODE_MUHENKAN,
        ScanCode.KATAKANA_HIRAGANA to KeyEvent.KEYCODE_KATAKANA_HIRAGANA,
        ScanCode.YEN to KeyEvent.KEYCODE_YEN,
        ScanCode.RO to KeyEvent.KEYCODE_RO
    )

    private val jisCharacterMap = mapOf(
        KeyEvent.KEYCODE_1 to Pair('1', '!'),
        KeyEvent.KEYCODE_2 to Pair('2', '"'),
        KeyEvent.KEYCODE_3 to Pair('3', '#'),
        KeyEvent.KEYCODE_4 to Pair('4', '$'),
        KeyEvent.KEYCODE_5 to Pair('5', '%'),
        KeyEvent.KEYCODE_6 to Pair('6', '&'),
        KeyEvent.KEYCODE_7 to Pair('7', '\''),
        KeyEvent.KEYCODE_8 to Pair('8', '('),
        KeyEvent.KEYCODE_9 to Pair('9', ')'),
        KeyEvent.KEYCODE_0 to Pair('0', '0'),
        KeyEvent.KEYCODE_MINUS to Pair('-', '='),
        KeyEvent.KEYCODE_EQUALS to Pair('^', '~'),
        KeyEvent.KEYCODE_YEN to Pair('\u00A5', '|'),
        KeyEvent.KEYCODE_LEFT_BRACKET to Pair('@', '`'),
        KeyEvent.KEYCODE_RIGHT_BRACKET to Pair('[', '{'),
        KeyEvent.KEYCODE_SEMICOLON to Pair(';', '+'),
        KeyEvent.KEYCODE_APOSTROPHE to Pair(':', '*'),
        KeyEvent.KEYCODE_BACKSLASH to Pair(']', '}'),
        KeyEvent.KEYCODE_COMMA to Pair(',', '<'),
        KeyEvent.KEYCODE_PERIOD to Pair('.', '>'),
        KeyEvent.KEYCODE_SLASH to Pair('/', '?'),
        KeyEvent.KEYCODE_RO to Pair('\\', '_')
    )

    fun toKeyEventDataList(
        keyCode: Int,
        event: KeyEvent?,
        physicalKeyboardLayout: String = "jis109"
    ): List<IpcKeyEventData> {
        if (event == null) return emptyList()

        val isJis109 = physicalKeyboardLayout == "jis109"
        val scanCode = event.scanCode
        val mappedKeyCode = if (isJis109 && scanCode != 0) {
            scancodeToKeyCodeMap[scanCode] ?: keyCode
        } else {
            keyCode
        }

        val isShift = event.isShiftPressed
        val isCtrl = event.isCtrlPressed
        val isAlt = event.isAltPressed

        val keysym = when (mappedKeyCode) {
            KeyEvent.KEYCODE_DEL -> XkbKeysym.BACKSPACE
            KeyEvent.KEYCODE_FORWARD_DEL -> XkbKeysym.DELETE
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> XkbKeysym.RETURN
            KeyEvent.KEYCODE_SPACE -> XkbKeysym.SPACE
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> '0'.code + (mappedKeyCode - KeyEvent.KEYCODE_0)
            in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> 'a'.code + (mappedKeyCode - KeyEvent.KEYCODE_A)
            KeyEvent.KEYCODE_F6 -> XkbKeysym.F6
            KeyEvent.KEYCODE_F7 -> XkbKeysym.F7
            KeyEvent.KEYCODE_F8 -> XkbKeysym.F8
            KeyEvent.KEYCODE_F9 -> XkbKeysym.F9
            KeyEvent.KEYCODE_F10 -> XkbKeysym.F10
            KeyEvent.KEYCODE_ESCAPE -> XkbKeysym.ESCAPE
            KeyEvent.KEYCODE_TAB -> if (isShift) XkbKeysym.ISO_LEFT_TAB else XkbKeysym.TAB
            KeyEvent.KEYCODE_HENKAN -> XkbKeysym.HENKAN
            KeyEvent.KEYCODE_MUHENKAN -> XkbKeysym.MUHENKAN
            KeyEvent.KEYCODE_KATAKANA_HIRAGANA, KeyEvent.KEYCODE_KANA -> XkbKeysym.KATAKANA_HIRAGANA
            KeyEvent.KEYCODE_ZENKAKU_HANKAKU -> XkbKeysym.ZENKAKU_HANKAKU
            KeyEvent.KEYCODE_DPAD_LEFT -> XkbKeysym.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> XkbKeysym.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> XkbKeysym.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> XkbKeysym.DOWN
            KeyEvent.KEYCODE_MOVE_HOME -> XkbKeysym.HOME
            KeyEvent.KEYCODE_MOVE_END -> XkbKeysym.END
            KeyEvent.KEYCODE_PAGE_UP -> XkbKeysym.PAGE_UP
            KeyEvent.KEYCODE_PAGE_DOWN -> XkbKeysym.PAGE_DOWN
            else -> null
        }

        if (keysym != null) {
            return listOf(IpcKeyEventData(keysym, shift = isShift, ctrl = isCtrl, alt = isAlt, keyCode = mappedKeyCode))
        }

        if (isJis109) {
            val jisPair = jisCharacterMap[mappedKeyCode]
            if (jisPair != null) {
                val charToInput = if (isShift) jisPair.second else jisPair.first
                return listOf(IpcKeyEventData(charToInput.code, shift = isShift, keyCode = mappedKeyCode))
            }
        }

        val unicode = event.unicodeChar
        if (unicode in 32..126) {
            return listOf(IpcKeyEventData(unicode, shift = isShift, keyCode = mappedKeyCode))
        }

        return emptyList()
    }

    fun charToKeyEventDataList(charStr: String, isShift: Boolean = false): List<IpcKeyEventData> {
        if (charStr.isEmpty()) return emptyList()
        val list = mutableListOf<IpcKeyEventData>()
        for (c in charStr) {
            val code = c.code
            list.add(IpcKeyEventData(code, shift = isShift))
        }
        return list
    }
}
