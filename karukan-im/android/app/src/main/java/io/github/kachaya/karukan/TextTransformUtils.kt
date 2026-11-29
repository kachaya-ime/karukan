package io.github.kachaya.karukan

/**
 * 文字列の全角/半角変換、アノテーション除去、カッコペア判定を行うユーティリティ関数群です。
 */
object TextTransformUtils {

    /**
     * アノテーションバッジ (" (📝)" や Unit Separator 区切り) を除去して純粋な変換候補テキストを取得します。
     */
    fun extractPureCandidate(candidateStr: String): String {
        if (candidateStr.isEmpty()) return ""
        val usIdx = candidateStr.indexOf('\u001f')
        if (usIdx >= 0) {
            return candidateStr.substring(0, usIdx)
        }
        val lastOpen = candidateStr.lastIndexOf(" (")
        if (lastOpen > 0 && candidateStr.endsWith(")")) {
            return candidateStr.substring(0, lastOpen)
        }
        return candidateStr
    }

    /**
     * 候補文字列内の（）で囲まれた説明部分（アノテーション）に 0.75倍の相対フォントサイズを適用した SpannableString を返します。
     */
    fun formatCandidateText(candidateStr: String): CharSequence {
        val cleanText = candidateStr.replace("\u001f", "")
        val openIdx = cleanText.lastIndexOf('(')
        if (openIdx >= 0 && cleanText.endsWith(')')) {
            val spannable = android.text.SpannableString(cleanText)
            spannable.setSpan(
                android.text.style.RelativeSizeSpan(0.75f),
                openIdx,
                cleanText.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            return spannable
        }
        return cleanText
    }

    /**
     * 全角カタカナを半角カタカナに変換します（フォールバック用）。
     */
    fun toHankakuKatakanaFallback(str: String): String {
        val zenkaku = "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワヲンァィゥェォッャュョーガギグゲゴザジズゼゾダヂヅデドバビブベボパピプペポ"
        val hankaku = arrayOf(
            "ｱ", "ｲ", "ｳ", "ｴ", "ｵ", "ｶ", "ｷ", "ｸ", "ｹ", "ｺ", "ｻ", "ｼ", "ｽ", "ｾ", "ｿ", "ﾀ", "ﾁ", "ﾂ", "ﾃ", "ﾄ", "ﾅ", "ﾆ", "ﾇ", "ﾈ", "ﾉ", "ﾊ", "ﾋ", "ﾌ", "ﾍ", "ﾎ", "ﾏ", "ﾐ", "ﾑ", "ﾒ", "ﾓ", "ﾔ", "ﾕ", "ﾖ", "ﾗ", "ﾘ", "ﾙ", "ﾚ", "ﾛ", "ﾜ", "ｦ", "ﾝ", "ｧ", "ｨ", "ｩ", "ｪ", "ｫ", "ｯ", "ｬ", "ｭ", "ｮ", "ｰ",
            "ｶﾞ", "ｷﾞ", "ｸﾞ", "ｹﾞ", "ｺﾞ", "ｻﾞ", "ｼﾞ", "ｽﾞ", "ｾﾞ", "ｿﾞ", "ﾀﾞ", "ﾁﾞ", "ﾂﾞ", "ﾃﾞ", "ﾄﾞ", "ﾊﾞ", "ﾋﾞ", "ﾌﾞ", "ﾍﾞ", "ﾎﾞ", "ﾊﾟ", "ﾋﾟ", "ﾌﾟ", "ﾍﾟ", "ﾎﾟ"
        )
        val sb = StringBuilder(str.length)
        for (c in str) {
            val idx = zenkaku.indexOf(c)
            if (idx != -1) {
                sb.append(hankaku[idx])
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * 半角英数記号を全角英数記号に変換します（フォールバック用）。
     */
    fun toZenkakuAlphanumericFallback(str: String): String {
        val sb = StringBuilder(str.length)
        for (c in str) {
            val code = c.code
            if (code in 0x0021..0x007E) {
                sb.append((code + 0xFEE0).toChar())
            } else if (code == 0x0020) {
                sb.append('　')
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * 2文字のペアカッコ (例: 「」, （）, 【】 等) であるかを判定します。
     */
    fun isPairedBracket(text: String): Boolean {
        if (text.length != 2) return false
        return text in pairedBrackets
    }

    /**
     * ひらがな/カタカナ文字列をローマ字文字列に変換します。
     * かな入力（Nikoキーボード等）で入力された文字をローマ字変換エンジン（KarukanEngine）へ渡すために使用します。
     */
    fun hiraganaToRomaji(input: String): String {
        if (input.isEmpty()) return ""
        val sb = StringBuilder()
        val hira = katakanaToHiragana(input)
        var i = 0
        val len = hira.length
        while (i < len) {
            if (i + 1 < len) {
                val pair = hira.substring(i, i + 2)
                val romajiPair = kanaToRomajiMap2[pair]
                if (romajiPair != null) {
                    sb.append(romajiPair)
                    i += 2
                    continue
                }
            }
            val single = hira.substring(i, i + 1)
            val romajiSingle = kanaToRomajiMap1[single]
            if (romajiSingle != null) {
                sb.append(romajiSingle)
            } else {
                sb.append(single)
            }
            i += 1
        }
        return sb.toString()
    }

    private fun katakanaToHiragana(str: String): String {
        val sb = StringBuilder(str.length)
        for (c in str) {
            if (c in '\u30A1'..'\u30F6') {
                sb.append((c.code - 0x60).toChar())
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private val kanaToRomajiMap2 = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sya", "しゅ" to "syu", "しょ" to "syo",
        "ちゃ" to "tya", "ちゅ" to "tyu", "ちょ" to "tyo",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "zya", "じゅ" to "zyu", "じょ" to "zyo",
        "ぢゃ" to "dya", "ぢゅ" to "dyu", "ぢょ" to "dyo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
        "ふぁ" to "fa",  "ふぃ" to "fi",  "ふぇ" to "fe",  "ふぉ" to "fo",
        "うぃ" to "wi",  "うぇ" to "we",  "うぉ" to "who",
        "てぃ" to "thi", "てゅ" to "thu",
        "でぃ" to "dhi", "でゅ" to "dhu",
        "つぁ" to "tsa", "つぃ" to "tsi", "つぇ" to "tse", "つぉ" to "tso",
        "しぇ" to "sye", "ちぇ" to "tye", "じぇ" to "zye"
    )

    private val kanaToRomajiMap1 = mapOf(
        "あ" to "a",  "い" to "i",  "う" to "u",  "え" to "e",  "お" to "o",
        "か" to "ka", "き" to "ki", "く" to "ku", "け" to "ke", "こ" to "ko",
        "さ" to "sa", "し" to "si", "す" to "su", "せ" to "se", "そ" to "so",
        "た" to "ta", "ち" to "ti", "つ" to "tu", "て" to "te", "と" to "to",
        "な" to "na", "に" to "ni", "ぬ" to "nu", "ね" to "ne", "の" to "no",
        "は" to "ha", "ひ" to "hi", "ふ" to "hu", "へ" to "he", "ほ" to "ho",
        "ま" to "ma", "み" to "mi", "む" to "mu", "め" to "me", "も" to "mo",
        "や" to "ya", "ゆ" to "yu", "よ" to "yo",
        "ら" to "ra", "り" to "ri", "る" to "ru", "れ" to "re", "ろ" to "ro",
        "わ" to "wa", "を" to "wo", "ん" to "nn",
        "が" to "ga", "ぎ" to "gi", "ぐ" to "gu", "げ" to "ge", "ご" to "go",
        "ざ" to "za", "じ" to "zi", "ず" to "zu", "ぜ" to "ze", "ぞ" to "zo",
        "だ" to "da", "ぢ" to "di", "づ" to "du", "で" to "de", "ど" to "do",
        "ば" to "ba", "び" to "bi", "ぶ" to "bu", "べ" to "be", "ぼ" to "bo",
        "ぱ" to "pa", "ぴ" to "pi", "ぷ" to "pu", "ぺ" to "pe", "ぽ" to "po",
        "ゔ" to "vu",
        "ぁ" to "xa", "ぃ" to "xi", "ぅ" to "xu", "ぇ" to "xe", "ぉ" to "xo",
        "っ" to "xtu",
        "ゃ" to "xya", "ゅ" to "xyu", "ょ" to "xyo",
        "ゎ" to "xwa",
        "ー" to "-",  "、" to ",",  "。" to "."
    )

    private val pairedBrackets = setOf(
        "「」", "『』", "（）", "()", "［］", "[]",
        "｛｝", "{}", "【】", "〈〉", "《》", "“”", "‘’", "””"
    )
}

/**
 * [TextTransformUtils.extractPureCandidate] への便利拡張関数
 */
fun String.extractPureCandidate(): String = TextTransformUtils.extractPureCandidate(this)
