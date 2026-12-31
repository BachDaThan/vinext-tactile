package com.vinext.tactile.gate

/** In-memory, single-screen state. A shortcut/backup can never restore an approval. */
class GateSession {
    var evidence: IpEvidence? = null
        private set
    private var generation = 0L
    private var networkHandle: Long? = null
    private var completedAt: Long? = null

    fun invalidate() {
        generation++
        networkHandle = null
        completedAt = null
        evidence = null
    }

    fun begin(network: Long?): Long {
        invalidate()
        networkHandle = network
        return generation
    }

    fun isCurrent(ticket: Long) = generation == ticket

    /** Late/cancelled workers and another Network cannot publish a result. */
    fun accept(ticket: Long, network: Long?, ip: IpEvidence?, nowMs: Long): Boolean {
        if (!isCurrent(ticket) || network == null || network != networkHandle || nowMs < 0L) return false
        evidence = ip
        completedAt = nowMs
        return true
    }

    fun fresh(network: Long?, nowMs: Long): Boolean {
        val completed = completedAt ?: return false
        return network != null && network == networkHandle && nowMs >= completed && nowMs - completed < TTL_MS
    }

    fun mayOpen(network: Long?, local: GateFacts, overrideWarnings: Boolean, nowMs: Long): Boolean =
        fresh(network, nowMs) && GatePolicy.mayOpen(local.copy(evidence = evidence), overrideWarnings)

    companion object { const val TTL_MS = 60_000L }
}
