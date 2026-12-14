package io.github.wwlgter.xingbian.ui

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * 三级震动。Android 官方建议优先用 HapticFeedbackConstants 的动作常量，
 * 这样跟系统其它 App 的手感一致；CONFIRM 只有 API 30+ 才有，低版本退回 LONG_PRESS。
 */
object Haptics {
    fun light(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }
    fun medium(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }
    fun strong(v: View) {
        val c = if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM
                else HapticFeedbackConstants.LONG_PRESS
        v.performHapticFeedback(c)
    }
}
