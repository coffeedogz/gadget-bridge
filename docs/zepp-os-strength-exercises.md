# Zepp OS strength exercise and muscle mapping

This note documents the `STRENGTH_SET` activity record and how Gadgetbridge maps
its `actionType` to an exercise name and worked-muscle groups. It is an
interoperability note, not an official Zepp OS specification.

## Scope and status

- Activity details are parsed from Zepp OS activity files.
- Main test device: Amazfit Active 2 (Round), Zepp OS 5.
- Status: exercise and muscle detection is a work-in-progress feature. The
  record layout below is observed; mappings depend on the exercise catalogue
  bundled with Gadgetbridge.
- Clean-room note: based on public observations and testing on a personally
  owned device. No proprietary source or private identifiers are included.
- AI disclosure: drafted with AI assistance from the author's notes and reviewed
  by the human author.

## `STRENGTH_SET` record

The activity-details parser identifies a strength-set field with record type
`15` and a 34-byte body in the tested format.

Observed layout:

```text
offset  size  field
0       11    reserved / unknown
11      2     actionType (uint16 LE)
13      2     reserved / unknown
15      2     reps (uint16 LE)
17      1     reserved / unknown
18      2     weight (uint16 LE)
20      14    reserved / unknown
```

- `actionType` is the catalogue key.
- `reps` is the number of repetitions.
- `weight` is stored in tenths of a kilogram: `weight / 10.0` kg.
- `weight == 0xffff` means "unknown/bodyweight"; do not display `6553.5 kg`.
- The parser must remain bounds-checked; activity files are untrusted input.

## Exercise catalogue

The mapping lives in:

```text
app/src/main/assets/workouts/exercises/zeppos.json
```

Each exercise contains fields such as:

```json
{
  "id": "90_degree_crunch",
  "name": "90-Degree Crunch",
  "lists": ["strength"],
  "filters": {"muscle": ["abs"]},
  "actionType": 1028,
  "actionName": "90-Degree Crunch",
  "mainPositions": [1, 2],
  "subPositions": []
}
```

Relevant fields:

| Field | Meaning |
|---|---|
| `actionType` | Numeric key read from the activity record |
| `name` / `actionName` | Display name |
| `lists` | Activity categories this exercise belongs to |
| `filters.muscle` | Muscle-group ids used for the body figure |
| `mainPositions` / `subPositions` | Optional display positions |

The catalogue is the source of truth. Do not add a second hard-coded
`actionType` table in the parser.

## Muscle groups

The catalogue uses stable ids such as:

```text
abs, front_delts, chest, obliques, biceps, forearms, quads, calves,
lats, triceps, glutes, hamstrings, shins, hip_flexors, upper_back,
lower_back, rear_delts, neck, inner_thighs, outer_hips, lower_abs, others
```

The workout overview highlights these groups in the body figure. An unknown
`actionType` must not crash the screen or invent a muscle group; show an
unknown/other state and log the raw value.

## Workout UI

The feature adds:

- exercise name per strength set;
- repetitions and weight in the sets table;
- a body figure on the Overview tab highlighting worked muscles;
- graceful handling of unknown action types.

This is presentation of recorded data, not a health or medical assessment.

## Known limitations

- The 11-byte and 14-byte reserved regions may change on other firmware.
- `actionType` values are catalogue-specific; missing exercises must be handled
  without a hard failure.
- `0xffff` weight is unknown, not zero.
- Muscle highlighting is a guide based on the catalogue, not a measurement of
  muscle activation.
- The feature is work-in-progress; validate against multiple watches and
  strength workouts before treating it as stable.

## Testing

1. Record a short strength workout with at least two exercises.
2. Export the activity and parse it with debug logging enabled.
3. Confirm `actionType`, reps and weight.
4. Confirm the exercise name and muscle list in the UI.
5. Test an unknown `actionType` and a `0xffff` weight.
6. Redact personal workout data from public logs.

## References

- Gadgetbridge Zepp OS activity-details parser.
- Bundled Zepp OS exercise catalogue.
- Public Zepp OS activity-format observations from the author and community.
