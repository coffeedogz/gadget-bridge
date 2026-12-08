# Zepp OS Flow protocol notes

This document collects the Zepp Flow payloads and Flex actions that have been
observed and tested with Gadgetbridge on real hardware. It is a protocol
reference for interoperability work, not an official Amazfit/Zepp document.

## Scope and status

- **Device used for the main test matrix:** Amazfit Active 2 (Round), firmware
  7.26.0.3.
- **Watch app:** Zepp Flow 2.1.1 (`appId 1074698`).
- **Status:** reverse-engineered from public behaviour, packet captures and
  tests on a personally owned device. Items marked **confirmed** were observed
  working on the tested firmware. Other firmware versions may differ.
- **Clean-room note:** this document is based on public information and direct
  observation of the official app and watch. No proprietary source code,
  leaked keys or decompiled implementation is included.
- **AI disclosure:** this document was drafted with AI assistance from the
  author's protocol notes and reviewed by the human author before submission.

Do not publish authentication keys, session keys, private device identifiers or
personal data in this document or in protocol logs.

## Transport and endpoint

The Flow assistant uses the chunked Zepp OS transport. The tested Flow service
uses endpoint **`0x4a`** with encryption enabled. The exact endpoint can differ
between devices; verify it in the Zepp OS service list.

The normal reply sequence used in the tests was:

```text
watch: 0x01 start / voice data 0x05
phone: 0x03 start ack
watch: 0x0e ready
phone: 0x06 trigger / stop
phone: 0x07 transcript (optional)
phone: 0x08 rich-text reply
phone: 0x0a MP3 audio (optional)
```

`0x0e 00` and `0x0e 03` have both been observed as a ready state. `0x0c`
session-control payloads are acknowledged with `0x0d`.

## Payload types

| Type | Name | Direction | Purpose |
|---:|---|---|---|
| `0x01` | Start | watch → phone | Open a Flow session |
| `0x02` | End | watch → phone | End the session |
| `0x03` | Start ACK | phone → watch | Acknowledge the session |
| `0x04` | Notification reply | phone → watch | Reply to a notification with a uint32 notification id and UTF-8 text |
| `0x05` | Voice data | watch → phone | Opus voice frames |
| `0x06` | Triggered / stop | phone → watch | Stop listening and wait for the reply |
| `0x07` | Transcript | phone → watch | Show/update the recognised user text |
| `0x08` | Complex reply | phone → watch | Typed card (weather, reminder, rich text) |
| `0x09` | Simple reply | phone → watch | Plain text reply |
| `0x0a` | Reply voice | phone → watch | MP3 audio chunks |
| `0x0b` | Reply voice more | phone → watch | Additional voice request/continuation |
| `0x0c` | Session control | both | Session/audio control; acknowledge with `0x0d` |
| `0x0d` | Session control ACK | both | Acknowledgement for `0x0c` |
| `0x0e` | Flow ready | watch → phone | Watch is ready for a reply |
| `0x0f` | Error | phone → watch | Assistant error |
| `0x10` | Languages request | phone → watch | Request supported languages |
| `0x11` | Languages response | watch → phone | Language list |
| `0x12` | Set language | phone → watch | Change assistant language |
| `0x13` | Set language ACK | watch → phone | Language change acknowledgement |
| `0x16` | Flow command | phone → watch | Execute a Flex URI or JSON action |
| `0x17` | Flow response | watch → phone | Task/action response |
| `0x18` | Flow task | watch → phone | Task request/confirmation |
| `0x20` | Capabilities request | phone → watch | Query assistant capabilities |
| `0x21` | Capabilities response | watch → phone | Version and assistant capabilities |

Other values may be reserved or firmware-specific.

## Reply formats

### Command envelope (`0x16`)

```text
0x16 | uint32 LE length | URI (UTF-8) | 0x00
```

- `length` includes the trailing NUL.
- The URI can be a `flex://` action or a `json://` payload.
- The tested Flow endpoint is `0x4a`.
- Examples: `flex://timer/start?seconds=15`,
  `flex://stopwatch/open`, `flex://system/set?mode=dnd&value=on`.

### Simple reply (`0x09`)

```text
0x09 | UTF-8 text | 0x00
```

The official Flow UI normally uses rich-text cards (`0x08`) instead of simple
replies.

### Rich-text card (`0x08`, subtype `0x06`)

```text
0x08 | 0x06 0x00 | uint32 LE length |
title UTF-8 | 0x00 | subtitle UTF-8 | 0x00 | text UTF-8 | 0x00
```

