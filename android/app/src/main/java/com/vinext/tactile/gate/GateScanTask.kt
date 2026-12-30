package com.vinext.tactile.gate

import android.content.Context
import android.net.Network
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel

/**
 * A one-shot foreground-owned operation, NOT a service or poller. Its IO scope is
 * intentionally separate from the UI waiter: an OS DNS call ignoring cancellation
 * must not keep a destroyed Activity's suspended continuation alive.
 */
class GateScanTask(context: Context, network: Network) : AutoCloseable {
    private val application = context.applicationContext
    private val client = IpCheckClient()
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val result = io.async {
        try {
            val apis = TargetStore(application).load().customApis
            client.check(network, apis)
        } finally {
            client.close()
        }
    }

    suspend fun await(): IpCheckResult = result.await()

    override fun close() {
        io.cancel()
        client.close()
    }
}
