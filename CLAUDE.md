# CLAUDE.md

Notes for coding agents continuing this project. Read the README first for what the project is.

## The setup

- **TV:** OnePlus TV 65 Q2 Pro, model `E00`, device `Edinburgh`, Android TV 11 (SDK 30), firmware `RTT2.220808.001`,
  MediaTek, 1920x1080, density 320, about 2.9 GB RAM. The stock home is Google TV's `com.google.android.apps.tv.launcherx`.
- **Network ADB:** port 5555 works after USB debugging is switched on. Ask the owner for the TV's IP and never commit
  it. The owner may have closed ADB after setup; if the port refuses connections, ask them to switch USB debugging on
  again and accept the prompt on the TV.
- **Upstream:** https://github.com/Gathin23/cleanyourtv at commit `be6087056a1c7d4f08f3f1cc778d92374d86ef27`.
  Everything here is a patch on top of it, plus a separate app and a theme. Follow its `AGENTS.md` and `PROMPT.md`
  safety rules: disable packages, never uninstall them; keep the Home guard; never start factory packages.

## Architecture

```
F1 Hub app (com.adarsh.f1hub)                  Launcher (com.gathin.tvhome, patched)
  TileCache: disk + memory cache,                ProviderBox (base): reads a provider off the main thread,
    stale-while-revalidate, one low-priority      ContentObserver, 30 s retry until fresh, slow timer,
    refresh thread, offline/backoff aware         page turns
  Providers (exported, read-only):               WeatherBox / NiftyBox / NewsBox (x2): render the cards
    com.adarsh.f1hub.weather  WeatherProvider    BoxCache: the last shown data (draws on the first frame),
    com.adarsh.f1hub.nifty    NiftyProvider        plus the first-run shimmer
      (NIFTY row + gold row)                     HomeCards: stat columns, dot label, crossfade
    com.adarsh.f1hub.news     NewsProvider       Race card: upstream RaceWeekend, restyled as stat columns
    com.adarsh.f1hub.watch    WatchProvider
  F1Activity: full-screen F1 page (OpenF1/Jolpica)
  Http: the one HTTP helper
```

- **The launcher stays offline.** It has no INTERNET permission, which is an upstream rule. All network access
  happens in F1 Hub.
- **Provider contract:** every provider answers a query on `content://<authority>/now` with fixed column names. Look
  at `parse()` in each box to see the columns it expects. When data changes, `TileCache` calls `notifyChange` on that
  URI. The launcher declares `<queries>` for the F1 Hub package and authorities in `AndroidManifest.xml`; Android 11
  package visibility requires them.
- **Adding a new card:** add a provider in F1 Hub built on `TileProvider` + `TileCache`, register it in the manifest,
  add a `ProviderBox` subclass and its layout in `activity_main.xml` (use the `HomeCard*` styles and
  `@drawable/card`), list it in `MainActivity`'s `homeBoxes` array, and add the authority to `<queries>`.

## Launcher patch: what changed in CleanYourTV

- `res/layout/activity_main.xml`: `infoRow` (race, markets, weather) and `stripRow` (news, watch). Both rows rise
  and fade as the grid scrolls (see the `grid.addOnScrollListener` in `MainActivity`).
- `res/values/styles_home_cards.xml` and `res/drawable/card.xml`: the one card material and its 3 text styles. If
  you create a style called `HomeCard.X`, it will inherit `HomeCard`'s background, so name text styles
  `HomeCardLabel` and so on.
- `WallpaperMood`: an optional `afternoon` group splits the evening at one hour before sunset. It has a unit test in
  `WallpaperMoodTest`.
- `config.xml`: latitude and longitude are set to Bengaluru, so sunset times are real; the dock list and Live TV
  package are set too.

## Theme

`theme/config.json` uses `wallpaper_moods` (morning/afternoon = skies, evening = sunsets, night = space) and
`race_calendar`. To refresh the F1 calendar, run `tools/venv/bin/python -I tools/race_calendar.py <theme dir>`.
To rebuild the wallpapers, run the scripts in `theme/tools/`: `commons.py` searches Wikimedia Commons, `fetch.py`
downloads candidates, and `build.py` crops and darkens them and writes `CREDITS.md`. Keep the credits whenever you
add pictures.

## Working on the real TV

- Screenshot: `TV_HOST=<ip> tools/venv/bin/python tools/tv.py --screenshot out.png [KEYS...]`. Check every visual
  change this way.
- An all-black screenshot can mean the screensaver started (`dumpsys power | grep mWakefulness` shows Dreaming).
  Send `input keyevent WAKEUP` and then `HOME`.
- Install the launcher with `launcher/build-and-install.sh`. Install F1 Hub with `adb install -r`. Push the theme
  with `tools/theme.sh <dir>`.
- To force F1 Hub to fetch fresh data, run `adb shell pm clear com.adarsh.f1hub`. This deletes its cache, which
  refills within about a minute.
- The owner prefers quick iterations: change one thing, screenshot, show them. They decided to keep the original app
  banners in the dock; a glass-icon dock was tried and rejected.

## Ideas not done yet

- A tile in the empty band above the dock while scrolling.
- Filtering options for watch-next (minimum year, genres, excluding teen dramas).
- A proper banner image for F1 Hub (it is a plain red tile now).
- Moving F1 Hub's hard-coded city (`WeatherProvider.CITY/LAT/LON`) into settings.