`length` covers the three NUL-terminated strings. The tested official Flow
responses use this card. `0x08 0x01` is the weather card and `0x08 0x02` the
reminder card; their full field layouts have not been completely mapped.

### Transcript (`0x07`)

```text
0x07 | 0x01 | UTF-8 text | 0x00
```

The transcript updates the user's recognised text. In multi-turn sessions the
user's next reply is also sent as `0x07 0x01 ...`.

### Voice/MP3 audio (`0x0a`)

```text
0x0a | 0x00 | uint32 LE 8192 | 8192 bytes of MP3
...
0x0a | 0x01 | uint32 LE <final length> | padding
```

- Audio is sent in **8192-byte** MP3 chunks plus a six-byte Flow header.
- The final marker uses flag `0x01`; padding is implementation-specific.
- The tested official TTS file is **MPEG-2 Layer III, 16 kHz, 32 kbps, mono**
  (MP3 frame header `ff f3 48 c4`).
- The MP3 audio is not Opus, even though user voice input is Opus.

### Notification reply (`0x04`)

```text
0x04 | uint32 LE notification id | UTF-8 reply | 0x00
```

This is used to answer a notification/assistant action and is separate from the
Flow rich-text reply.

## Flex action catalogue

The following URIs were observed on the tested firmware. Add new entries only
when the effect has been verified on a real watch. URL-encode dynamic values.

### Timer

| URI | Effect |
|---|---|
| `flex://timer/open` | Open the timer app |
| `flex://timer/start?seconds=15` | Start a timer |
| `flex://timer/control?type=cancel` | Cancel the timer |

### Stopwatch

| URI | Effect |
|---|---|
| `flex://stopwatch/open` | Open the stopwatch |
| `flex://stopwatch/start` | Start it |
| `flex://stopwatch/control?type=pause` | Pause |
| `flex://stopwatch/control?type=resume` | Resume |
| `flex://stopwatch/control?type=stop` | Stop |
| `flex://stopwatch/control?type=reset` | Reset |

### System and device

| URI | Effect |
|---|---|
| `flex://system/set?mode=dnd&value=on` | Enable Do Not Disturb |
| `flex://system/set?mode=dnd&value=off` | Disable Do Not Disturb |
| `flex://system/set?mode=power_saving&value=on` | Enable power saving |
| `flex://system/set?mode=sleep&value=off` | Disable sleep mode |
| `flex://system/set?brightness=up` / `down` | Adjust brightness |
| `flex://system/set?volume=up` / `down` | Adjust volume |
| `flex://system/set?volume=to&value=50` | Set volume |
| `flex://system/query?type=battery` | Query battery |
| `flex://system/open?target=flashlight` | Turn flashlight on |
| `flex://system/close?target=flashlight` | Turn flashlight off |
| `flex://find_phone/open` | Ring the phone |
| `flex://setting/open?target=shutdown` | Open the shutdown confirmation |
| `flex://setting/set?language=es-MX` | Change watch language |

Sensitive actions such as shutdown must remain confirmation-gated. Do not send
SMS, phone calls or payments without an explicit user confirmation.

### Music

| URI | Effect |
|---|---|
| `flex://music/open` | Open the music app |
| `flex://music/start?target=local` | Start local music |
| `flex://music/start?target=phone` | Start phone music |
| `flex://music/control?type=play&target=local` | Play/pause local |
| `flex://music/control?type=pause&target=local` | Pause local |
| `flex://music/control?type=next&target=local` | Next local |
| `flex://music/control?type=previous&target=local` | Previous local |
| `flex://music/control?type=play&target=phone` | Play/pause phone |

Validate the `target` and `type` values against the device firmware; the local
and phone targets are not interchangeable.

### Workout

| URI | Effect |
|---|---|
| `flex://workout/start?target=walking` | Start walking |
| `flex://workout/start?target=strength_training` | Start strength training |
| `flex://workout/control?type=pause` | Pause |
| `flex://workout/control?type=resume` | Resume |
| `flex://workout/control?type=finish` | Finish |

### Alarms

| URI | Effect |
|---|---|
| `flex://alarm/open` | Open alarms |
| `flex://Alerts/SetAlert?type=ALARM&scheduledTime=13:14&repeat=single` | Create an alarm |
| `flex://Alerts/UpdateAlerts?type=ALARM&index=3&time=22:58&repeat=single&executionType=manualAction` | Update an alarm |
| `flex://Alerts/DelAlerts?type=ALARM&index=3&executionType=manualAction` | Delete an alarm |

