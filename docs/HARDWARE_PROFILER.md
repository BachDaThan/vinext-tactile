# HardwareProfiler — passive launcher card (v2.3.0)

`MainActivity.onResume()` takes a local snapshot with the retained `HardwareProfiler.scan()` helper. The new card shows:

- battery percentage from Android's sticky BATTERY_CHANGED snapshot;
- battery temperature (°C), current (µA normalized to mA) and charging state;
- display dimensions/refresh rate and Android API level.

No broadcast subscription, service, temperature poller, notification, battery exemption or automatic native initialization is started. Opening/resuming the launcher refreshes the card. This is telemetry, not a cooling action. Unsupported OS values are bounded/fallback values in the existing reader, not a physical measurement guarantee.

## Retained calculations are not active protection

`HardwareProfiler` still supports panel classification from Android feature flags and an explicit probed pointer count for independent native/thermal regressions. It estimates a ≤5-point panel/FIFO320 B versus OEM/FIFO1024 B profile. Feature flags do not prove a screen's physical pointer limit.

The old Multi-Touch Probe UI, dashboard/tuning service hooks, overlay, auto-discharge and 39°C warning service are retired from Core. The new launcher does not apply those presets or a native thermal filter. Legacy heat thresholds (35.8/36.2/<35.0°C versus OEM37/38.5/<36.5°C), ADPF/Q10/math tests remain independent regressions, described historically in `OMEGA_V2_2_0_AUDIT.md`.

The total device battery current cannot attribute drain to one particular app. No current read is used to kill another app or request new permissions.

## Evidence boundary

The API31/35 CI definition injects an emulated sensor and, separately, real Android BatteryManager fixture temperatures via `dumpsys battery`, then asserts the card shows 36.4°C and an independent 39.2°C replay. In [run52864761835 / e10787f](https://github.com/BachDaThan/vinext-tactile/actions/runs/52864761835), API31 passed all8 instrumentation cases and the independent39.2°C replay. API35 completed the36.4°C card case, but another case timed out waiting for Gate window focus (7passed/1failed/0skipped), so its39.2°C replay was not reached. This is not an all-KVM PASS or a physical-phone measurement.

Galaxy M51/Android12/replacement5-point/FIFO320 B is the prior user-specified scenario, not fresh device evidence. No physical M51 thermal/cooling, battery-life, One UI survival or touchscreen-repair result is claimed by this upgrade.
