# Here for Apple platforms

Here in SwiftUI: a native Mac app and a first, read-only iPhone app; iPad later.

- **The Mac app** tries what MapKit can do with the API's real records. It is one
  full-window map used like Apple's Maps (a floating panel with search and the chosen place's
  or trip's card), in Apple's own macOS design (system colours, SF Pro, SF Symbols, Liquid
  Glass), as drawn by the page canvas's Mac boards (M00, M09, M10) and the design system's
  Mac cards. It only reads, and holds nothing else.
- **The iPhone app** (`ios/`) follows the Android app's design system (tokens, icons, the
  timeline as a conversation) and its data contract: `GET /v2/rows` into a copy of D1's
  tables. Bars, sheets and Liquid Glass are the system's. It only reads for now.

The Compose Desktop Mac app in `apps/android` stays as it is beside this one.

## The package

| Target    | What it is                                                                                                                                                         |
| --------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `HereKit` | what every Apple app shares: the generated tokens, icons and tables, and the records (below)                                                                       |
| `HereMac` | the Mac app: the map (M09) on MapKit, its floating panel (search, recents), the place and trip cards (M10), the fog and years, and the settings window for the API |

The iPhone app is an Xcode project beside the package, in a folder of its own so that
`xcodebuild` here still finds the package's schemes.

### HereKit

| File                         | What it is                                                                                                                                        |
| ---------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------- |
| `Generated/Tokens.swift`     | the design's colours, steps, corners, shadow, blur, sizes, opacities, text styles, springs                                                        |
| `Generated/AppIcons.swift`   | the design system's icons as path data, and `AppIcon.all`                                                                                         |
| `Generated/CopyTables.swift` | the statements that create the copy's tables                                                                                                      |
| `Generated/Modules.swift`    | the modules the owner turns on or off, with their plugins and tables                                                                              |
| `AppIcon.swift`              | reads an icon's path data into SwiftUI paths; `AppIconView` draws it                                                                              |
| `Data/`                      | the records (`Entry`, `Place`, `Trip`…, each keeping its whole JSON), the API client, the row copy (`CopyStore`), `HereStore` over it, media URLs |
| `Data/Conversation.swift`    | a day as the timeline and trips lay it out: records, and the bills, charges and rides beside or between them                                      |
| `Map/`                       | what the maps draw (`Atlas`: places, trips, routes, year colours) and `ChinaShift`; each app's build bundles `gcj-area.json`                      |

`Generated/` is written from the repository's shared sources and never edited by hand; see
[design-tokens](../../packages/design-tokens/README.md) and
[data-spec](../../packages/data-spec/README.md) for the commands. `vp test` checks that
tokens, tables and modules are current; CI also regenerates the icons and fails on a
difference.

## The Mac app

Needs macOS 26 and Xcode 26 or later. From this folder:

```sh
scripts/mac-app.sh            # build/Here.app, a debug build
scripts/mac-app.sh --release  # an optimized one
open build/Here.app
```

The script builds the `HereMac` product with SwiftPM and wraps it into an app with its string
table (Chinese, English in `en.lproj`), the icon drawn from the Compose app's `here.svg`, and
an `Info.plist` whose id, API address and media origin come from `site.config.json`. It signs
the app ad hoc, for this Mac.

- **Records** are copied into `copy.sqlite` in `~/Library/Application Support/HereMac`, read
  only: nothing is recorded, edited or published here. The API token is an owner-only file in
  `secrets/` there, not the Keychain, which would prompt again after every ad-hoc-signed
  build.
- **The map** is MapKit's standard style. Years use the design's year colours, oldest first,
  as on the web and Android. The fog lifts over the same cities with the same weights
  (`apps/web/src/data/boundaries/cities.json`, bundled by the script). MapKit can't draw water
  over the fog, so the sea stays fogged, and the fog appears rather than sweeping in. SwiftUI's
  MapKit has no clustering, so close places are not merged.
- **Chrome**, as in Maps: the map runs under the toolbar, whose glass band fades in only
  while the pointer is near the top of the window, where it can be dragged (`TitlebarHover`).
  The toolbar holds only the panel toggle (⌃⌘S). Top right are a glass capsule with the fog
  and My Location, MapKit's zoom stepper and its compass (`MapButtons`).
- **The panel's search** finds trips by name and places by name or area, grouped; ↑↓ and ↩
  pick. Empty, it lists the last eight opened (user defaults, `map.recents`). A place's
  Directions opens Apple Maps; Share sends an Apple Maps link.
- **China's basemap** is in GCJ-02, and MapKit draws coordinates as given. Records stay in
  WGS 84; everything drawn in the mainland, Hong Kong and Macau (places, routes, fog cities,
  camera targets, what Directions and Share hand to Maps) is shifted first (`ChinaShift`),
  over the same area Android shifts (`gcj-area.json`, bundled by the script).
- **Settings** (⌘,) hold only the API address and token; until set, a note over the map
  opens them.

## The iPhone app

Needs iOS 26.1 and Xcode 26 or later. Open `ios/Here.xcodeproj`, or from this folder:

```sh
xcodebuild -project ios/Here.xcodeproj -scheme Here -destination 'generic/platform=iOS Simulator' -derivedDataPath build/ios build
```

Files added under `ios/Here` are in the target. `ios/Site.xcconfig` holds the bundle id from
`site.config.json`; `scripts/ios-config.sh` writes it. To run on a device, choose your team in
Xcode's Signing settings, without committing it.

- **Pages**: 时间线 (newest first), 地图 (places, check-ins, routes and the fog, each switched
  and timed in 图层), a record, a day, a
  place, a trip, and 我 (the API, and which 记录项 are shown). Links are Android's: `moments://moment/<uid>`,
  `trip/<uid>`, `day/<date>`, `place/<id>`, `map`, `me`.
- **Records** are read only. There is no default API: address and token are set in 我, the token
  kept in the Keychain on this device. The copy is left out of the device's backup, and a new
  address drops it. The API must be https, except on this Mac or a `.local` host.
- **Not yet**: writing and publishing, search, a day's driving and a trip's charging, rides
  outside trips on the map, trip playback, devices, subscriptions, occasions, the ledger and
  footprints, widgets, and layouts for iPad.
- **The way between stops** is what the record says (`reachedBy`), else its trip's note, else by
  road. Nothing is asked of a router, so a way has no time or distance, except a planned flight's
  or ferry's as the crow flies.
- **Trying it** needs no real records. `stand-in-api.mjs` runs the Worker over the made-up
  fixtures and draws its own pictures; never point made-up records at the real image origin,
  which caches a 404 for a month. Debug builds take the API and a page from the command line:

```sh
vpx scripts/stand-in-api.mjs
xcrun simctl launch booted <bundle id> -api_url http://localhost:8787 -debug_token test-token -debug_open moments://map
```

## Checking

```sh
swift test
xcodebuild -scheme HereKit -destination 'generic/platform=iOS Simulator' build
```

The tests create the copy's tables in SQLite, read made-up records back through the copy,
lay out days as conversations, and check that every icon parses as a path inside its 24 grid.
Look at iPhone changes in the simulator, light and dark. SwiftUI resolves colours off the main
thread, so closures it calls while drawing must be `nonisolated`.
