# flat-205-tv

A custom, ad-free home screen for a OnePlus TV 65 Q2 Pro (Android TV 11), built on top of
[CleanYourTV](https://github.com/Gathin23/cleanyourtv). It looks like an Apple TV home screen and adds live
information cards: an F1 race weekend, NIFTY 50 and gold, Bengaluru weather and AQI, AI news, and what to watch.

| Day, race weekend | Sunset | Night |
|---|---|---|
| ![Day](screenshots/01-home-day-race-weekend.png) | ![Sunset](screenshots/04-home-sunset.png) | ![Night](screenshots/05-home-night.png) |

| What's on: big show | What's on: film | App grid | F1 Hub app |
|---|---|---|---|
| ![Big show](screenshots/02-whats-on-big-show.png) | ![Film](screenshots/03-whats-on-film.png) | ![Grid](screenshots/06-app-grid.png) | ![F1 Hub](screenshots/07-f1hub-app.png) |

## What's here

| Folder | What it is |
|---|---|
| `launcher-patch/` | A patch against CleanYourTV's `launcher/` that adds the Home cards, their cache and shimmer, the afternoon wallpaper group, and the scroll behaviour |
| `f1hub/` | **F1 Hub**, a small Android TV app. It is the only part that goes online: it fetches F1, markets, weather, news and watch picks, caches them, and serves them to the launcher through content providers. It also has a full-screen F1 page (live timing tower, standings, next race) |
| `theme/` | The CleanYourTV theme: the dock, layout and race calendar in `config.json`, plus wallpapers that change with the time of day (`CREDITS.md`) and the scripts that made them (`tools/`) |
| `debloat/` | The packages disabled on this TV. They are disabled, not uninstalled, so they can be restored |

## Home screen

- **Dock:** YouTube, Netflix, Prime Video, JioHotstar, Apple TV, F1 TV. The rest of the apps sit in the grid below, which slides up when you press Down while the cards fade away.
- **F1 card:** the next session with a countdown. It is shown only from 12 hours before FP1 until 4 hours after the race.
- **What's on card:** takes the F1 card's place when there is no race weekend. It turns through Bengaluru concerts and shows over the next 6 weeks; big-artist shows (arenas, grounds, tours) appear as soon as they are listed, with prices, and with the sale date when tickets aren't on sale yet. It also shows the biggest Bollywood, Hollywood and OTT films releasing in the next 4 weeks. Long titles scroll as a ticker.
- **Markets card:** NIFTY 50 (live while the market is open, otherwise the close and the last 3 sessions), then Bengaluru 24K gold per 10 g with its 1-month and 1-week change and any day it moved 2% or more.
- **Weather card:** Bengaluru now, AQI, and the next 2 days.
- **AI news:** important stories only: Hacker News stories with 200+ points about AI, and official posts from OpenAI and DeepMind.
- **Watch next:** English movies, anime and adult dramas that are streaming in India on the apps installed on this TV.
- **Wallpapers:** blue skies by day, golden skies from an hour before sunset, and space at night, all darkened so the text stays readable.

## Data sources (no API keys needed)

| What | Source | Refreshes every |
|---|---|---|
| F1 calendar | Jolpica (written into the theme by `tools/race_calendar.py`) | When the theme is pushed again |
| F1 live timing and standings | OpenF1, Jolpica | 5 s live, 10 min otherwise (F1 Hub app only) |
| NIFTY 50 | Yahoo Finance chart API | 5 min while the market is open, 3 h otherwise |
| Gold (India) | Goodreturns (Bengaluru, 24K), NSE GOLDBEES for the 1-month change | 1 h |
| Weather, AQI | Open-Meteo | 30 min (90 at night) |
| AI news | Hacker News (Algolia), OpenAI and DeepMind RSS | 30 min |
| Watch next | JustWatch GraphQL | 12 h |
| What's on: events | District (schema.org Event data on the Bengaluru music and comedy listing pages) | 12 h |
| What's on: films | Wikipedia "List of Hindi / American films of <year>", ranked by 30-day Wikipedia pageviews | 12 h |

Scraped and unofficial endpoints (Goodreturns, Yahoo Finance, JustWatch, District) can change or break without notice.

## Rebuild

You need JDK 17 to 21 and Android SDK platform 34 with build-tools 34. Run all of this from a CleanYourTV checkout:

```bash
git clone https://github.com/Gathin23/cleanyourtv && cd cleanyourtv
git checkout be6087056a1c7d4f08f3f1cc778d92374d86ef27
git apply ../flat-205-tv/launcher-patch/cleanyourtv-launcher.patch
python3 -m venv tools/venv && tools/venv/bin/pip install -r tools/requirements.txt

export TV_HOST=<tv ip>
tools/disable.sh ../flat-205-tv/debloat/debloat.txt
launcher/build-and-install.sh
(cd ../flat-205-tv/f1hub && ./gradlew assembleRelease) && adb install -r ../flat-205-tv/f1hub/app/build/outputs/apk/release/app-release.apk
tools/theme.sh ../flat-205-tv/theme
```

To undo the debloat, run `tools/restore.sh` with the same list. To go back to the default theme, run `tools/theme.sh --reset`.

## Licence

The code follows CleanYourTV's MIT licence. The wallpapers keep their own licences (CC0, public domain, CC BY and
CC BY-SA, from Wikimedia Commons); see `theme/CREDITS.md`.
