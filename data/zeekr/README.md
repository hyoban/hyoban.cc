# Zeekr statistics

Vehicle statistics captured from the owner's Zeekr app. Schemas live in
`packages/data-spec/src/vehicle.ts`.

- Git keeps only this README. The months, assisted-driving observations and captures live in the
  API's D1; `vp run data:export` writes them here.
- The redacted sources they are converted from (`sources/`) and their registry (`imports.json`)
  are only on the Mac that captured them. Each conversion reads all of them, so keep them.
- Only an import changes the statistics; nothing edits them by hand, the app included.
- What the car cost isn't here: the site reads the ledger's public bills in the car's
  categories (`apps/web/src/data/vehicle-costs.ts`).

## Public and private data

The owner explicitly chose to publish full usage statistics, including daily
records and exact charging times. Redacted sources exclude account identifiers,
phone numbers, vehicle location and nickname, avatar/image URLs, report-access
links, internal screen identifiers, and vehicle-state pages.

`sources/` contains **redacted statistical projections**, not byte-identical
original phone captures. Every retained statistical value is unchanged. Hashes and
JSON Pointers in normalized records refer to these sources. Capture metadata
marks them with `raw.redacted: true`.

Unmodified originals and reusable share links remain locally under the
Git-ignored `.private/zeekr/` directory with owner-only access. Exported workbooks,
debug dumps and former validation reports also remain in that private backup.
A fresh clone has no sources, so it can read the statistics but not import or check them.

## Layout

```text
data/zeekr/
├─ sources/                        redacted statistical source captures (local)
├─ imports.json                    source files, device ids, timezone and SHA-256 (local)
├─ captures/<sha256>.json          source references and capture times
├─ months/zeekr-007gt/YYYY-MM.json  monthly records
├─ assisted-driving/zeekr-007gt/    cumulative observations
└─ model-validation.json           check counts, differences and missing coverage (local)
```

Each month contains `report`, `days`, `charging.reported`, `charging.sessions`,
`assistedDriving` where available, and `sources`. The normalized model has no
vehicle-state snapshot or collection/period status fields; the current month is
identified by its month and capture timestamp.

References contain a capture SHA-256, JSON Pointer and collection method.
Each day and charging row has its own reference, so identical source rows remain
distinguishable. Timestamps without an offset are interpreted as `+08:00`.

Distances are integer metres, energy integer Wh and durations integer seconds.
`report` preserves displayed monthly values. A displayed 4.6 hours becomes
16,560 seconds with the same original rounding, not second-level precision.
Exact minute values in `share_data` remain in the statistical source and are
used for reconciliation. `reportedConsumption` records whether its basis is
`driving` or `driving_and_parked`; August 2025 includes static energy.
Missing data is omitted, never replaced with zero. Monthly report totals and
daily/session sums stay separate.

## Known source discrepancies

`zeekr:convert` writes the current coverage, check counts and every difference to
`model-validation.json`. Some months' daily energy sums to a few tenths of a kWh more than the
report, the trip report and charging page can disagree on charge counts, and a charging row can
appear twice. These are the app's own and are kept as they are. A day with only the legacy `ecy`
energy keeps its total without an invented split.

## Prepare, convert and verify

Capture into the private cache with the repository's zeekr-data skill. To publish
a capture's statistical projection and register its hash:

```sh
vp run zeekr:prepare .private/zeekr/captures/<capture>.json zeekr-007gt
vp run zeekr:convert
vp run zeekr:check
vp run zeekr:entries --write
```

`zeekr:entries` turns each charging session into an entry with a `charge` part under
`data/entries`: no place, a uid derived from its start time, naming the car and its source.
It adds new entries and updates the rest; the API rejects any other edit of them. A charge
whose figures didn't change keeps the capture it was first read from.

The car's app sometimes lists one session twice, with the same start, energy and time. The
months keep both rows as captured; `zeekr:entries` makes one entry naming both. Two rows
with the same start and different figures stop it.

Run `vp run data:export` before preparing, and afterwards send the new and changed entries
and statistics with `vp run data:push <the files>`.

Preparation only retains known statistical fields and screen text; unexpected text
inside retained fields causes an error. Conversion and checking refuse unredacted
sources. Use unique filenames for new captures; retain older registrations.

Conversion rebuilds normalized files deterministically with atomic per-file writes.
The latest observation replaces its section as a whole. A report-only capture does
not remove older daily or charging data. Reimporting never appends duplicate rows.
Unexpected generated files are reported before writing, not silently removed.

The read-only `zeekr:check` verifies privacy rules and hashes, Zod schemas,
historical daily values against share arrays, the current month against saved
tooltips, charging totals and monthly reconciliation, and compares every record in
`data/zeekr` with a fresh conversion: after `vp run data:export`, the API's copy.

```sh
vp test scripts/lib/zeekr-data.test.mjs scripts/lib/zeekr-privacy.test.mjs
python3 -m unittest discover -s .agents/skills/zeekr-data/scripts
```
