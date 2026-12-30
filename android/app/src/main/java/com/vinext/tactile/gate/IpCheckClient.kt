package com.vinext.tactile.gate

import android.net.Network
import java.net.HttpURLConnection
import java.util.concurrent.atomic.AtomicBoolean

/** No Activity/Context retained; there is intentionally no non-VPN/default-network overload. */
class IpCheckClient : AutoCloseable {
    private val lock = Any()
    private val started = AtomicBoolean(false)
    private var active: IpFallback? = null
    private var cancelled = false
    private var checkDone = false
    private var cleanupRunning = false

    fun check(network: Network, customApis: List<String>): IpCheckResult {
        check(started.compareAndSet(false, true)) { "Chỉ dùng client cho một lượt kiểm tra" }
        // Keep this slot until BOTH OS IO and asynchronous cleanup finish. Uninterruptible
        // DNS/disconnect cannot accumulate workers on recreation or repeated shortcut taps.
        if (!scanInProgress.compareAndSet(false, true)) return IpCheckResult(null,
            listOf("Lượt kiểm tra trước đang đóng kết nối; hãy thử Quét lại sau"))
        var worker: IpFallback? = null
        try {
            val operation = IpFallback(IpEndpoints.chain(customApis), { url -> network.openConnection(url) as HttpURLConnection })
            worker = operation
            synchronized(lock) {
                active = operation
                if (cancelled) operation.cancel()
            }
            return operation.check()
        } finally {
            worker?.close() // IO thread only; never hold the state lock during disconnect.
            synchronized(lock) {
                if (active === worker) active = null
                checkDone = true
                if (!cleanupRunning) scanInProgress.set(false)
            }
        }
    }

    override fun close() {
        val worker = synchronized(lock) {
            cancelled = true
            val operation = active ?: return
            active = null
            cleanupRunning = true
            operation.cancel() // Immediate: no fallback may start after the screen leaves.
            operation
        }
        // disconnect() may wait on an in-flight OS read lock. Never block the UI waiter.
        Thread({
            try { worker.close() }
            finally {
                synchronized(lock) {
                    cleanupRunning = false
                    if (checkDone) scanInProgress.set(false)
                }
            }
        }, "vpn-gate-disconnect").apply { isDaemon = true }.start()
    }

    companion object { private val scanInProgress = AtomicBoolean(false) }
}
