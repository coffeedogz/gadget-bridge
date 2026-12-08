# Zepp OS side service transport

This document describes the generic side-service transport used by Zepp OS
app-side bundles and the parts implemented by Gadgetbridge. It is an
interoperability reference, not an official Zepp OS specification.

## Scope and status

- Service endpoint: **`0x00a0`**.
- Transport: chunked Zepp OS frames carrying a ZML-style header and JSON-RPC.
- Status: the handshake and message transport are exercised by the side-service
  host in Gadgetbridge. App-specific method support depends on the app bundle
  and the host allow-list.
- Tested device family: Amazfit Active 2 (Round) with Zepp OS 5. Other watches
  may use different ports or app IDs.
- Clean-room note: this document is based on public Zepp OS/ZML material and
  direct observation of a personally owned device. No proprietary source code,
  leaked keys or private identifiers are included.
- AI disclosure: drafted with AI assistance from the author's protocol notes and
  reviewed by the human author.

## Why the side service exists

A watch app may contain an `app-side.js` bundle. The watch cannot run that
bundle locally, so it asks the phone to execute it. The phone then receives
JSON-RPC requests from the app-side runtime and can provide:

- network `fetch`/`download` through Internet Helper;
- file transfer to and from the watch;
- image conversion and image pipelines;
- settings storage;
- app-specific methods when a generic transport is not enough.

The transport is generic; app-specific behaviour belongs to the app-side
bundle. Do not hard-code one app's semantics into the transport layer.

## Session lifecycle

```text
watch -> phone: TYPE_OPEN (1)
phone -> watch: TYPE_OPEN ack, with a non-zero host port
watch -> phone: TYPE_MESSAGE (4), JSON-RPC request
phone -> watch: TYPE_MESSAGE (4), JSON-RPC response
...
watch -> phone: TYPE_CLOSE (2)
```

The observed phone port is `1004`. The watch sends its own port in the open
frame; the phone must remember the negotiated port per `appId`.

## Outer frame

All fields are little-endian unless stated otherwise.

```text
offset  size  field
0       1     command = 0x01
1       1     version (observed 0x01)
2       2     type (1=open, 2=close, 4=message)
4       2     port1 (watch port)
6       2     port2 (phone port, 0 on the initial open)
8       4     appId
12      4     extra
16      ...   body
```

- The first byte must be `0x01`.
- The body length is limited by the Binder transaction budget; the host uses
  bounded buffers.
- The body of a message frame is the 66-byte inner header plus JSON.

## Inner JSON message header

A `TYPE_MESSAGE` body begins with a 66-byte header:

```text
offset  size  field
0       4     traceId
4       4     parentId
8       4     spanId
12      4     seqId
16      4     totalLength
20      4     payloadLength
24      1     payloadType (1=request, 2=response, 3=call)
25      1     opCode
26      28    seven reserved uint32 values
54      1     contentType (2=JSON)
55      1     dataType
56      2     reserved
58      4     reserved
62      4     reserved
66      ...   payload (UTF-8 JSON)
```

For a request, `payloadType=1`, `contentType=2`, and the payload is a
JSON-RPC object. Responses reuse the same `traceId`/`spanId`/`seqId` values
where the transport requires correlation.

## JSON-RPC envelope

Requests use the `hmrpcv1` protocol name:

```json
{
  "jsonrpc": "hmrpcv1",
  "method": "ping",
  "params": {"text": "hello-from-watch"}
}
```

Responses are:

```json
{
  "jsonrpc": "hmrpcv1",
  "result": {"ok": true, "echo": "hello-from-watch"}
}
```

Errors should use the normal JSON-RPC error object where the app expects it.
Some app bundles expect a wrapped `result` with `ok:false`; the host must respect
the app bundle's protocol rather than assume one error shape.

## Methods used by the host

The generic host supports:

| Method | Purpose |
|---|---|
| `ping` | Transport/latency check |
| `echo` | Return the supplied text and byte length |
| `settings.write` | Store a key/value scoped to the app |
| `settings.read` | Read one key or all settings for the app |
| `fetch` | HTTP request through Internet Helper |
| `download` | Download bytes through Internet Helper |
| `file.out` | Enqueue a file for transfer to the watch |
| `file.in.status` | Query the last inbound file status |
| `image.convert` | Convert an image for watch display |
| `image.pipeline` | Apply a bounded image pipeline |
| `http.request` | App-side HTTP proxy for compatible bundles |

Additional methods are app-specific. They must be explicitly allow-listed; do
not expose arbitrary filesystem or network access to the watch.

## Network and firewall

The watch is not given direct network access. Requests must go through
Gadgetbridge's Internet Helper integration and the firewall:

- Deny by default.
- Allow exact hosts required by the app.
- Do not allow arbitrary user-supplied hosts.
- Do not forward authentication tokens into logs.
- Apply request size, response size and time limits.

The side-service host itself should not contain per-app adapters unless the
transport cannot express the operation. App-specific logic belongs in the
app-side bundle.

## Test matrix

Observed/tested bundles include:

| App | What it exercises |
|---|---|
| Crypto Screener | Public price list/coin requests |
| Crypto Tracker | Public JSON prices |
| PicAlbum | File/image side-service helpers |
| Quick Weather | Public weather responses, when the host is allowed |

These are compatibility tests, not a guarantee for every firmware or bundle.

## Security notes

- Never log full request bodies if they may contain tokens, cookies or private
  data.
- Never allow the watch to fetch arbitrary URLs without a firewall rule.
- Bound every file, image and JSON operation.
- Treat `appId` as a namespace, not as an authentication mechanism.
- Do not include real hostnames, credentials or device identifiers in examples.

## Open questions

- Exact port negotiation on devices other than the tested watch.
- Full error-shape compatibility for every app bundle.
- Bounded image pipeline limits on low-memory devices.
- Which side-service methods should be part of the generic host and which should
  remain app-specific.
