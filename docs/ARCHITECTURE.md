# Architecture — standalone Core v2.3.0

`com.vinext.tactile` is a user-opened VPN pre-flight gate and shortcut launcher. It is not a VPN service, traffic interceptor, accessibility helper, thermal daemon or foreground-app monitor.

## Entry points and dependencies

```text
MainActivity (HardwareProfiler snapshot + target manager)
  ├─ TargetStore: one private SharedPreferences JSON entry
  ├─ InstalledAppCatalog: scoped LAUNCHER / HTTPS-handler queries
  ├─ SAF JSON import/export: bounded local IO
  └─ TargetLauncher.pin → ShortcutManager → explicit VpnGateActivity Intent

Main button / pinned shortcut / external explicit Intent
  → ProtectedTarget validation (no approved/bypass extras)
  → VpnGateActivity
       ├─ GateEnvironment: active Network/VPN, timezone, location-provider states
       ├─ GateSession: ticket/generation, exact network handle, 60-second TTL
       ├─ IpCheckClient → same Network.openConnection
       │    └─ IpFallback → one connection, sequential providers, bounds/cancellation
       └─ current local facts + GatePolicy + fresh session
            → ACTION_VIEW (selected browser package, or Android default)
            → getLaunchIntentForPackage (App)
            → finish gate
```

Only `MainActivity` and exported `VpnGateActivity` are declared. Standard `Application`, no custom startup work. Manifest merger removals explicitly prevent AndroidX Startup/ProfileInstaller/AppLocales components and the unused generated private receiver permission from reintroducing a startup/background path. The **compiled APK audit** must independently verify the result; source manifest inspection is not enough.

Permissions: INTERNET and ACCESS_NETWORK_STATE only. No Accessibility, SUBSTRATE_BRIDGE, QUERY_ALL_PACKAGES, location, overlay, Usage Access, notification, foreground-service or wakelock permission. Queries expose launchable Apps and generic HTTPS handlers, plus the explicit Proton helper package; `getInstalledPackages/getInstalledApplications` are not used.

## Gate lifecycle

- On resume: clear override/result, read local facts, validate target, then scan only if Core's active network has VPN transport.
- Exactly five rows: VPN, country, proxy, timezone, GPS/network-location off. The actual URL/package and chosen browser are also displayed, but are not a sixth criterion.
- A scan gets an in-memory generation ticket. Only the current ticket and matching Network handle may publish evidence.
- On pause/stop: cancel coroutine/deadline/expiry, disconnect the active HTTP connection, clear session/override. Unregister the network callback on stop.
- Network loss/identity/transport change invalidates. A stable VPN Network can still change its exit IP without an Android network event; the 60-second TTL does not make that detectable.
- UI scan deadline is 20 seconds; each HTTP request has connect/read timeouts (2.5/3 seconds), redirects disabled, cache disabled and a 64 KiB decoded-body limit. A timer disconnects HTTP at the budget. OS DNS itself may finish later; it holds no Activity/Context, a global slot caps IP workers at one, and a stale generation cannot enable launch.
- Before launch, re-read VPN/Network/timezone/providers and verify the monotonic TTL. No approval is serialized to Bundle, preferences, JSON or shortcut extras. Override/confirm View state restoration is disabled.
- Back and touch-outside are blocked. Explicit Exit finishes the affinity; a successful explicit destination launch finishes the gate. Android can still kill an Activity/process, and Home is not blocked.

## Evidence and fail-closed policy

Fixed order: ipapi.is → ip-api.com HTTP → ipwho.is → Cloudflare trace → up to three custom HTTPS endpoints. Only HTTP errors (including 429), timeouts/read errors or malformed data advance the chain. A valid negative country/proxy result stops; no provider shopping for PASS.

`ProxyStatus` is CLEAN / DETECTED / UNKNOWN. JSON booleans are not coerced from strings or numbers. Country-only providers always produce UNKNOWN, even if an unrelated field looks clean. The current per-screen override may allow GPS/unreadable provider state or UNKNOWN proxy only. DETECTED, absent IP evidence, disabled VPN, rejected country and timezone remain blocked.

The requested country set is US/CA/JP/SG/GB + EU27 (32 total), never VN. Timezone rejects the two Vietnam IDs and **any** current UTC+07:00 offset.

## Storage and Intent boundary

Schema v1: `{version, targets, custom_apis}`. Target fields: `id`, `name`, `target_type`, `target_value`, `browser_pkg`. Full input validation precedes a single preference commit. JSON≤256 KiB, targets≤200, IDs unique, APIs≤3. Disk/package scanning happens off the UI thread; HardwareProfiler is a one-shot local snapshot on resume, not a poller.

Only HTTPS Web/API URLs; no credentials, fragments, arbitrary Intent URIs/components/flags. App targets are package names, never the Core itself. Selected browser unavailable → error, not an unannounced fallback. Pinned shortcuts contain a validated target snapshot; deleting/importing settings cannot revoke launcher-owned old shortcuts.

SAF explicitly exports plaintext JSON, with a sensitive-data warning. Auto backup/device transfer are excluded. There is no embedded API key, analytics endpoint or target data in IP requests/diagnostics.

## Retained archive versus active product

Native C11, JNI, bundled v220 Wasm/capsule and independent thermal/Canvas/context math remain regression-tested, with zero allocation and the original native budget/watchdog/chord constraints. They do not run at launcher startup. `OtaUpdateManager` now contains local capsule helpers only; no network updater/executor. Core service, tile, emergency receiver, Shizuku/companion IPC, old dashboard/tuning execution paths were removed.

`:plugin` remains an archived, opt-in v2.2.0 module; it is not a dependency or build/test/release prerequisite. If explicitly audited separately, it must still be <300000 B, no INTERNET/native library, `canRetrieveWindowContent=false`, signature bridge and matching certificate. Current default CI does not build it or claim those APK checks ran.

See [verification and migration record](VPN_GATE_UPGRADE.md) for the exact retired/current test inventory and what remains unverified.
