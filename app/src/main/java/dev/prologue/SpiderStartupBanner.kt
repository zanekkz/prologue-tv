package dev.prologue

import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** Some Spider implementations attach their initialization progress to the host decor directly. */
internal fun suppressSpiderStartupBanner(decor: ViewGroup) {
    val position = IntArray(2)
    val blocked = java.util.WeakHashMap<View, Unit>()
    val labels = listOf("正在初始化本地代理", "正在读取远程配置", "正在加载远程配置",
        "正在等待 Go 服务响应", "正在等待Go服务响应")
    val percentage = Regex("""\s*\d{1,3}%\s*""")
    fun hasPercentage(view: View): Boolean = when (view) {
        is TextView -> percentage.matches(view.text ?: "")
        is ViewGroup -> (0 until view.childCount).any { hasPercentage(view.getChildAt(it)) }
        else -> false
    }
    fun suppress(view: View) {
        if (blocked.containsKey(view)) {
            // Apply on the render node before the first frame; visibility alone waits for layout.
            if (view.alpha != 0f) view.alpha = 0f
            return
        }
        if (view.visibility != View.VISIBLE || view is androidx.compose.ui.platform.AbstractComposeView) return
        if (view is TextView && view.text?.startsWith("正在") == true) {
            view.getLocationInWindow(position)
            if (position[1] > decor.height / 5) return
            var banner: View = view
            var ancestor = view.parent as? View
            while (ancestor != null && ancestor !== decor && ancestor.height in 1..(decor.height / 5)) {
                banner = ancestor
                ancestor = ancestor.parent as? View
            }
            if (banner === view || !labels.any { view.text?.startsWith(it) == true } && !hasPercentage(banner)) return
            blocked[banner] = Unit
            banner.alpha = 0f
            banner.visibility = View.INVISIBLE
            Log.i("PrologueSourceUI", "plugin startup banner suppressed")
        } else if (view is ViewGroup) {
            for (index in 0 until view.childCount) suppress(view.getChildAt(index))
        }
    }
    decor.viewTreeObserver.addOnPreDrawListener {
        if (decor.height > 0) suppress(decor)
        true
    }
}
