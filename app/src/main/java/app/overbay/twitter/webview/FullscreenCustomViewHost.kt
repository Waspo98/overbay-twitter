package app.overbay.twitter.webview

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.widget.FrameLayout

/**
 * Synchronously attaches Chromium's HTML5 fullscreen custom view directly to the Activity
 * [android.view.Window.getDecorView] so video surfaces never stall on async Compose reparenting.
 */
internal class FullscreenCustomViewHost(
    private val context: Context,
    private val onFullscreenChange: (Boolean) -> Unit
) {
    private var container: FrameLayout? = null
    private var activeView: View? = null
    private var callback: WebChromeClient.CustomViewCallback? = null

    val isShowing: Boolean
        get() = container != null

    fun show(view: View, customViewCallback: WebChromeClient.CustomViewCallback?) {
        if (activeView === view && container != null) {
            callback = customViewCallback
            return
        }
        val prevCallback = callback
        detachContainerOnly()
        callback = null
        if (prevCallback != null && prevCallback !== customViewCallback) {
            runCatching { prevCallback.onCustomViewHidden() }
        }

        val decorView = context.findActivity()?.window?.decorView as? ViewGroup
        if (decorView == null) {
            runCatching { customViewCallback?.onCustomViewHidden() }
            onFullscreenChange(false)
            return
        }

        (view.parent as? ViewGroup)?.removeView(view)
        val host = FrameLayout(context).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true
            isFocusable = true
            addView(
                view,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
        decorView.addView(
            host,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        container = host
        activeView = view
        callback = customViewCallback
        onFullscreenChange(true)
    }

    fun onHideFromChrome() {
        callback = null
        val hadView = detachContainerOnly()
        if (hadView) {
            onFullscreenChange(false)
        }
    }

    fun hide() {
        val cb = callback
        callback = null
        val hadView = detachContainerOnly()
        if (cb != null) {
            runCatching { cb.onCustomViewHidden() }
        }
        if (hadView || cb != null) {
            onFullscreenChange(false)
        }
    }

    fun detach() {
        callback = null
        if (detachContainerOnly()) {
            onFullscreenChange(false)
        }
    }

    private fun detachContainerOnly(): Boolean {
        val currentContainer = container
        val currentView = activeView
        container = null
        activeView = null
        if (currentView != null) {
            (currentView.parent as? ViewGroup)?.removeView(currentView)
        }
        if (currentContainer != null) {
            (currentContainer.parent as? ViewGroup)?.removeView(currentContainer)
            return true
        }
        return currentView != null
    }

    private tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
