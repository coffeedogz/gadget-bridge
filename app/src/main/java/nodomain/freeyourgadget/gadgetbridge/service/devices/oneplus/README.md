# OnePlus Watch (2021, W301GB)

Experimental Gadgetbridge driver for the original **OnePlus Watch** (2021, model W301GB). It advertises as
`OnePlus Watch XXXX` (the last 4 hex digits of its Bluetooth address), which is what pairing recognises; once
connected, the driver renames the device after the model from the device info, `OnePlus Watch W301`. It is not
the Wear OS "OnePlus Watch 2".

- Driver sources: `devices/oneplus/` (coordinator, activity sample provider, sleep sessions) and
  `service/devices/oneplus/` (protocol, device support, this file)
- Tests: `OnePlusProtocolTest` (real captured frames, including a GPS assist request), `OnePlusWorkoutTest`, `OnePlusMusicTest`, `OnePlusNavigationTest`,
  `OnePlusFileUploadTest`, `OnePlusWatchfaceTest`, `OnePlusWatchfaceCatalogTest`, `OnePlusWatchfacePackageTest`,
  `OnePlusPhotoFaceTest`, and the advertised-name case (`OnePlus Watch 0A22`) in `BluetoothNameTest`
- The protocol was reverse engineered; the facts needed to maintain the driver are summarised in *Protocol* below.

## Features

Connection and setup
- **Pairing**: normal Bluetooth bond (numeric comparison); no key or account needed. Gadgetbridge registers the watch
  with Android's companion device manager using the **watch profile** (`COMPANION_DEVICE_WATCH`) and then requests
  notification access through it. With that registration Android connects the headset link
  (HFP) by itself, which calls and find phone need. A watch paired before this needs a fresh pairing.
- **Connection**: Bluetooth Classic RFCOMM (SDP UUID `db764ac8-4b08-7f25-aafe-59d03c27bae3`), auto-reconnect. A second
  link, the **data channel** (`…bae4`), is opened 1 s later; files go only over it
  (`OnePlusDataChannel`, `OnePlusFileTransfer`).
- **First-time setup**: answers the watch's "waiting for setup" signal (`11.12`), so the pairing screen disappears.
- **Time and timezone**, **battery** (level; "low" at 15% or less), **device info** (firmware, hardware).
- **Find my phone**: the watch's find-phone screen sends an empty `1.15` about once a second; the first starts
  Gadgetbridge's find-phone ring, which stops 3.5 s after the messages stop.

Notifications and calls
- **Notifications** with title, text and app name; removed when dismissed on the phone; **quick reply** and
  **dismiss** from the watch.
- **Phone calls**: the caller is shown on the watch when the phone rings; answer, reject, mute and placing a call from
  the watch work (tested on the watch). All of it goes over the headset link (HFP), not through the driver. The driver
  also sends the call state (`6.1`) and SIM list (`6.6`); `6.2` from the watch is only logged.

