# Making it your own

Nothing in the code is tied to one person. Who the site belongs to and where it lives is in
[`site.config.json`](site.config.json); everything else personal is content to replace. A
fork changes that file, swaps the content and deploys to its own Cloudflare account.

## 1. Run it with made-up records

```sh
vp install
vp run dev
```

Without `MOMENTS_API_TOKEN`, a local build or dev server reads the test fixtures in
`packages/data-spec/test/fixtures/data/`. Their photos were never uploaded, so page images
don't load and share cards draw plain tiles instead. This is enough to see every page before
there is an API. In CI a missing token still fails the build.

## 2. Change `site.config.json`

| Key                       | What                                                                                              |
| ------------------------- | ------------------------------------------------------------------------------------------------- |
| `site.url`                | the site's address; its host is printed on share cards and pictures                               |
| `site.title`, `tagline`   | the site's name, in every page's title, and the line under it                                     |
| `site.author`             | the name on posts and share pictures                                                              |
| `site.description`        | the home page's and feed's description                                                            |
| `site.telegram`           | the Telegram channel posts name in their `telegram:channel` meta, or `""` for none                |
| `site.links`              | the footer's links: `href`, `label` and an icon class from `apps/web/src/styles/icons.css`        |
| `music.neteasePlaylistId` | the NetEase Cloud Music playlist `/media/music/` lists, or `null` for no music                    |
| `assets`                  | the Cloudflare account id, the R2 bucket and the origin that serves it ([assets](docs/assets.md)) |
| `api.url`                 | the API the site and scripts read, unless `MOMENTS_API_URL` names another                         |
| `github`                  | `owner/name` of the repository whose releases the Android app updates from                        |
| `android.applicationId`   | the Android and iPhone apps' id; a fork's must differ to install beside the original              |

The site, scripts, API and Android build all read this file; don't repeat its values
elsewhere.

## 3. Replace the content

- **Posts and pages**: `apps/web/src/content/posts/`, and `use.md` and `projects.md` in
  `apps/web/src/content/pages/`.
  Their images live in R2 under `posts/<slug>/`; `apps/web/src/data/post-images.json` lists
  their sizes (`vp run posts:variants`), and `link-previews.json` beside it the previews of
  links to other sites (`vp run posts:previews`).
- **Site images** in R2 under `site/`: `avatar-64.png`, `avatar-80.webp` and
  `avatar-cropped.png`.
- **The car**: git has no car records, and without them the site leaves out the car, its 3D
  model and its driving statistics; the code stays. What the car cost comes from public bills whose top-level
  categories `apps/web/src/data/vehicle-costs.ts` names (充电, 停车, 过路费…).
- **Records**: Moments, places and trips live only in your API's D1. Start empty, write them
  from the Android app, or import an exported `data/` ([data.md](docs/data.md)).

## 4. Deploy

Follow _Setting it up from nothing_ in [docs/deploy.md](docs/deploy.md): the R2 bucket and
its domain, the D1 database, the API's secrets and the two Workers Builds. Also rename the
Cloudflare resources:

- `apps/web/wrangler.jsonc`: the site Worker's `name`.
- `apps/api/wrangler.jsonc`: the API Worker's `name`, D1's `database_name` and
  `database_id`, the R2 `bucket_name` (same as `assets.bucket`), and `TELEGRAM_CHAT_ID`, the
  channel new Moments are posted to. Leave `TELEGRAM_BOT_TOKEN` unset to post nowhere.

## 5. The Android app

Set `android.applicationId` and `github`, then build in `apps/android` with its own
`./gradlew` ([its README](apps/android/README.md)). No API is built in: the first run asks
for the API's address and token. Sign releases with your own key, in `local.properties` or
the repository's secrets. The code keeps its package, `cc.hyoban.moments`, whatever the id.

The iPhone app takes the same id: after changing it, run `apps/apple/scripts/ios-config.sh`
and commit `apps/apple/ios/Site.xcconfig` ([its README](apps/apple/README.md)).
