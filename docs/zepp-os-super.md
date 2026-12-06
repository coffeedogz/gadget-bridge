# Zepp OS "super" test build — quick instruction sheet

This document describes the experimental Zepp OS work collected on
`github/super` and the PR-sized branches derived from it.

The build is intended for testing on a real watch. It is not a claim that all
features are ready for upstream: each branch should be reviewed and merged
separately.

## Quick build

```bash
./gradlew :app:assembleMainlineDebug --max-workers=3
```

The APK is written under:

```text
app/build/outputs/apk/mainline/debug/app-mainline-debug.apk
```

Keep the compiler limited to 3–4 workers on a laptop to avoid making the
machine unresponsive.

## Suggested PR split

| Branch | Scope | Base |
| --- | --- | --- |
| `github/side-service` | Side-service transport, fetch/download, image conversion, file transfer, Internet Helper integration | `master` |
| `github/app-side-runtime` | WebView `app-side.js` runtime, `.zab` import, registry and runtime screen | `github/side-service` |
| `github/grsp-console` | Bluetooth command console, GRSP presets and read-only file commands | `master` |
| `github/grsp-docs` | GRSP sensor-streaming notes | `master` |
| `github/sensor-stream` | Log-only sensor streaming UI and CSV export | `github/grsp-console` |
| `github/biocharge` | HybridCharge/Body Energy chart improvements | `master` |
| `github/weather` | Weather location management and weather updates | `master` |
| `github/muscles` | Strength-workout muscle figure and catalog tests | `master` |
| `github/readiness-docs` | Readiness/BioCharge protocol notes | `master` |
| `github/super-docs` | This instruction sheet and PR index | `master` |

The install-session/music-upload work is currently merged into `super` from
the fork branch `jr-zepp-os-install-session`; it should be proposed separately
against the upstream install-session series.

## Side service

The side-service implementation is generic and does not contain per-app
adapters. App-specific behaviour comes from the app-side bundle.

Requirements:

1. Install and enable the Gadgetbridge Internet Helper.
2. Enable Internet access for watch apps in the device settings.
3. Allow each host used by an app in the Internet Helper firewall.

The firewall is deny-by-default. Typical rules:

```text
fapi.binance.com             ALLOW
api.binance.com              ALLOW
crypto-tracker.idct.tech     ALLOW
wttr.in                      ALLOW
```

A missing rule normally appears in the watch UI as a generic "network error";
the log shows `No rules matched for ... default action is BLOCK`.

## App-side runtime

Two separate operations share the same `.zab`:

1. **Install the watch app** through the normal Gadgetbridge file install
   flow. `device.zip` is installed on the watch.
2. **Import the phone-side JavaScript** from
   **Device settings → Developer → App-side runtime → Select .zab**.

`Select .zab` in the runtime only extracts and stores `app-side.js`. It does
not install the watch app.

To test:

1. Install the watch app first.
2. Import the `.zab` into the app-side runtime.
3. Enable exactly one bundle.
4. Keep the runtime screen open.
5. Open the watch app and trigger a request.

The runtime can hold multiple imported bundles but only one is enabled at a
time. Closing the activity unloads the WebView and requests fail with
`APP_SIDE_RUNTIME_UNAVAILABLE`.

### Tested bundles

| App | Status | Notes |
| --- | --- | --- |
| Crypto Screener (`1134344`) | works | Binance Futures `list` and `coin`; uses `items`; allow Binance hosts. |
| Crypto Tracker (`1107755`) | works | Public prices JSON; uses `{ result: ... }`; allow `crypto-tracker.idct.tech`. |
| PicAlbum (`1110377`) | works | Exercises file/image side-service helpers. |
| Quick Weather (`1136213`) | expected to work | Public `wttr.in`; allow `wttr.in`. |
| YaMa Remote (`1123097`) | needs hardware | Requires a reachable Yamaha YXC receiver. |
| Remote Camera (`1136924`) | needs helper | Requires a local camera server. |
| Wrist/LED/Stream/PV/PowerWall | needs hardware/account | Not suitable for a plain phone-only test. |

See `docs/zepp-os-app-side-runtime.md` in the app-side branch for the detailed
runtime notes.

## Bluetooth terminal

Open:

```text
Device settings → Developer → Bluetooth terminal (Zepp OS)
```

The console accepts one directive per line:

```text
endpoint=0025
encrypted=false
delay=500
interpret=grsp
grsp_desc
```

Other useful directives:

```text
send=00 00
text=hm:fs+list=/mnt/data
text=hm:fs+getfile=/mnt/data/health_biocharge_mins_data
wait=5000
```

Notes:

- `send` sends raw bytes.
- `text` sends a Zepp OS text command; `hm:fs+list=...` and
  `hm:fs+getfile=...` are read-only file helpers.
- `wait` pauses between steps.
- Load a preset for GRSP, sensor, or file examples.
- Use **Share log** to export the console output.

## Sensor streaming

Open:

```text
Device settings → Developer → Sensor streaming
```

Select the sensors and ODR, start the stream, and export the captured samples
as CSV. This is log-only and is not a health metric.

## Current limitations

- The app-side WebView runtime needs its activity to remain alive.
- `settingsStorage` listeners are inert stubs.
- Sensor streaming and the command console are experimental.
- Some apps need accounts, cloud services, a LAN device, or a helper server;
  they cannot be validated with the phone alone.
- Closing the runtime, changing the enabled bundle, or installing a new APK
  can unload the active app-side.

## Last known test state

- Crypto Screener: list and coin views working.
- Crypto Tracker: prices working after adding the firewall rule.
- PicAlbum: side-service app-side path working.
- Bluetooth terminal: raw, GRSP, and read-only file commands working.
- App-side runtime: `.zab` import and registry working; one enabled bundle at
  a time.
