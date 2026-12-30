package com.translate.app.data.settings

import android.content.Context

/**
 * 「选中英文自动翻译」的开关与判定规则。
 */
object AutoTranslate {

    private const val PREFS = "translate_settings"
    private const val KEY_ENABLED = "auto_translate_on_select"

    /** 默认开启（仍需用户手动开启无障碍服务才会生效） */
    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    private const val KEY_WEB = "auto_translate_web"

    /**
     * 浏览器 / 网页等不报告选中文字的应用：检测到选中工具栏后自动点「复制」取词（默认开启）。
     * 副作用：选中内容会进剪贴板；部分浏览器复制后会取消选中。
     */
    fun isWebEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WEB, true)

    fun setWebEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_WEB, enabled).apply()
    }

    /** 翻译卡片显示位置 */
    enum class CardPosition(val label: String) {
        TOP("顶部"),
        BOTTOM("底部"),
        /** 选中的文字在上半屏时放到底部，否则放顶部，避免挡住选中内容 */
        AUTO("自动避让")
    }

    private const val KEY_POSITION = "card_position"

    fun cardPosition(context: Context): CardPosition {
        val name = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_POSITION, CardPosition.TOP.name)
        return CardPosition.entries.firstOrNull { it.name == name } ?: CardPosition.TOP
    }

    fun setCardPosition(context: Context, position: CardPosition) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_POSITION, position.name).apply()
    }

    /**
     * 卡片是否放到底部。
     * @param selectionInUpperHalf 选中内容是否在上半屏；不知道时传 null（自动避让模式下放顶部）
     */
    fun cardAtBottom(context: Context, selectionInUpperHalf: Boolean?): Boolean =
        when (cardPosition(context)) {
            CardPosition.TOP -> false
            CardPosition.BOTTOM -> true
            CardPosition.AUTO -> selectionInUpperHalf == true
        }

    private const val KEY_CLEAR_ENGLISH = "clear_clipboard_after_web_copy"

    /** 网页自动取词翻译英文后，也清除剪贴板（默认关：保留，方便粘贴）。非英文一律清除。 */
    fun clearEnglishAfterWebCopy(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_CLEAR_ENGLISH, false)

    fun setClearEnglishAfterWebCopy(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_CLEAR_ENGLISH, enabled).apply()
    }

    /**
     * 文字是否以中日韩文字为主（汉字 / 假名 / 谚文 数量不少于英文字母）。
     * 用于在自动点「复制」之前判断选中位置附近的文字，中文为主就不复制。
     */
    fun isMostlyCjk(text: String): Boolean {
        var cjk = 0
        var latin = 0
        for (c in text) {
            when {
                c in 'a'..'z' || c in 'A'..'Z' -> latin++
                c in '\u4e00'..'\u9fff' || c in '\u3400'..'\u4dbf' ||
                        c in '\u3040'..'\u30ff' || c in '\uac00'..'\ud7af' -> cjk++
            }
        }
        return cjk > 0 && cjk >= latin
    }

    /** 选中内容最长多少字符时自动弹出（太长多半是误选整段） */
    const val MAX_LENGTH = 2000

    /**
     * 选中的内容是否是「英文」：
     * - 不含中文、日文假名、韩文
     * - 至少 2 个英文字母，且英文字母占非空白字符的 60% 以上（排除纯数字、符号）
     * - 不是网址 / 邮箱
     */
    fun isEnglish(raw: String): Boolean {
        val text = raw.trim()
        if (text.length !in 2..MAX_LENGTH) return false
        if (text.contains("://") || text.startsWith("www.", ignoreCase = true)) return false
        if (Regex("^\\S+@\\S+\\.\\S+$").matches(text)) return false

        var letters = 0
        var nonSpace = 0
        for (c in text) {
            if (c.isWhitespace()) continue
            nonSpace++
            when {
                c in 'a'..'z' || c in 'A'..'Z' -> letters++
                c in '一'..'鿿' || c in '㐀'..'䶿' -> return false // 中文
                c in '぀'..'ヿ' -> return false                            // 日文假名
                c in '가'..'힯' -> return false                            // 韩文
            }
        }
        return letters >= 2 && letters * 10 >= nonSpace * 6
    }
}
