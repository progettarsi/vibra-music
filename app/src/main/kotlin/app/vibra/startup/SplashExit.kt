package app.vibra.startup

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.PathInterpolator

/**
 * Android 12+ splash handoff into [app.vibra.ui.components.VibraBrandLoaderOverlay].
 *
 * Holds the system splash via a bounded [ViewTreeObserver.OnPreDrawListener] until the activity
 * resolves its initial route and arms `VibraBrandLoaderOverlay` (preventing any blank frame or
 * uncovered Home flash), then cross-dissolves the splash without scaling the icon so the static
 * frosted-glass VIBRA wave melts seamlessly into the single B/W mesh + blurred opening animation.
 */
object SplashExit {
    internal const val FADE_DURATION_MS = 140L
    internal const val MAX_PRE_DRAW_HOLD_MS = 450L
    private val emphasized = PathInterpolator(0.2f, 0f, 0f, 1f)

    fun install(
        activity: Activity,
        isReady: () -> Boolean = { true },
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val content = activity.findViewById<View>(android.R.id.content)
        if (content != null && !isReady()) {
            val deadlineMs = SystemClock.uptimeMillis() + MAX_PRE_DRAW_HOLD_MS
            val preDrawListener =
                object : ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (isReady() || SystemClock.uptimeMillis() >= deadlineMs) {
                            content.viewTreeObserver.removeOnPreDrawListener(this)
                            return true
                        }
                        return false
                    }
                }
            content.viewTreeObserver.addOnPreDrawListener(preDrawListener)
            content.postDelayed({ content.invalidate() }, MAX_PRE_DRAW_HOLD_MS + 16L)
        }

        activity.splashScreen.setOnExitAnimationListener { view ->
            view
                .animate()
                .alpha(0f)
                .setDuration(FADE_DURATION_MS)
                .setInterpolator(emphasized)
                // Removing the splash view from inside its animation end callback can invalidate
                // the window hierarchy while Compose is still placing Lookahead children on the
                // same frame (notably the player cover when opening Search immediately at launch).
                .withEndAction { view.postOnAnimation { view.remove() } }
                .start()
        }
    }
}
