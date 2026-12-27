package com.translate.app.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import androidx.core.content.ContextCompat
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.translate.app.data.settings.AutoTranslate
import com.translate.app.data.settings.CopyButton
import com.translate.app.ui.overlay.OverlayTranslationWindow

/**
 * 无障碍服务
 *
 * 1. 选中英文自动翻译：监听全局「文本选中」事件，选中内容稳定 [AUTO_DELAY_MS] 后，
 *    如果是英文，直接弹出翻译卡片 —— 不需要复制，也不需要点悬浮球。
 *    卡片使用 TYPE_ACCESSIBILITY_OVERLAY，不需要「显示在其他应用上层」权限。
 * 2. 记录最近选中的文字，点击悬浮球时优先翻译它（无需复制）。
 * 3. 浏览器等不发选中事件的应用：点击悬浮球时，自动点击选中文字工具栏里的「复制」
 *    （[clickCopyInSelectionToolbar]），悬浮球再读剪贴板翻译 —— 同样省掉手动复制。
 *
 * 4. 显示悬浮球（[BubbleController]）：无障碍服务由系统保活、被杀后自动重新绑定，
 *    所以由它显示的悬浮球会一直都在，不需要悬浮窗权限，也没有常驻通知。
 *
 * 用户需要先在 系统设置 → 无障碍 → 已安装的应用 → 划词翻译 中开启此服务
 * （或用 ADB 授权后由 [AccessibilityEnabler] 自动开启）。
 *
 * 浏览器 / 网页等不发选中事件的应用：检测到「选中工具栏」（复制 / 全选 / 朗读…）出现并停留
 * [TOOLBAR_DELAY_MS] 后，自动点击「复制」取词，再弹出翻译（[checkToolbarAndTranslate]）。
 */
class TranslateAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var overlay: OverlayTranslationWindow? = null
    private var bubble: BubbleController? = null

    val isBubbleShowing: Boolean get() = bubble?.isShowing == true
    private var pendingAuto: Runnable? = null

    /** 已自动弹出过的选中内容；选区清空后重置，避免同一选区反复弹出 */
    private var lastAutoText: String? = null

    // 网页自动取词状态
    private val clipboardReader by lazy { ClipboardReader(this, accessibilityOverlay = true) }
    private var pendingToolbar: Runnable? = null
    private var toolbarCopyInProgress = false
    /** 已经自动点过「复制」的工具栏（应用 + 位置），它消失前不再点，防止循环 */
    private var handledToolbarKey: String? = null

    /** 弹出卡片时所在的应用；切换到别的应用时自动关闭卡片 */
    private var overlayPackage: CharSequence? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        val config = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
                    AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_WINDOWS_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 100
        }
        serviceInfo = config
        instance = this
        registerScreenOffReceiver()
        // 无障碍服务接管悬浮球（开机、被杀后重新绑定时都会走到这里，悬浮球自动恢复）
        BubbleManager.ensureRunning(this)
    }

    private var screenOffReceiver: BroadcastReceiver? = null

    /** 熄屏时关闭自动翻译卡片（无障碍悬浮窗会盖在锁屏上） */
    private fun registerScreenOffReceiver() {
        if (screenOffReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                cancelPending()
                pendingToolbar?.let { handler.removeCallbacks(it) }
                pendingToolbar = null
                dismissOverlay()
            }
        }
        try {
            ContextCompat.registerReceiver(
                this, r, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED
            )
            screenOffReceiver = r
        } catch (e: Exception) {
            Log.w(TAG, "注册熄屏监听失败", e)
        }
    }

    /** 显示悬浮球（由 [BubbleManager] 调用），成功返回 true */
    fun showBubble(): Boolean {
        val b = bubble ?: BubbleController(this, accessibilityOverlay = true).also { bubble = it }
        return b.show()
    }

    fun hideBubble() {
        bubble?.hide()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        try {
            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED -> {
                    val selected = captureSelectedText(event)
                    if (selected != null) lastSelectedPackage = event.packageName
                    handleAutoTranslate(event, selected)
                }
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                    // 部分浏览器可能只发 TEXT_CHANGED，也尝试捕获（仅供悬浮球使用，不自动弹出）
                    if (lastSelectedText == null) captureSelectedText(event)
                }
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                    val pkg = event.packageName
                    // 切换到其他应用：之前缓存的选中文字作废，避免点悬浮球翻译到别的应用里选中的内容
                    if (pkg != null && pkg != packageName && lastSelectedPackage != null &&
                        pkg != lastSelectedPackage
                    ) {
                        clearSelection()
                    }
                    // 切换到其他应用：关闭卡片
                    if (overlay?.isShowing == true && pkg != null && pkg != packageName &&
                        overlayPackage != null && pkg != overlayPackage
                    ) {
                        dismissOverlay()
                    }
                    // 选中工具栏（弹出窗口）出现时也会触发
                    if (pkg != packageName) scheduleToolbarCheck()
                }
                AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                    // 窗口增减（选中工具栏出现 / 消失）
                    scheduleToolbarCheck()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "处理无障碍事件失败", e)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        screenOffReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        screenOffReceiver = null
        cancelPending()
        pendingToolbar?.let { handler.removeCallbacks(it) }
        clipboardReader.release()
        dismissOverlay()
        bubble?.hide()
        bubble = null
        if (instance === this) instance = null
        // 无障碍被关闭：尝试交给前台服务继续显示悬浮球（有悬浮窗权限时）
        BubbleManager.ensureRunning(applicationContext)
        super.onDestroy()
    }

    // ========================================================================
    //  选中英文自动翻译
    // ========================================================================

    private fun handleAutoTranslate(event: AccessibilityEvent, selected: String?) {
        cancelPending()

        val text = selected?.trim()
        if (text.isNullOrEmpty()) {
            lastAutoText = null // 选区清空：下次选中同样的内容也会再弹
            return
        }
        if (!AutoTranslate.isEnabled(this)) return
        if (event.packageName == packageName) return // 本应用内（如翻译卡片、主界面）
        if (event.isPassword) return
        if (text == lastAutoText) return
        if (!AutoTranslate.isEnglish(text)) return

        val source = event.source
        // 输入框里选中文字多半是在编辑（剪切、删除），不打扰
        if (source?.isEditable == true) return
        val atBottom = AutoTranslate.cardAtBottom(
            this,
            if (AutoTranslate.cardPosition(this) == AutoTranslate.CardPosition.AUTO)
                source?.let { selectionInUpperHalf(it, event) }
            else null
        )
        val pkg = event.packageName

        // 拖动选区手柄时会连续触发事件，等选区稳定后再弹出
        val task = Runnable {
            pendingAuto = null
            if (lastSelectedText?.trim() != text) return@Runnable
            lastAutoText = text
            showOverlay(text, atBottom, pkg)
        }
        pendingAuto = task
        handler.postDelayed(task, AUTO_DELAY_MS)
    }

    private fun showOverlay(text: String, atBottom: Boolean, pkg: CharSequence?) {
        val window = overlay ?: OverlayTranslationWindow(this, accessibilityOverlay = true)
            .also { overlay = it }
        try {
            window.show(text, atBottom)
            overlayPackage = pkg
        } catch (e: Exception) {
            Log.w(TAG, "显示自动翻译卡片失败", e)
        }
    }

    // ========================================================================
    //  网页 / 浏览器：检测选中工具栏，自动点「复制」取词
    // ========================================================================

    /** 窗口变化后稍等再检查：拖动选区手柄时工具栏会隐藏，计时会重新开始 */
    private fun scheduleToolbarCheck() {
        if (!AutoTranslate.isEnabled(this) || !AutoTranslate.isWebEnabled(this)) return
        pendingToolbar?.let { handler.removeCallbacks(it) }
        val task = Runnable {
            pendingToolbar = null
            checkToolbarAndTranslate()
        }
        pendingToolbar = task
        handler.postDelayed(task, TOOLBAR_DELAY_MS)
    }

    private fun checkToolbarAndTranslate() {
        if (toolbarCopyInProgress) return
        val toolbar = findReadOnlySelectionToolbar()
        if (toolbar == null) {
            // 工具栏没了 = 选区结束；下次选中同样的词也会再弹
            handledToolbarKey = null
            return
        }
        if (toolbar.key == handledToolbarKey) return
        // 普通应用会发选中事件，已经由 handleAutoTranslate 处理，这里不重复
        if (lastSelectedText != null &&
            System.currentTimeMillis() - lastSelectedAt < 1500 &&
            lastSelectedPackage == toolbar.pkg
        ) return

        handledToolbarKey = toolbar.key

        // 先看选中位置附近的文字：中文为主就不点「复制」，剪贴板完全不动
        val nearby = textNearToolbar(toolbar)
        if (nearby != null && AutoTranslate.isMostlyCjk(nearby)) {
            Log.d(TAG, "选中位置附近是中文，不自动复制")
            return
        }

        val clickedAt = System.currentTimeMillis()
        if (!clickNodeOrAncestor(toolbar.copy)) return
        toolbarCopyInProgress = true
        val atBottom = AutoTranslate.cardAtBottom(
            this, toolbar.bounds.exactCenterY() < resources.displayMetrics.heightPixels / 2f
        )
        val clearEnglish = AutoTranslate.clearEnglishAfterWebCopy(this)
        handler.postDelayed({
            clipboardReader.readFreshWithFocus(
                since = clickedAt,
                // 刚复制进来的内容不是英文（不会翻译）→ 清掉，不占剪贴板；英文按设置决定
                clearIf = { t -> t.isNullOrBlank() || !AutoTranslate.isEnglish(t) || clearEnglish }
            ) { text ->
                toolbarCopyInProgress = false
                val t = text?.trim()
                if (t.isNullOrEmpty() || !AutoTranslate.isEnglish(t) || t == lastAutoText) return@readFreshWithFocus
                lastAutoText = t
                showOverlay(t, atBottom, toolbar.pkg)
            }
        }, COPY_SETTLE_MS)
    }

    /**
     * 读取选中工具栏紧挨着的那一行文字（工具栏总是贴在选中内容的上方或下方）。
     * 浏览器不报告选中了哪些字，但页面文字和位置是能读到的，用它来判断选中的大概是中文还是英文。
     * 读不到时返回 null（按英文处理，复制后再判断）。
     */
    private fun textNearToolbar(toolbar: SelectionToolbar): String? {
        val dm = resources.displayMetrics
        val screenArea = dm.widthPixels.toLong() * dm.heightPixels
        val main = try {
            windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .mapNotNull { w ->
                    val b = Rect().also { w.getBoundsInScreen(it) }
                    val root = w.root
                    if (root != null && root.packageName == toolbar.pkg &&
                        b.width().toLong() * b.height() * 2 > screenArea
                    ) root else null
                }
                .firstOrNull()
        } catch (_: Exception) {
            null
        } ?: return null

        val t = toolbar.bounds
        val cx = t.centerX()
        val d1 = (16 * dm.density).toInt()
        val d2 = (40 * dm.density).toInt()
        // 工具栏下方 / 上方各取两个点，找包含这些点的最小文字节点
        val probes = listOf(cx to t.bottom + d1, cx to t.top - d1, cx to t.bottom + d2, cx to t.top - d2)

        var best: String? = null
        var bestArea = Long.MAX_VALUE
        val queue = ArrayDeque<AccessibilityNodeInfo>().apply { add(main) }
        var visited = 0
        val r = Rect()
        while (queue.isNotEmpty() && visited < 3000) {
            val node = queue.removeFirst()
            visited++
            node.getBoundsInScreen(r)
            if (r.isEmpty) continue
            val text = node.text?.toString()
            if (!text.isNullOrBlank() && probes.any { (x, y) -> r.contains(x, y) }) {
                val area = r.width().toLong() * r.height()
                if (area < bestArea) {
                    best = text
                    bestArea = area
                }
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return best
    }

    private class SelectionToolbar(
        val copy: AccessibilityNodeInfo,
        val bounds: Rect,
        val pkg: CharSequence?
    ) {
        val key = "$pkg@${bounds.flattenToString()}"
    }

    /** 在屏幕上的小窗口里找「只读文字的选中工具栏」（有复制，没有粘贴 / 剪切） */
    private fun findReadOnlySelectionToolbar(): SelectionToolbar? {
        val dm = resources.displayMetrics
        val screenArea = dm.widthPixels.toLong() * dm.heightPixels
        val list = try { windows.sortedByDescending { it.layer } } catch (_: Exception) { return null }
        for (w in list) {
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
            ) continue
            val bounds = Rect()
            w.getBoundsInScreen(bounds)
            val area = bounds.width().toLong() * bounds.height()
            if (area <= 0 || area * 2 > screenArea) continue
            val root = w.root ?: continue
            if (root.packageName == packageName) continue
            val labels = mutableListOf<String?>()
            collectLabels(root, labels, budget = intArrayOf(60))
            if (!CopyButton.isReadOnlySelectionMenu(labels)) continue
            val copy = findCopyButton(root, requireMenuSiblings = false) ?: continue
            return SelectionToolbar(copy, bounds, root.packageName)
        }
        return null
    }

    private fun dismissOverlay() {
        overlay?.dismiss()
        overlayPackage = null
    }

    private fun cancelPending() {
        pendingAuto?.let { handler.removeCallbacks(it) }
        pendingAuto = null
    }

    /**
     * 选中的文字是否在屏幕上半部分（是则卡片放到底部，避免挡住选中的文字和复制菜单）。
     * Android 8+ 优先取选区第一个字符的精确位置，取不到时用整个控件的位置估计。
     */
    private fun selectionInUpperHalf(node: AccessibilityNodeInfo, event: AccessibilityEvent): Boolean {
        val screenHeight = resources.displayMetrics.heightPixels
        var top: Float? = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val start = when {
                    node.textSelectionStart >= 0 -> node.textSelectionStart
                    event.fromIndex >= 0 -> event.fromIndex
                    else -> -1
                }
                val key = AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_KEY
                if (start >= 0 && node.availableExtraData.contains(key)) {
                    val args = Bundle().apply {
                        putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_START_INDEX, start)
                        putInt(AccessibilityNodeInfo.EXTRA_DATA_TEXT_CHARACTER_LOCATION_ARG_LENGTH, 1)
                    }
                    if (node.refreshWithExtraData(key, args)) {
                        @Suppress("DEPRECATION")
                        val rects = node.extras.getParcelableArray(key)
                        (rects?.firstOrNull() as? RectF)?.let { top = it.top }
                    }
                }
            } catch (_: Exception) { /* 不支持就用控件位置 */ }
        }

        if (top == null) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.height() in 1 until screenHeight) top = r.exactCenterY()
        }
        return (top ?: return false) < screenHeight / 2f
    }

    // ========================================================================
    //  选中文本捕获
    // ========================================================================

    /**
     * 从事件中提取选中的文本，并更新 [lastSelectedText]。
     * @return 当前选中的文字；选区为空（只是光标）时返回 null 并清空缓存
     */
    private fun captureSelectedText(event: AccessibilityEvent): String? {
        // 选区起止相同 = 没有选中任何文字（取消选择 / 移动光标）
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED &&
            event.fromIndex >= 0 && event.fromIndex == event.toIndex
        ) {
            clearSelection()
            return null
        }

        // 方法1：从事件的文本列表中获取（部分应用会在这里放选中的文本）
        if (event.text.isNotEmpty()) {
            val fullText = event.text.joinToString("")
            if (fullText.isNotBlank()) {
                val fromIndex = event.fromIndex.coerceAtLeast(0)
                val toIndex = event.toIndex.coerceAtLeast(0)
                if (toIndex > fromIndex && toIndex <= fullText.length) {
                    return remember(fullText.substring(fromIndex, toIndex))
                }
            }
        }

        // 方法2：通过事件来源节点查找当前选中文本
        val source = event.source ?: return null
        val selectedText = extractSelectedTextFromNode(source)
        return if (!selectedText.isNullOrBlank()) remember(selectedText) else null
    }

    private fun remember(text: String): String {
        lastSelectedText = text
        lastSelectedAt = System.currentTimeMillis()
        return text
    }

    private fun clearSelection() {
        lastSelectedText = null
        lastSelectedAt = 0L
        lastSelectedPackage = null
    }

    /**
     * 从节点中提取选中文本（递归查找）
     */
    private fun extractSelectedTextFromNode(node: AccessibilityNodeInfo, depth: Int = 0): String? {
        if (node.isPassword || depth > 30) return null

        val text = node.text?.toString()
        val selectionStart = node.textSelectionStart
        val selectionEnd = node.textSelectionEnd

        if (text != null && selectionStart >= 0 && selectionEnd > selectionStart && selectionEnd <= text.length) {
            return text.substring(selectionStart, selectionEnd)
        }

        // 递归查找子节点
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = extractSelectedTextFromNode(child, depth + 1)
            if (!result.isNullOrBlank()) return result
        }

        return null
    }

    // ========================================================================
    //  自动点击「复制」（浏览器等不发选中事件的应用）
    // ========================================================================

    /**
     * 在屏幕上找到「选中文字工具栏」里的「复制」按钮并点击它。
     *
     * 浏览器（Chrome / WebView 网页、公众号文章等）选中文字时不发无障碍选中事件，
     * 拿不到选中的内容；但选中后弹出的工具栏（复制 / 全选 / 分享…）是一个独立的小窗口，
     * 点一下里面的「复制」，选中的文字就进了剪贴板。
     *
     * 为避免误点网页正文里的「复制 / Copy」按钮（如代码块的 Copy），
     * 只在小窗口里找（工具栏窗口），跳过占屏幕一半以上的主窗口、输入法和本应用窗口。
     *
     * @return 找到并点击成功返回 true
     */
    fun clickCopyInSelectionToolbar(): Boolean {
        val dm = resources.displayMetrics
        val screenArea = dm.widthPixels.toLong() * dm.heightPixels
        val candidates = try {
            windows.sortedByDescending { it.layer } // 最上层的窗口优先
        } catch (e: Exception) {
            Log.w(TAG, "获取窗口列表失败", e)
            return false
        }
        val bounds = Rect()
        val large = mutableListOf<AccessibilityNodeInfo>()

        // 第 1 轮：小窗口（系统 / 浏览器的浮动工具栏都是独立小窗口）
        for (w in candidates) {
            if (w.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD ||
                w.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
            ) continue
            w.getBoundsInScreen(bounds)
            val area = bounds.width().toLong() * bounds.height()
            if (area <= 0) continue
            val root = w.root ?: continue
            if (root.packageName == packageName) continue
            if (area * 2 > screenArea) {
                large += root
                continue
            }
            val copy = findCopyButton(root, requireMenuSiblings = false) ?: continue
            if (clickNodeOrAncestor(copy)) {
                Log.d(TAG, "已点击「复制」：${root.packageName}")
                return true
            }
        }

        // 第 2 轮：全屏窗口（部分 App 的长按菜单是全屏弹窗，如聊天气泡菜单）。
        // 为避免点到网页 / 正文里的「复制」按钮，要求旁边还有「全选 / 分享 / 转发…」等菜单项
        for (root in large) {
            val copy = findCopyButton(root, requireMenuSiblings = true) ?: continue
            if (clickNodeOrAncestor(copy)) {
                Log.d(TAG, "已点击菜单中的「复制」：${root.packageName}")
                return true
            }
        }

        // 第 3 轮：没有工具栏时，请当前输入焦点所在的控件自己执行「复制」（仅限声明支持复制的控件）
        try {
            val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && focused.packageName != packageName &&
                focused.actionList.any { it.id == AccessibilityNodeInfo.ACTION_COPY } &&
                focused.performAction(AccessibilityNodeInfo.ACTION_COPY)
            ) {
                Log.d(TAG, "已通过 ACTION_COPY 复制：${focused.packageName}")
                return true
            }
        } catch (_: Exception) { }
        return false
    }

    /**
     * 广度优先查找「复制」按钮。
     * @param requireMenuSiblings 为 true 时，按钮附近（3 层父节点内）还必须有其他菜单项
     */
    private fun findCopyButton(
        root: AccessibilityNodeInfo,
        requireMenuSiblings: Boolean
    ): AccessibilityNodeInfo? {
        val limit = if (requireMenuSiblings) 1500 else 300
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < limit) {
            val node = queue.removeFirst()
            visited++
            if (CopyButton.matches(
                    node.text?.toString(),
                    node.contentDescription?.toString(),
                    node.viewIdResourceName
                ) && node.isVisibleToUser &&
                (!requireMenuSiblings || hasMenuSiblings(node))
            ) return node
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return null
    }

    /** 「复制」按钮附近是否还有其他选中菜单项（全选 / 分享 / 转发…），用来识别全屏弹窗里的菜单 */
    private fun hasMenuSiblings(copy: AccessibilityNodeInfo): Boolean {
        var container: AccessibilityNodeInfo? = copy.parent
        var level = 0
        while (container != null && level < 3) {
            val labels = mutableListOf<String?>()
            collectLabels(container, labels, budget = intArrayOf(40))
            if (CopyButton.countMenuSiblings(labels) >= 1) return true
            container = container.parent
            level++
        }
        return false
    }

    private fun collectLabels(node: AccessibilityNodeInfo, out: MutableList<String?>, budget: IntArray) {
        if (budget[0]-- <= 0) return
        out += node.text?.toString()
        out += node.contentDescription?.toString()
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { collectLabels(it, out, budget) }
            if (budget[0] <= 0) return
        }
    }

    /** 按钮文字所在节点不一定可点击，向上找最多 3 层可点击的父节点 */
    private fun clickNodeOrAncestor(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        var level = 0
        while (n != null && level <= 3) {
            if (n.isClickable && n.isEnabled) {
                return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            n = n.parent
            level++
        }
        return false
    }

    /**
     * 主动获取当前选中文本（由外部调用）
     */
    fun fetchCurrentSelectedText(): String? {
        rootInActiveWindow?.let { root ->
            if (root.packageName != packageName) {
                extractSelectedTextFromNode(root)?.let { return it }
            }
        }
        // 当前活动窗口里没有：检查屏幕上的其他应用窗口（分屏、小窗、弹窗等）
        return try {
            windows.sortedByDescending { it.layer }.firstNotNullOfOrNull { w ->
                if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) return@firstNotNullOfOrNull null
                val root = w.root ?: return@firstNotNullOfOrNull null
                if (root.packageName == packageName) null else extractSelectedTextFromNode(root)
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val TAG = "TranslateA11y"

        /** 选区稳定多久后自动弹出翻译 */
        private const val AUTO_DELAY_MS = 600L

        /** 网页选中工具栏出现后等多久再自动取词（留出时间拖动选区手柄扩大选择） */
        private const val TOOLBAR_DELAY_MS = 800L

        /** 点击「复制」后等待剪贴板写入的时间 */
        private const val COPY_SETTLE_MS = 250L

        /** 选中文字的缓存有效期：超过后点悬浮球改为读剪贴板，避免一直翻译很久以前选中的内容 */
        private const val SELECTION_TTL_MS = 60_000L

        /** 最近一次捕获的选中文本 */
        @Volatile
        var lastSelectedText: String? = null
            private set

        @Volatile
        private var lastSelectedAt = 0L

        /** 选中文字所在的应用 */
        @Volatile
        private var lastSelectedPackage: CharSequence? = null

        @Volatile
        var instance: TranslateAccessibilityService? = null
            private set

        /** 无障碍服务是否正在运行 */
        val isRunning: Boolean get() = instance != null

        /**
         * 点击选中文字工具栏里的「复制」（需在主线程调用）。
         * 无障碍服务未开启或找不到按钮时返回 false。
         */
        fun copySelectionViaToolbar(): Boolean = try {
            instance?.clickCopyInSelectionToolbar() ?: false
        } catch (e: Exception) {
            Log.w(TAG, "自动点击复制失败", e)
            false
        }

        /** 缓存的选中文字是否来自当前前台应用（拿不到前台应用时视为是） */
        private fun isSameAppAsActiveWindow(): Boolean {
            val selectedPkg = lastSelectedPackage ?: return true
            val activePkg = try {
                instance?.rootInActiveWindow?.packageName
            } catch (_: Exception) {
                null
            } ?: return true
            return activePkg == selectedPkg
        }

        /**
         * 获取当前选中的文本
         * 先尝试缓存（60 秒内有效），再尝试实时抓取
         */
        fun getSelectedText(): String? {
            val cached = lastSelectedText
            if (!cached.isNullOrBlank() &&
                System.currentTimeMillis() - lastSelectedAt < SELECTION_TTL_MS &&
                isSameAppAsActiveWindow()
            ) return cached

            return try {
                instance?.fetchCurrentSelectedText()
            } catch (_: Exception) {
                null
            }
        }
    }
}
