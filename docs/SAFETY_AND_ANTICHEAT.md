# Safety, privacy and scope — Core v2.3.0

## What this app does

A user opens Core or a pinned shortcut. Core checks five point-in-time facts, then allows an explicit App/HTTPS destination launch according to a fail-closed policy. It neither creates a VPN nor modifies, injects into, monitors or controls the destination process.

Core declares only INTERNET + ACCESS_NETWORK_STATE, two Activities, no services/receivers/providers. No Accessibility, IPC bridge, QUERY_ALL_PACKAGES, Usage Access, overlay, location permission, notifications, wakelocks or exemption from battery management. Transitive startup components are removed and must be checked again in the built APK. No `ptrace`, `LD_PRELOAD`, cross-process memory access or screen-content retrieval.

It cannot promise not to be killed by One UI: it instead avoids relying on background survival. Leaving the gate invalidates approval. The destination is opened only by the explicit confirmation button, not by a broadcast/shortcut extra or background callback.

## What the checks cannot prove

- An active VPN on Core does **not** establish that the destination App/browser is included in that VPN's split-tunnel rules. Set those rules yourself.
- A destination can switch networks, use its own proxy/VPN, resolve another route, or remain open after the 60-second pre-flight result expires. The gate has no post-launch enforcement.
- Geo-IP and proxy APIs may be incomplete, rate-limited, stale or dishonest. `proxy=false` means only what that provider returned, not an IP-cleanliness/anonymity certificate.
- ip-api.com fallback is **unauthenticated HTTP** by request. An on-path party can read or modify that response. Only that exact hostname has a cleartext exception; this does not make its result trustworthy. TLS is never disabled for other endpoints.
- The country allowlist is the requested configuration, not verified eligibility for Meta or any third-party product.
- A stable Android VPN Network may change exit IP without an observable Network change. Current local facts and the 60-second TTL reduce stale approvals; they cannot eliminate routing races.
- A public API accepting requests over Core's VPN is not a security proof for the destination URL or its content. The gate displays the actual target, including data from untrusted explicit Intents.

## Non-overridable versus explicit exceptions

No IP evidence, disabled VPN, unsupported/VN country, forbidden timezone and detected `proxy=true` always block. Valid negative evidence stops fallback; the app never keeps asking until an API says PASS.

Proxy missing/country-only → UNKNOWN. Only a user-set, current-screen **GPS/unknown-proxy** override may permit that uncertainty or a GPS/provider warning. It is visibly not clean, is not persisted/restored, and does not override a known proxy. This is an exception chosen by the user, not an automatic downgrade to PASS.

## Data handling

- Battery/temperature/display facts are read locally when the launcher opens; no continuous telemetry upload/polling.
- Location-provider enablement is read without coordinates/location permission.
- Scoped PackageManager queries return launchable Apps and generic browsers; no all-package enumeration or app-usage monitoring in the active UI.
- IP providers necessarily learn Core's egress IP, request metadata and a generic User-Agent. Target App names/packages/URLs and the target list are not sent to them.
- At most one IP worker, one current connection and bounded request bodies. Cancellation/disconnect on exit; a blocking OS DNS operation may outlast UI cancellation but cannot publish an obsolete result.
- API diagnostics contain fixed labels/statuses, never raw bodies or token-bearing custom URLs.
- JSON backups are **plaintext** and may contain names, destinations or API secrets. Export is explicit through SAF with a warning. Automatic backup/device transfer is excluded.
- HTTPS-only custom API host validation rejects literal/local hostnames, but is **not** a DNS rebinding/private-address firewall. Only configure endpoints you trust.
- Shortcuts keep a snapshot; removing an entry from settings is not revocation of an already pinned launcher shortcut. Remove it separately.

## Legacy preservation, not a claim of an active repair service

Native math/VM/capsule verification remains for regression and functional interoperability. The standalone launcher does not activate those native paths or fetch remote rules. Thermal overlay/automatic discharge, hardware-warning notification and companion execution are retired. Existing C11 zero-allocation/≤8192 B/watchdog200ms/chord1.5s regressions remain, not evidence of physical screen repair or device cooling.

The archived Plugin remains opt-in and outside default Core CI. If still installed from v2.2, its Accessibility service is a separate installed app: disable/remove it yourself if no longer wanted. Core does not secretly disable another app or request privileged settings access.

## Release/evidence discipline

Source contracts, parser fixtures, JVM HTTP fixtures, Robolectric, emulator and physical-device observations are separate forms of evidence. No skipped/unrun Android test is counted as pass. Full Core APK/resource/R8/NSC and live endpoint behavior still require Android verification for this upgrade; no M51 physical result is claimed.

Publication is manual opt-in on tested main with all CI gates passed and the pre-existing PKCS12 identity. CI test identities are disposable and never published. No new production key is generated if secrets are missing/wrong.
