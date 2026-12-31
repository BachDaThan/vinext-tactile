package com.vinext.tactile

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.View
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.Closeable

/** KVM task ownership, not a replacement Activity or a focus-forcing mechanism.
 * ActivityScenario launches with NEW_TASK|CLEAR_TASK, so this fixture owns its root
 * task. Finish/remove it and await destruction, decor detachment and task removal
 * before close(). This avoids core1.6.1's teardown EmptyActivity + asynchronous
 * finish broadcast (removed upstream on API30+), which otherwise creates more
 * task transitions between tests. No app code, permissions, focus/Back assertion
 * or focus timeout changes. Used only by the API31/35 disposable-emulator suite.
 * Upstream: android/android-test@ea2ea816594180ed12155d60f297d16864818f43. */
internal fun <A : Activity, R> ActivityScenario<A>.useOwnedTask(block: (ActivityScenario<A>) -> R): R {
    val scenario = this
    val cleanup = Closeable {
        // Nested use preserves the first cleanup failure if library close also fails;
        // the outer use preserves the original test failure with cleanup suppressed.
        scenario.use {
            if (scenario.state != Lifecycle.State.DESTROYED) {
                var decor: View? = null
                var taskId = -1
                lateinit var manager: ActivityManager
                scenario.onActivity { activity ->
                    check(activity.isTaskRoot) { "Fixture may remove only its own root task" }
                    taskId = activity.taskId
                    manager = activity.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    decor = activity.window.decorView
                    activity.finishAndRemoveTask()
                }
                fun released(): Boolean {
                    var attached = false
                    InstrumentationRegistry.getInstrumentation().runOnMainSync {
                        attached = decor?.isAttachedToWindow == true
                    }
                    return scenario.state == Lifecycle.State.DESTROYED && !attached &&
                        manager.appTasks.none { it.taskInfo?.taskId == taskId }
                }
                val end = SystemClock.elapsedRealtime() + 8_000L
                while (!released() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(40L)
                check(released()) { "Owned task did not destroy/detach/disappear before the next test" }
                Log.i("ViNextKvm", "[v230-gate] ownedTask=$taskId cleanup=destroyed/detached/removed")
            }
        }
    }
    return cleanup.use { block(scenario) }
}