Health data (stored in Gadgetbridge's database)
- **Heart rate** history (about one reading per minute in Continuous mode) and a **monitoring mode** setting:
  Off / Smart / Continuous, which sets the watch's automatic measurement and the polling interval (none / 10 min / 1 min).
- **SpO2** history (unreliable and empty readings dropped).
- **Sleep** as light, deep and awake stages per minute, grouped into sleep sessions.
- **Steps, distance and calories** per minute, in their own table (`OnePlusActivitySample`, database schema 165); the
  sample provider merges them with heart rate and sleep stages. Calories come from the watch (kcal per active minute).
- **Resting heart rate** (`5.17/5.18`, a few readings a day, own table `OnePlusHeartRateRestingSample`; only
  each day's lowest reading is kept, as OHealth takes the lowest as the resting rate) and **stress** (`5.34/5.35`, about one reading every 10 minutes, levels 1-100, stored as
  generic stress samples). Implemented from captured replies, not yet checked in Gadgetbridge's charts.
- All six are fetched the same way: the first sync asks for 14 days (heart rate: 24 hours); later syncs start one day
  before the last one (heart rate: 15 minutes before the newest reading received), never more than 14 days back. The
  sync point moves only when storing worked. Packets are asked for 60 at a time (heart rate: all at once); the next 60
  follow once a batch is stored, and the sync point moves after the last batch. For heart rate it is the newest reading, not the time of the sync: the
  watch hands readings over 4-5 minutes late, and while asleep it holds them back for hours (all night, handed over on
  waking), so a sync that finds nothing must not move past them.
- Synced on connect, on a manual sync (pull to refresh), on phone unlock when Gadgetbridge's "Auto fetch activity
  data" is on, and when the watch announces new sport data (`4.39`). The watch does not announce new health data, and
  there is no timer-based polling apart from the heart-rate monitoring mode.

Workouts
- Imported on connect, on a manual sync and when the watch announces new sport data (`4.39`), from the end of the last
  stored workout (first sync: everything since 2020).
- Summary (type, start and end, active time, distance, calories, steps, climb, heart rate, pace, speed, cadence), a
  **GPX route** per outdoor workout (`oneplus_workouts/` in the export directory) and the workout's heart-rate series.
  The raw record is kept as the workout's raw details.
- A record that cannot be fetched, read or stored stays unsynced: later records are imported, but the sync point stays
  before it, so the next sync asks for it again. The next page starts after the newest record read; if no record of
  a page can be read, the sync stops there instead of asking for the same page again.
- Raising `WORKOUT_PARSER_VERSION` re-imports everything (records with the same start time are replaced).

Weather and altitude
- Answers the watch's city list (`9.1`), weather (`9.2`: current, 24 hourly, 7 daily) and location (`9.5`) requests
  from Gadgetbridge's weather data, and pushes new weather. Air pressure requests (`4.14`) are answered with the
  sea-level pressure from the weather data. Without weather data, `9.1`, `9.2` and `4.14` are not answered and `9.5`
  is answered with "no location".
- **GPS assist**: the watch's GNSS chip is an Airoha AG3335. It asks (`25.5`, after connecting and then about
  hourly) for one kind of Airoha EPO file at a time: GPS+GLONASS (combo 9), BeiDou (2), Galileo (4). If the folder
  chosen in device settings → GPS assist holds a matching `EPO_GR_*.DAT`, `EPO_BDS_*.DAT` or `EPO_GAL_*.DAT`, or a zip
  holding one (the Zepp OS EPO zip, e.g. from the AGPS Helper app; Zepp watches use Airoha chips too), the newest is
  sent: the file list (`25.6`), then the file over file transfer (uri `agps-uri-<4|5|6>`, service id 25), then an
  empty `25.7` ("all sent", as the old OnePlus Health app does; without it the watch asks again a few minutes later).
  Otherwise the answer is "no files" and the watch falls back to a normal GPS fix. The watch confirms each file with
  `25.8 {1 {1 name, 2 status}}` (status 1 seen for all three).
  With "Download automatically" on, a missing file or one more than a day old (plain `EPO_*.DAT` files only; zips do not count) is first downloaded into the folder
  through Gadgetbridge's Internet Helper (off by default), from MediaTek's public server (no account, updated daily)
  or a custom address serving the three files under their folder names. Data that does not look like an EPO file is
  not saved, a failed download is retried after an hour at the earliest, and after 30 s the watch gets the existing
  file.
  Zepp's EPO zip (fetched with a Zepp account) holds MediaTek's public files: `EPO_BDS_3.DAT` and `EPO_GAL_7.DAT`
  byte-identical, `EPO_GR_3.DAT` = MediaTek's `EPO_GR_3_1.DAT` + `EPO_GR_3_2.DAT` (6 days; compared on 2026-12-10).
  The MediaTek download joins the two parts the same way, so it gives Zepp's files without an account. Zepp sends
  them to its own Airoha-based watches; this watch accepts them, but whether they shorten its time to a GPS fix is not
  established yet (1:25 to 6:57 to the first GPS point over six workouts, with and without files).

Media and navigation
- **Music**: now-playing info (`8.3`, `8.9`, `8.6`) and play/pause, previous, next and volume from the watch
  (`8.1`, `8.5`, `8.17`), tested on the watch. The device setting "Media apps" limits both to chosen apps:
  the driver then follows those apps' media sessions itself and sends the watch's buttons straight to them; with none
  chosen, or without notification access (needed to read the sessions), Gadgetbridge's usual choice (the app that
  played last) applies.
