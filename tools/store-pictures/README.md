# The stores' and the README's pictures

Every picture is put together from the app's own screens, so a change to the app
is a run of two commands and not an afternoon in a drawing program.

1. **The screens.** `StoreScreensRenderTest` draws the app in its dark and its
   light look, in English and in Russian, on an iPhone, an Android phone, an
   Android tablet and a computer, with a made-up server list, and writes down
   where on each screen the parts are that a picture shows larger:

   ```bash
   OLCBOX_RENDER_DIR="$PWD/screens" OLCBOX_RENDER_FONTS=<a folder with NotoColorEmoji.ttf> \
     ./gradlew :sharedUI:jvmTest --rerun --tests '*StoreScreensRenderTest*'
   ```

2. **The pictures.** `make.mjs` lays them out: `pictures.mjs` says what each
   picture stands on, what it says and which screens it shows. It needs Node 22
   and a Chrome, and no packages:

   ```bash
   node tools/store-pictures/make.mjs --screens screens --out pictures --chrome google-chrome
   ```

   `--only header,play` draws the ones whose name holds one of these words.

3. `python3 scripts/store-pictures.py take pictures` puts the ones this
   repository shows or pushes where they belong. The rest go to the stores by hand.

The *Screen renders* workflow does the first two steps: run it with the filter
`*StoreScreensRenderTest*`, and the artifact has the pictures in `store/`.

| File | For |
| --- | --- |
| `appstore-1320x2868-*`, `-1284x2778-*`, `-1206x2622-*` | The App Store's screenshots: 6.9", 6.5" and 6.3" |
| `appstore-header-3840x1646`, `appstore-search-3840x2560`, `appstore-universal-5244x2950` | The App Store's header, search result and universal picture |
| `play-1440x2560-*`, `play-tablet-1800x3200-*` | Google Play's phone and tablet screenshots |
| `play-feature-1024x500`, `play-tv-banner-1280x720` | Google Play's feature graphic and TV banner |
| `social-1280x640` | The preview of a link to the repository (Settings, Social preview) |
| `readme-*`, `button-*` | The README |

## What may be on them

- No price, no meeting service's name, no provider's, no other app's, no store's badge.
- What a picture says the app does, the app does on that system: the kill switch
  is not in Google Play's set, because on Android the system holds the traffic back.
- The words of a screenshot take at most a fifth of it: Google Play asks for that.
- Where Apple crops: the middle 1646 by 661 pixels of the header, 2168 by 1030 of
  the search result and 1402 by 962 of the universal picture are what every
  device shows.

## Fonts

Latin letters are the app's own Space Grotesk and IBM Plex. Space Grotesk has no
Cyrillic: Russian headlines are set in [Onest](https://github.com/googlefonts/onest)
(`fonts/`, under the [Open Font License](fonts/OFL.txt)), which the app does not ship.