Times are `HH:MM` in the watch's local timezone. Validate the index before
deleting or updating.

### Calendar

| URI | Effect |
|---|---|
| `flex://calendar/open?target=schedule_list` | Open the calendar |
| `flex://Calendar/AddEvent?...` | Add an event; fields include begin/end, title, description, location and repeat mode |
| `flex://Calendar/UpdateEvent?items=[...]` | Update events from a JSON array |
| `flex://Calendar/DeleteEvent?items=[{"id":"...","type":0,"position":"..."}]` | Delete an event |

Calendar payloads are JSON-heavy and require a valid event id/time. A watch-side
delete may also require a follow-up through the calendar service endpoint.

### Health and activity

| URI | Effect |
|---|---|
| `flex://activity_data/open` | Open activity data |
| `flex://activity_data/query?target=step&date=today` | Steps |
| `flex://activity_data/query?target=calorie&date=today` | Calories |
| `flex://activity_data/query?target=distance&date=today` | Distance |
| `flex://activity_data/query?target=floors&date=today` | Floors |
| `flex://activity_data/query?target=stand&date=today` | Stand time |
| `flex://activity_data/query?target=walking_time&date=today` | Walking time |
| `flex://activity_data/query?target=running_time&date=today` | Running time |
| `flex://activity_data/query?target=sitting_time&date=today` | Sitting time |
| `flex://activity_data/query?target=resting_calorie&date=today` | Resting calories |
| `flex://hr/open` / `flex://hr/query?type=max&date=today` | Heart rate app / max |
| `flex://sleep/query?type=duration&date=lastnight` | Sleep duration |
| `flex://sleep/query?type=score&date=lastnight` | Sleep score |
| `flex://readiness/query?date=today&type=score` | Readiness score |

Health queries are treated as read-only actions in the prototype. The watch may
require additional response data for some query types.

### Phone, SMS and confirmation UI

| URI | Effect |
|---|---|
| `flex://phone/start?number=<number>` | Open the phone-call confirmation |
| `flex://ZeppMessenger/SendSMS?...` | SMS task payload |
| `flex://app/onceContext?...` | Render Yes/No/Cancel buttons from context |
| `flex://app/context?Task_Response=...` | Return a task confirmation |

The buttons are rendered from `app/onceContext`, not from the `0x08` card. The
tested fields are `cardBtnYesNo`, `capsuleButton` and `options`.

## Multi-turn and confirmation

Flow supports multi-turn exchanges using `0x07` transcripts and repeated
`0x08` rich-text replies. A typical exchange is:

```text
assistant: 0x08 rich-text question
user:     0x07 transcript "Sí"
assistant: 0x08 rich-text answer + optional 0x0a audio
```

A confirmation UI can be requested with `app/onceContext`; this is separate from
the text card. Do not implement conversational confirmation by sending an
unverified `0x08` card and assuming that a later `0x07` is a confirmation. Treat
the state machine explicitly.

## Timing notes

The tested watch accepts `0x06` after speech to stop listening. Sending it too
early cuts the first word; sending it too late can hit the watch-side response
timeout. `0x0e 00`/`0x0e 03` indicates readiness.

The prototype that inspired this document keeps the watch in Listening while
local STT and an LLM produce the answer, then sends `0x06` and the reply. That
behaviour is **experimental** and is not part of the confirmed protocol; test it
on each firmware before relying on it.

## Security

- Never include `authkey.bin`, session keys, API keys or notification contents
  in public logs.
- Do not execute SMS, calls, payments, shutdown or destructive actions without
  an explicit confirmation path.
- Validate every LLM-generated action against a fixed allow-list. Never pass a
  raw LLM-generated `flex://` URI directly to the watch.
- Treat `0x04` notification replies as user-content and redact them from logs.

## Testing checklist

For each new URI or payload:

1. Record the watch model, firmware and Flow version.
2. Send the command with encryption enabled to the correct endpoint.
3. Verify the visible watch effect and the exact response/ACK.
4. Test the failure path (invalid argument, denied permission, timeout).
5. Add the URI here only after it succeeds.
6. Mark experimental items explicitly; do not promote them to confirmed without
   a second test on a clean session.

## References

- Gadgetbridge source and the Zepp OS assistant service implementation.
- Public Zepp OS/Flex observations from the author and the Gadgetbridge
  community.
- Issue tracker entries for Zepp OS assistant testing and payload captures.
