package com.vinext.tactile

import android.util.Log
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/** Keep the exact failed test/stack visible even when Gradle's console omits them. */
class KvmFailureReporter : TestWatcher() {
    override fun failed(error: Throwable, description: Description) {
        Log.e("ViNextKvm", "[v230-gate] FAILED ${description.className}.${description.methodName}: $error", error)
    }
}
