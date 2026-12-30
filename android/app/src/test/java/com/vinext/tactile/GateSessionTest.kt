package com.vinext.tactile

import com.vinext.tactile.gate.GateFacts
import com.vinext.tactile.gate.GateSession
import com.vinext.tactile.gate.IpEvidence
import com.vinext.tactile.gate.ProxyStatus
import org.junit.Assert.*
import org.junit.Test

/** Pure state-machine tests: clocks/networks are explicit values, never Android/HTTP mocks. */
class GateSessionTest {
    private val clean = IpEvidence("US", ProxyStatus.CLEAN, "test")
    private val local = GateFacts(true, true, true, null)

    @Test fun unverifiedFactsCannotSupplyAnApproval() {
        val gate = GateSession()
        assertFalse(gate.mayOpen(11L, local.copy(evidence = clean), true, 10L))
        assertFalse(gate.accept(0L, 11L, clean, 10L))
    }
    @Test fun exactCheckedNetworkAndAllFiveConditionsCanOpen() {
        val gate = GateSession()
        val ticket = gate.begin(11L)
        assertTrue(gate.accept(ticket, 11L, clean, 10L))
        assertTrue(gate.mayOpen(11L, local, false, 10L))
        assertEquals(clean, gate.evidence)
    }
    @Test fun approvalExpiresAtExactlySixtySecondsAndRejectsClockRollback() {
        val gate = GateSession()
        gate.accept(gate.begin(11L), 11L, clean, 100L)
        assertTrue(gate.fresh(11L, 60_099L))
        assertFalse(gate.fresh(11L, 60_100L))
        assertFalse(gate.fresh(11L, 99L))
        assertFalse(gate.mayOpen(11L, local, true, 60_100L))
    }
    @Test fun aDifferentNetworkCannotReuseOrPublishEvidence() {
        val gate = GateSession()
        val ticket = gate.begin(11L)
        assertFalse(gate.accept(ticket, 12L, clean, 100L))
        assertTrue(gate.accept(ticket, 11L, clean, 100L))
        assertFalse(gate.mayOpen(12L, local, true, 101L))
        assertFalse(gate.mayOpen(null, local, true, 101L))
    }
    @Test fun stopTimeoutOrNetworkInvalidationRejectsEveryLateWorker() {
        val gate = GateSession()
        val first = gate.begin(11L)
        gate.invalidate()
        assertFalse(gate.accept(first, 11L, clean, 100L))
        val second = gate.begin(11L)
        assertFalse(gate.accept(first, 11L, clean, 101L))
        assertTrue(gate.accept(second, 11L, clean, 101L))
        gate.invalidate()
        assertNull(gate.evidence)
        assertFalse(gate.mayOpen(11L, local, true, 102L))
    }
    @Test fun refreshAndMissingNetworkNeverInheritApproval() {
        val gate = GateSession()
        gate.accept(gate.begin(11L), 11L, clean, 100L)
        gate.begin(11L)
        assertFalse(gate.mayOpen(11L, local, true, 101L))
        assertFalse(gate.accept(gate.begin(null), null, clean, 102L))
    }
    @Test fun overrideCannotReplaceFailedIpCheckOrKnownNegativeEvidence() {
        val gate = GateSession()
        gate.accept(gate.begin(11L), 11L, null, 100L)
        assertFalse(gate.mayOpen(11L, local, true, 101L))
        for (ip in listOf(clean.copy(country = "VN"), clean.copy(proxy = ProxyStatus.DETECTED))) {
            gate.accept(gate.begin(11L), 11L, ip, 100L)
            assertFalse(gate.mayOpen(11L, local, true, 101L))
        }
    }
    @Test fun localFactsAreRecheckedAndUnknownProxyNeedsCurrentExplicitOverride() {
        val gate = GateSession()
        gate.accept(gate.begin(11L), 11L, clean.copy(proxy = ProxyStatus.UNKNOWN), 100L)
        assertFalse(gate.mayOpen(11L, local, false, 101L))
        assertTrue(gate.mayOpen(11L, local, true, 101L))
        assertFalse(gate.mayOpen(11L, local.copy(vpn = false), true, 101L))
        assertFalse(gate.mayOpen(11L, local.copy(timeZoneOk = false), true, 101L))
        gate.accept(gate.begin(11L), 11L, clean, 100L)
        assertFalse(gate.mayOpen(11L, local.copy(locationOff = false), false, 101L))
        assertTrue(gate.mayOpen(11L, local.copy(locationOff = false), true, 101L))
    }
}
