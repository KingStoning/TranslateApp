package com.translate.app.service

import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/**
 * 在后台读取剪贴板。
 *
 * Android 10+ 只有拥有窗口焦点的应用才能读剪贴板：临时添加一个 1px、可获得焦点的透明窗口，
 * 在 onWindowFocusChanged(true) 时读取，读完立即移除，焦点还给原来的应用。超时也兜底读一次。
 *
 * 有悬浮窗权限时用普通悬浮窗（已在真机验证可行）；否则用无障碍悬浮窗。
 *
 * @param host 宿主 Service；[accessibilityOverlay] 为 true 时必须是无障碍服务本身
 */
class ClipboardReader(
    private val host: Context,
    private val accessibilityOverlay: Boolean
) {
    private val appContext = host.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var probe: View? = null
    private var probeWindowManager: WindowManager? = null

    /** 直接读取（应用在前台或 Android 9 及以下时可用） */
    fun readNow(): String? {
        return try {
            val clip = (appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                .primaryClip ?: return null
            val sb = StringBuilder()
            // 遍历所有 clip 项拼接（链接会将文字拆成多项）
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).coerceToText(appContext)?.let { sb.append(it) }
            }
            sb.toString().trim().takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /** 先直接读，读不到再临时获取焦点后读；主线程回调 */
    fun read(callback: (String?) -> Unit) {
        val direct = readNow()
        if (!direct.isNullOrBlank()) {
            callback(direct)
            return
        }
        readWithFocus(callback)
    }

    /** 临时获取焦点后读取（剪贴板刚被别的应用改过时，直接读可能拿到旧内容，用这个） */
    fun readWithFocus(callback: (String?) -> Unit) {
        release()

        val useAppOverlay = !accessibilityOverlay || canDrawOverlays()
        val wm = (if (useAppOverlay) appContext else host)
            .getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val type = if (useAppOverlay) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        } else WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY

        var finished = false
        lateinit var view: View
        lateinit var timeout: Runnable

        fun finish() {
            if (finished) return
            finished = true
            handler.removeCallbacks(timeout)
            val text = readNow()   // 先读（此时仍持有焦点），再移除窗口
            if (probe === view) release()
            callback(text)
        }
        timeout = Runnable { finish() }

        view = object : View(appContext) {
            override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
                super.onWindowFocusChanged(hasWindowFocus)
                if (hasWindowFocus) post { finish() }
            }
        }

        val params = WindowManager.LayoutParams(
            1, 1, type,
            // 注意：不能有 FLAG_NOT_FOCUSABLE，否则拿不到焦点
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSPARENT
        ).apply { gravity = Gravity.TOP or Gravity.START }

        try {
            wm.addView(view, params)
            probe = view
            probeWindowManager = wm
            handler.postDelayed(timeout, 800)
        } catch (e: Exception) {
            Log.w(TAG, "添加剪贴板焦点窗口失败", e)
            finished = true
            callback(readNow())
        }
    }

    fun release() {
        probe?.let { v -> try { probeWindowManager?.removeView(v) } catch (_: Exception) {} }
        probe = null
        probeWindowManager = null
    }

    private fun canDrawOverlays(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(appContext)

    companion object {
        private const val TAG = "ClipboardReader"
    }
}
