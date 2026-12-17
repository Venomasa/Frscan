package com.frscan.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.core.app.ActivityOptionsCompat
import androidx.fragment.app.FragmentActivity

/**
 * Implemented by the activity: keeps the current window insets while an external scanner or
 * camera activity opens, so the system bars it hides cannot make our layout jump for a frame.
 */
interface ExternalLaunchHost {
    fun prepareExternalLaunch()
}

/** Unwraps nested [ContextWrapper]s to locate the hosting [Activity], or null. */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Unwraps nested [ContextWrapper]s to locate the hosting [FragmentActivity], or null. */
tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

/**
 * Call right before launching the ML Kit scanner or the system camera. Freezes the insets and
 * returns a fade transition (instead of the default slide and scale) for the launch.
 */
fun Context.prepareExternalLaunch(): ActivityOptionsCompat {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is ExternalLaunchHost) {
            ctx.prepareExternalLaunch()
            break
        }
        ctx = ctx.baseContext
    }
    return ActivityOptionsCompat.makeCustomAnimation(this, android.R.anim.fade_in, android.R.anim.fade_out)
}
