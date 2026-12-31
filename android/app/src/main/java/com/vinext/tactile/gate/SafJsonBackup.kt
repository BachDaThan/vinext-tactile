package com.vinext.tactile.gate

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Bounded, cancelable SAF operations. No Activity or persistable URI grant is retained. */
object SafJsonBackup {
    private val inProgress = AtomicBoolean(false)

    suspend fun read(context: Context, uri: Uri): String = document(context, uri, "r") { descriptor ->
        ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= TargetStore.MAX_BYTES) { "JSON vượt quá 256 KiB" }
                output.write(buffer, 0, count)
            }
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(output.toByteArray())).toString()
        }
    }

    suspend fun write(context: Context, uri: Uri, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        require(bytes.size <= TargetStore.MAX_BYTES)
        document(context, uri, "wt") { descriptor ->
            currentCoroutineContext().ensureActive()
            ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { output -> output.write(bytes) }
        }
    }

    private suspend fun <T> document(context: Context, uri: Uri, mode: String, block: suspend (ParcelFileDescriptor) -> T): T {
        val resolver = context.applicationContext.contentResolver
        if (!inProgress.compareAndSet(false, true)) throw IOException("Thao tác tệp trước đang đóng")
        val signal = CancellationSignal()
        val descriptor = AtomicReference<ParcelFileDescriptor?>()
        val closed = AtomicBoolean(false)
        val workerDone = AtomicBoolean(false)
        val cleanupDone = AtomicBoolean(false)
        val released = AtomicBoolean(false)
        fun releaseSlot() {
            if (workerDone.get() && cleanupDone.get() && released.compareAndSet(false, true)) inProgress.set(false)
        }
        val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        // Separate from UI waiter: even an unresponsive remote DocumentsProvider cannot retain it.
        val pending = io.async {
            val file = resolver.openFileDescriptor(uri, mode, signal) ?: throw IOException("Không mở được tệp")
            descriptor.set(file)
            try {
                if (closed.get()) throw CancellationException("Document operation closed")
                currentCoroutineContext().ensureActive()
                block(file)
            } finally {
                descriptor.compareAndSet(file, null)
                file.close()
            }
        }
        pending.invokeOnCompletion { workerDone.set(true); releaseSlot() }
        try {
            return withTimeout(15_000L) { pending.await() }
        } catch (_: TimeoutCancellationException) {
            throw IOException("Hết thời gian truy cập tệp")
        } finally {
            closed.set(true)
            io.cancel()
            if (pending.isCompleted) {
                cleanupDone.set(true)
                releaseSlot()
            } else {
                // Keep the slot until BOTH the worker and cleanup finish. A provider that
                // ignores cancellation must not create another cleanup thread on every retry.
                Thread({
                    try {
                        runCatching { signal.cancel() }
                        runCatching { descriptor.getAndSet(null)?.close() }
                    } finally {
                        cleanupDone.set(true)
                        releaseSlot()
                    }
                }, "vpn-gate-document-close").apply { isDaemon = true }.start()
            }
        }
    }
}