- **Turn-by-turn navigation** from Gadgetbridge's navigation sources (Google Maps, OsmAnd, CoMaps): a
  `2.112` card with distance, instruction and one of the watch's built-in arrows. Ends 30 s after the Maps
  notification disappears. Current Google Maps on Android 16 posts a "live update" notification that Gadgetbridge
  does not parse yet (offered separately), so navigation from it does not reach any device.

Watch faces
- **List, switch and remove** in the app manager's watch-face tab. The built-in photo face gets one entry per layout.
- **Install** (device settings → Watch faces): the faces of the watch's edition and firmware (`OnePlusWatchfaceTable`).
  Gadgetbridge builds the package itself (config plus placeholder previews; the watch draws the face from its firmware).
- **Photo face pictures** (device settings → Photo watch face): add pictures (at most 10) or remove all. Each picture
  is cropped and scaled to 454x454 and sent as raw RGB565 over file transfer (`WF://custom`).

## Known limitations
- Sleep stage code 4 is taken as awake (seen once); REM (3) has never been seen and is not mapped.
- The timezone is sent in half-minutes (UTC+2 = 240), copied from one captured example.
- Charging state is handled but has never been observed.
- Spot measurements taken on the watch (heart rate, SpO2) do not appear in the history.
- The setup handshake is answered once per connection, whenever the watch says it is waiting; the wrist side is fixed.

## Protocol

Transport: Bluetooth Classic RFCOMM, plain protobuf, no app-level authentication (a normal Bluetooth bond is enough).

Frame: `AA | len (varint) | 00 00 | service | command | protobuf body | CRC16 (LE)`; `len` counts service..CRC; the CRC
is CRC-16/XMODEM over all preceding bytes including `AA`. Timestamps are Unix seconds.

| Service | Meaning | Commands used |
|---|---|---|
| 1 | device | `1` hello, `5` time and timezone, `7` device info, `8` battery, `15` find phone, `26` bind request |
| 2 | notifications | `1` post, `3` remove, `4` dismissed on watch, `7` quick reply, `112` navigation card |
| 3 | file transfer (data channel) | `4` offer, `2` chunk, `3` complete, `5` cancel; replies are the command + 128 |
| 4 | workouts | `1` workout list, `2` request a record, `14` air-pressure request, `39` new sport data |
| 5 | fitness | `4` automatic HR measurement; history queries `11/12` heart rate, `13/14` sleep, `9/10` activity, `23/24` SpO2, `17/18` resting heart rate, `34/35` stress |
| 6 | calls | `1` call state, `6` SIM list (phone → watch); `2` from the watch, logged only |
| 8 | media | `1`, `5`, `17` controls from the watch; `3`, `6`, `9` now-playing info to the watch |
| 9 | weather | `1` city list, `2` weather of a city, `5` location |
| 11 | first-time setup | the watch repeats an empty `12` while it waits |
| 13 | watch faces | `1` device info, `2`/`3` face list, `4` set current / add / delete / change style, `5` photo album, `15`/`16` space check, `17` install result |
| 25 | GPS assist | `5` request, `6` file list, `7` all files sent, `8` result per file from the watch (logged) |

History (service 5): the query `{1 from, 2 to}` is answered with `{1 packet count, 2 start}`; each packet is then asked
for with `{1 index, 2 start}` on the next command. The watch only answers packets that hold data.
Activity items (`5.10`): `{1 minute offset, 2 calories (kcal), 3 distance (m), 5 sport type, 7 steps}`.
Sleep (`5.14`): one stage byte per minute (1 light, 2 deep, 4 awake).

Workout records: `4.1 {1 start, 2 end}` returns file names (`{3 repeated name, 4 more data, 5 format byte per file}`);
`4.2 {1 name}` makes the watch send the record over file transfer. This watch sends format 0 only: one JSON file with
the summary fields and the series inline (`detailData` every 3 s, `gpsData`).

Watch faces (service 13): every message is a `WatchFaceMessage {1 header, 3 body}`; the header carries a random anchor,
the command, an ack flag and protocol version 1, and each message is acked with the same anchor. Packages are "oppo"
containers (`OnePlusWatchfacePackage`); uploads use file transfer with uri `WF://wf/add` and service id 13.

## Building and testing
JDK 21, then `./gradlew :app:testMainlineDebugUnitTest --tests '*OnePlus*'` and `:app:assembleMainlineDebug`.
Driver messages appear in logcat (`adb logcat | grep oneplus`); every received message is logged at debug level.
