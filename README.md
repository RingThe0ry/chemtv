# ChemTV

An Android TV screensaver that rotates through new organic-methodology papers relevant to medicinal chemistry: graphic, title, journal, authors, abstract, QR code to the DOI, and a clock.

## How it works

```
2:15 AM PT   GitHub Action "Paper feed"   journal RSS → enrich (OpenAlex/Crossref) → data/candidates.json (top 80 by keywords)
~3 AM PT     Claude scheduled task         reads candidates.json → scores relevance → data/rankings.json
on push      GitHub Action "Paper feed"   rankings + candidates → graphics → feed/feed.json + feed/img/*.png
TV           ChemTV screensaver            pulls feed.json + images every ~3 h, rotates every 45 s
```

If the Claude ranking ever misses a day, the feed falls back to the keyword ranking, so the TV always has something.

| Path | What |
|---|---|
| `config/interests.yml` | Topics, keywords, journals, window (14 d), feed size (30). Edit to retune. |
| `pipeline/` | `fetch.py` (step 1), `build_feed.py` (step 3) |
| `data/` | `candidates.json`, `rankings.json`, caches |
| `feed/` | What the TV reads |
| `app/` | The Android TV app (built by the "Build screensaver APK" Action, published as release `latest`) |
| `scripts/03_install.sh` | Download latest APK, install over ADB, set as screensaver |
| `ci/` | Last build/feed logs |

## One-time setup

1. **Token for the TV** (lets the screensaver read this private repo):
   GitHub → Settings → Developer settings → Fine-grained tokens → Generate new token.
   Repository access: *Only select repositories* → `chemtv`. Permissions: *Contents: Read-only*. Expiration: up to 1 year.
2. **Add it as a secret:** this repo → Settings → Secrets and variables → Actions → New repository secret,
   name `FEED_TOKEN`, value = the token.
3. Optional: add an Actions *variable* `CHEMTV_MAILTO` with your email (polite-pool access to OpenAlex/Crossref).

When the token expires, make a new one, update the secret, and re-run the APK build + `scripts/03_install.sh`.

## Remote

On the preview screen (open **ChemTV** from the launcher): **OK** refreshes the feed now, **Right** skips to the next paper.

Fonts: Inter, Source Serif 4, JetBrains Mono (SIL Open Font License), downloaded at build time.
