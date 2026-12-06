# Zepp OS app-side runtime (experimental)

This branch adds an opt-in WebView runtime that can execute the `app-side.js`
bundle from a Zepp OS `.zab` package while Gadgetbridge answers the watch
side-service requests.

The runtime is intentionally experimental. It is not a replacement for the
official Zepp phone app and it does not implement every proprietary Zepp
service.

## Two different `.zab` operations

A `.zab` is used in two independent places:

1. **Install the watch app**: use the normal Gadgetbridge file install flow.
   `ZeppOsFwHelper` reads `manifest.json`, selects a compatible `.zpk` and
   installs its `device.zip` on the watch.
2. **Run the phone-side JavaScript**: open
   **Device settings → Developer → App-side runtime**, select the same `.zab`
   and enable the imported app.

`Select .zab` in the app-side runtime **does not install the watch app**. It
only extracts `app-side.js` and stores it in Gadgetbridge's private storage.
Install the watch app first if you want to drive requests from the watch UI.

## Basic usage

1. Install the watch app with the normal Gadgetbridge install flow.
2. Open **Device settings → Developer → App-side runtime**.
3. Select the `.zab` file.
4. Enable exactly one app-side entry.
5. Keep the runtime screen open while testing. Closing the activity unloads
   the WebView and the watch receives `APP_SIDE_RUNTIME_UNAVAILABLE`.
6. Open the watch app and trigger a request.

The registry can hold several imported app-side bundles, but only one is
enabled at a time.

## Internet access

`fetch` goes through the Gadgetbridge Internet Helper, not directly through
the WebView. The watch-app firewall is deny-by-default.

For every host used by an app-side bundle, add an `ALLOW` rule in the
Internet Helper firewall. Examples:

```text
fapi.binance.com             ALLOW
api.binance.com              ALLOW
crypto-tracker.idct.tech     ALLOW
wttr.in                      ALLOW
```

Without the rule the request fails before it reaches the network and the
app-side usually reports a generic network error.

Rule matching is by exact URI host. Private LAN hosts such as
`192.168.1.50` also need an explicit rule.

## Response shape

The runtime returns the value passed to the app-side `onRequest` callback.
The native host wraps it once in the JSON-RPC `result` field.

Both conventions are supported:

```json
// App-side returns items
{ "items": [ ... ] }
```

```json
// App-side returns result
{ "result": { ... } }
```

The compatibility copy of `result` is only added when the app-side result does
not already contain a `result` key. This prevents the watch from receiving
`result.result.result`.

## Tested app-side bundles

| App | App ID | Result | Notes |
| --- | --- | --- | --- |
| Crypto Screener | 1134344 | works | Public Binance Futures API; `list` and `coin`; needs Binance firewall rules; response uses `items`. |
| Crypto Tracker | 1107755 | works | Public `crypto-tracker.idct.tech` JSON; tests settings and `{ result: ... }`; needs firewall rule. |
| PicAlbum | 1110377 | works | Exercises file/image side-service helpers. |
| Quick Weather | 1136213 | expected to work | Public `wttr.in`; needs firewall rule and a city setting. |
| YaMa Remote | 1123097 | requires hardware | Talks to a Yamaha receiver over the local network. It cannot work without a reachable YXC device. |
| Remote Camera | 1136924 | not suitable without helper | Requires a local camera server. |
| Wrist/LED/Stream/PV/PowerWall | various | not suitable without hardware/account | These apps need external hardware or a service account. |

The side-service implementation is generic: no adapter is keyed by app ID.
App-specific behaviour comes from the app-side bundle itself.

## Shims and known limitations

- The WebView shims implement the common ZML app-side surface:
  `settingsStorage`, `fetch`, `call`, `sendFile`, downloads and image
  conversion.
- `settingsStorage` listeners are currently inert stubs.
- The runtime relies on `ZeppOsAppSideRuntimeActivity` staying alive.
- A foreground service is the next step for background operation.
- Some official cloud, voice, sensor and account APIs are outside the scope of
  this runtime.
