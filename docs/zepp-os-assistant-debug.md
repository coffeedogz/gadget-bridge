# Zepp OS assistant debug notes

Status: documentation only. This is not an Alexa integration and not a
complete Zepp Flow implementation.

## Scope

Gadgetbridge already has an experimental Zepp OS assistant service behind the
**Developer → Zepp OS experimental → Assistant service** toggle.

The service listens on the native assistant endpoints:

```text
0x0011  Alexa-style assistant
0x004a  Zepp Flow
```

It can receive the watch voice stream, decode Opus locally, or forward the
stream to an external Android voice-service app. It also has a temporary text
reply interface used by the debug settings.

It does **not** implement:

- Amazon Alexa AVS,
- the Zepp Flow AIGC/ASR cloud,
- the complete native `0x004a` application protocol,
- voice/TTS replies from the external voice service.

The experimental setting summary is accurate: it is not yet functional.

## Using the debug terminal

The Bluetooth terminal can be used to inspect the assistant transport without
adding a new test app.

1. Enable **Developer → Zepp OS experimental → Assistant service**.
2. Open **Developer → Bluetooth terminal (Zepp OS)**.
3. Keep Gadgetbridge logging enabled.
4. Trigger the assistant on the watch.
5. Read the decoded extension messages and the assistant logs.

Useful terminal directives:

```text
endpoint=004a
encrypted=false
text=hm:fs+list=/mnt/data
send=00
wait=1000
```

Do not send arbitrary writes to the assistant endpoint while diagnosing. The
endpoint is bidirectional and a malformed command can leave the watch waiting
for a reply. Read-only file commands and log capture are enough for the first
pass.

## Inspecting the app-side JavaScript

The `.zab` package contains an `app-side.zip`. Its `app-side.js` is plain text
and can be inspected locally:

```bash
unzip -l app.zab
unzip app.zab '*.zpk'
unzip -l app-side.zip
unzip app-side.zip app-side.js
```

Look for:

```text
AppSideService
onRequest
onCall
getApp
messaging
dataSource
settingsStorage
```

Do not copy proprietary app code into a pull request. Use the inspection only
to identify which public Gadgetbridge APIs are missing or which request shape
is expected. Device-side `app.bin` files are packaged bytecode; do not include
decompiled bytecode or proprietary source in upstream contributions.

Zepp Flow's package does not expose the AIGC request path through a simple
`onRequest` handler. The app-side entry point is primarily configuration/data
source synchronization. That means the experimental WebView app-side runtime
is not enough to answer Flow requests, and Gadgetbridge cannot use the app-side
bundle as a cloud AIGC implementation.

## Observed Flow session

A debug session on the watch assistant endpoint `0x004a` showed:

- a `START` message with `app_name=flow`, assistant version `5`, and an
  audio buffer size,
- Opus voice frames that the current service can decode and play locally,
- control messages that the current service does not handle,
- the normal `END` message.

The unknown control messages are the important part. The current service logs
them as:

```text
Unexpected assistant byte 0x17
Unexpected assistant byte 0x18
Unexpected assistant byte 0x0c
Unexpected assistant byte 0x0e
```

Those messages are part of the Flow context/capability layer, not the raw voice
transport. They need capturing and protocol work before Flow can be expected to
move past its waiting state.

## Current transport behavior

When no external voice-service component is configured:

1. The watch sends `START`.
2. Gadgetbridge sends `START_ACK`.
3. The watch streams Opus frames.
4. Gadgetbridge decodes and plays the frames locally.
5. The watch sends `END`.

That is useful for capture, but it is not speech recognition and does not
produce an assistant answer.

When a component is configured through:

```text
voice_service_package
voice_service_class
```

Gadgetbridge binds to an Android service with the `VOICE_COMMAND` contract and
forwards Opus frames. The service may return text through the reply Messenger.
There is no audio/TTS reply path yet.

## Development directions

Short term, useful and reviewable work:

- log unknown assistant command bytes and payload lengths at debug level,
- add tests for the start/ack/end and voice-frame parsing paths,
- document the external voice-service contract,
- make the experimental assistant screen state clearly that it is transport
  only.

Longer term, separate work:

- implement structured Flow/AIGC messages and context/capability handling,
- add TTS/audio replies,
- implement or integrate an Alexa AVS client if Alexa is the actual goal.

Do not present the current code as an Alexa or Zepp Flow implementation. A
debug bridge is still useful, but it should be named and documented as a
transport-level experiment.

## Related observation

Issue #7538 contains independently captured Alexa/Opus packet observations for
a different watch. This document does not copy those packets or claim that the
same framing applies to every device.
