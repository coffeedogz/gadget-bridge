# Zepp OS weather location handling

This note documents the weather-location messages observed between Gadgetbridge
and a Zepp OS watch, and the location management feature that uses them. It is
an interoperability note, not an official Zepp OS specification.

## Scope and status

- Weather service endpoint: **`0x000e`**.
- Main test device: Amazfit Active 2 (Round), Zepp OS 5.
- Status: location setup and watch weather updates are implemented in the
  weather location management work. Exact provider behaviour depends on the
  weather provider configured in Gadgetbridge.
- Clean-room note: based on public observations and testing on a personally
  owned device. No proprietary source or private identifiers are included.
- AI disclosure: drafted with AI assistance from the author's notes and reviewed
  by the human author.

## Model

Weather is not pushed as a single "weather JSON" packet. The watch keeps a
location context and then requests weather data over HTTP. Gadgetbridge's job
is to:

1. Provide a valid weather location to the watch.
2. Serve the watch's HTTP weather request from the configured provider.
3. Refresh that location when the user asks or when a new provider update
   arrives.

The location context therefore matters even when the actual weather data comes
from an HTTP response.

## Location key

The watch uses a key built from coordinates and an opaque update timestamp:

```text
<latitude>,<longitude>,xiaomi_accu:<timestamp>
```

Example shape (not a real location):

```text
12.3456,-78.9012,xiaomi_accu:1700000000
```

- Coordinates are formatted with four decimal places.
- The suffix is part of the key; do not parse it as a float.
- If the provider does not supply coordinates, use the configured fallback
  location so the watch receives a valid key.
- Never log real coordinates or location names; they are personal data.

## Set current location (`0x07`)

Observed payload:

```text
0x07 | location key (UTF-8) | 0x00 | location name (UTF-8) | 0x00 | 0x01
```

- Sent first when the location changes.
- The trailing `0x01` is part of the observed message; preserve it.
- The location key and name are NUL-terminated UTF-8.

## Set default location (`0x09`)

Observed payload:

```text
0x09 | 0x04 | 0x00 0x00 0x00 | location key (UTF-8) | 0x00 | name (UTF-8) | 0x00
```

- `0x04` selects the default-location operation on the tested firmware.
- The three zero bytes are reserved in the observed packet.
- The watch replies with `0x0a`.

## Default-location acknowledgement (`0x0a`)

```text
0x0a | status
```

`status` is the watch's result code. Log it but do not treat it as weather data.

## Send sequence

A working sequence observed with the official app is:

```text
phone: 0x07 current location
phone: 0x09 default location
watch: 0x0a acknowledgement
watch: HTTP weather request for the selected location
phone: HTTP weather response
```

The current location and default location are separate messages. Sending only
the default-location command may be acknowledged but may not refresh the weather
on all firmware versions.

## Location management UI

The feature exposes:

- list saved locations;
- add a location;
- delete a location;
- select the active/default location;
- refresh the current location;
- refresh all locations;
- a debug weather screen for adding a test weather entry.

The current location is passed to the watch; the watch still decides when to
perform its HTTP request. A refresh is therefore not equivalent to an immediate
weather push.

## Known limitations

- Multiple-location support depends on the watch firmware and app version.
- Some weather providers do not populate coordinates in every update; use the
  configured fallback.
- The watch's HTTP request must be answered by the configured provider; a
  missing provider leaves the watch waiting/timing out.
- The exact meaning of all `0x09` reserved bytes is not documented here.
- Do not use this document to bypass provider APIs or licenses.

## Testing

For each provider/firmware combination:

1. Configure one location and verify `0x07` and `0x09` are sent.
2. Confirm the `0x0a` acknowledgement.
3. Confirm the watch performs its HTTP request and displays weather.
4. Delete/change a location and repeat.
5. Redact coordinates and provider responses from logs before sharing.

## References

- Gadgetbridge Zepp OS weather service implementation.
- Public Zepp OS weather/HTTP observations from the author and community.
