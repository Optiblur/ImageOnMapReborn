# Changelog

## 1.2.4 – Big images, downloads and map names

Before updating, make a backup of the `plugins/ImageOnMapReborn` folder. A security update,
recommended for every server: several of the problems below can be caused by any player with
the default permissions.

### Fixed
- **Memory for big pictures**: a picture within `max-image-pixels` could still need more memory
  than the server has, and two made at the same time could make it run out – in the worst case
  stalling or crashing the server. A picture that would need more than about a quarter of the
  server's memory is now refused with a clear message, and big pictures are prepared one at a
  time. This memory guard is separate from `max-image-pixels`, which still limits the picture's
  size as before; within the memory guard, pictures up to 4K (and JPEG/PNG within the default
  `max-image-pixels`) always go through.
- **Slow images no longer tie up picture making**: some JPEG, GIF and WebP files took a very long
  time to decode and kept the two worker threads busy, so `/tomap` and `/maptool update` stopped
  working for everyone. Decoding these now really ends; a damaged WebP gets its own message
  instead of "not an image".
- **Map names cut in the middle of a character**: a name trimmed to the length limit in the middle
  of a character (for example an emoji, which takes two units) could not be saved, and that stopped
  the map list of that player – and of everyone whose list was saved after them – from being
  written, also when the server stopped. Names are now cut only between whole characters, and lists
  that already contain such a name are repaired when they are loaded.
- **Animation frames kept in memory**: the frames of an animated map that nobody was looking at
  stayed in memory until the next restart. They are dropped after about 5 minutes without a viewer
  now (and read again when someone comes), including for maps nobody has looked at since a restart.
- **Download limits cover the whole response**: the time and size limits now apply to everything a
  website sends – headers, redirects, error pages and responses sent in pieces – not only the
  picture itself. The address that passes the private-network check is the one the download actually
  uses, links with control characters are refused, and a response sent in very many tiny pieces no
  longer wastes processor time and memory.

### Changed
- **HTTP proxies set with Java options** (`http.proxyHost` / `https.proxyHost`): pictures are
  downloaded without them. A line in the console at startup points this out, so admins whose server
  only reaches the Internet through such a proxy know why `/tomap` links fail.

## 1.2.3 – Posters respect protected areas

A security update: the first and the third problem below could be caused by any player with the default
permissions, so updating is recommended for every server.

### Fixed
- **Posters and protected areas**: only the item frame a player clicked (or hit) went through protection
  plugins such as WorldGuard or GriefPrevention. Hanging a poster filled all the other empty frames it needed,
  also those in an area where the player may not build – so a player could put pictures, and invisible item
  frames, on someone else's wall – and taking a poster down (sneak + hit) emptied them in such an area too. The
  protection plugins are now asked about every frame of the poster, with the same events a click or a hit on
  it would cause; if one frame is protected, nothing is changed and the player is told why.
- **Website whitelist**: `images-hostnames-whitelist` was only checked for the link itself, so a link to an
  allowed website that redirected somewhere else got around the list. Every redirect is checked now, before
  connecting. (This matters only on servers that use the list and took `imageonmap.bypasswhitelist` away.)
- **Maps waiting for `/maptool getremaining`**: maps that did not fit in a full inventory were kept without
  any limit until a restart, so a player getting maps over and over (for example with a macro in `/maps`)
  could slowly fill the server's memory. At most 100 maps wait for each player now; when more cannot be
  kept, the player is told (a map can always be got again).

### Added
- **`render-cooldown-seconds`** (default `5`): how long a player waits after a picture is made (`/tomap`,
  `/maptool update`) before making the next one, so a single player cannot keep the threads that make
  pictures busy all the time. `0` turns it off; players with the new `imageonmap.bypasscooldown` permission
  (OPs by default) never wait. Existing `config.yml` files get the option, with its comment, by themselves.

## 1.2.2 – Five new languages

### Added
- **German, Spanish, French, Portuguese (Brazil) and Russian** translations (`de_DE.yml`, `es_ES.yml`,
  `fr_FR.yml`, `pt_BR.yml`, `ru_RU.yml`), with the plural rules of Russian and Portuguese. They are copied to
  `plugins/ImageOnMapReborn/lang/` on every server, also the ones that already run the plugin. The
  translations may not be perfect – corrections are welcome on GitHub.
- The rename prompt accepts the word for "cancel" in every included language (`abbrechen`, `cancelar`,
  `annuler`, `отмена`), besides `cancel`, `anuluj` and `-`.

### Changed
- **`per-player-language: true` for new installations**, so each player sees messages and menus in the
  language of their game; languages without a translation get the one of the `lang` option. Existing
  `config.yml` files keep their value – set it to `true` yourself to use it.
- The comment of the `lang` option in `config.yml` lists all the languages (existing files get the new
  comment by themselves).

## 1.2.1 – Safer GIFs, downloads and limits

A security update: the first three problems below could be caused by any player with the default permissions,
so updating is recommended for every server.

### Fixed
- **Animated GIFs**: a specially made GIF smaller than 1 KB could make the server reserve gigabytes of
  memory, because the frames of a GIF may claim to be far bigger than the picture itself. Frames are now cut
  to the size of the GIF before they are decoded, like in web browsers, and a GIF whose frames claim more
  than 4 million pixels is used as a still picture (the player is told why).
- **Downloads**: `download.timeout-seconds` only limited every single read, so a website sending a picture
  (or its headers) a little at a time could keep a download going forever. The plugin prepares only two
  pictures at a time, so two such links blocked `/tomap` and `/maptool update` for everyone until a restart.
  A whole download, redirects included, now stops after three times `download.timeout-seconds` (60 s by
  default).
- **Long animated GIFs**: a GIF within every limit, with up to 2000 big frames, could keep one of the two
  threads that prepare pictures busy for more than half a minute. GIFs that would need too much work (roughly
  more than 125 frames of 2000 × 2000 px, or 2000 frames of 500 × 500 px) are used as a still picture now, and
  the player is told why.
- **`/maps` overview**: the book with the statistics ignored the `imageonmap.maplimit.<n>` and
  `imageonmap.imagelimit.<n>` permissions and `imageonmap.bypassmaplimit`, so it could show "no limit". It now
  shows the limits that really apply (the same ones that are checked when a picture is made; for players who
  are offline only those of `config.yml`).

### Changed
- **Limits for new installations**: `map-player-limit: 200` (OPs are not limited) and
  `max-image-pixels: 16000000` (about 4000 × 4000 px). Before, one picture could use thousands of maps and a lot
  of memory. Existing `config.yml` files keep their values – set them yourself to get the same protection –
  and a migration from ImageOnMap still takes the old plugin's limits.
- The startup summary in the console and `/maptool info` show the map limits; a server without any is pointed
  out.
- The comments above `download.timeout-seconds` and `max-image-pixels` in `config.yml` explain the new limits.
  Existing files get the new comments by themselves; your values are kept.

### For developers
- Maven Wrapper (`mvnw`, `mvnw.cmd`): building only needs a JDK 17+, Maven is downloaded and checked by itself.
- GitHub Actions builds the plugin and runs all tests on every push, on Java 17, 21 and 25 and on Windows.

## 1.2.0 – Pictures from the server's disk & /maptool info

### New
- **Pictures from the server's disk**: `/tomap file:<name>` and `/maptool update <map> file:<name>` take a
  picture from `plugins/ImageOnMapReborn/upload/` (created on the first start, with a short `README.txt`), so
  it does not have to be uploaded to a website first. Subfolders work (`file:event/day1.png`), tab completion
  lists the pictures, and files outside the folder are refused. New `imageonmap.localfiles` permission (OPs
  by default). The size limits still apply, the website whitelist does not.
- **`/maptool info`** (alias `version`): the version, the update status and statistics – chat lines for
  players, a framed summary in the console. It needs `imageonmap.administrative`.
- **Startup summary in the console**: version, pictures, upload folder, language, server and update check in
  one framed box. A few seconds later the update check says whether the latest version runs, or shows a box
  with the new version and its download link.

### Changed
- New installations start in English (`lang: en-US`). Existing `config.yml` files keep their language; only
  the comment above the option is updated.

## 1.1.0 – Animated GIFs & Dithering

### New
- **Dithering**: maps only have about 200 colors, so pictures are now drawn by mixing them in tiny dots.
  Photos, skies and color gradients look much closer to the original. Three methods in `config.yml`
  (`dithering`): `floyd-steinberg` (default), `ordered` and `none` (exact colors, like ImageOnMap – best
  for pixel art and logos). Players can choose for one picture with `dither` / `nodither` in `/tomap`
  and `/maptool update`.
- **Animated GIFs** become animated maps and posters. They play in the hand and in item frames, all pieces
  of a poster stay in sync, and they keep playing after a restart. Maps in item frames are only refreshed
  twice per second by the server, so the plugin sends the frames itself to nearby players.
  New options `animated-gifs.enabled`, `max-frames` (100), `max-maps` (16) and `max-fps` (10), and the
  `imageonmap.animated` permission (everyone by default). Frames are kept in memory only while someone
  is watching. The PNG files keep the first frame, so the data stays readable by ImageOnMap.
- **Update check**: on startup and every 12 hours the plugin asks SpigotMC (or GitHub) for the newest
  version number. A new version is announced in the console and to players with
  `imageonmap.notifyupdate` (OPs). Nothing is downloaded by itself; `check-for-updates: false` turns it off.

### Changed
- `config.yml` and the header of the language files are commented in English. On updating, the new
  options are added to an existing `config.yml` automatically and the Polish comments of 1.0.0 are
  replaced with English ones (values and your own comments are kept).

### Fixed
- Maps in item frames could take up to 2.5 seconds to show a new picture after `/maptool update` (or
  their picture after a restart); it is now sent as soon as it is ready (about 0.3 s instead of 1 s in tests).

## 1.0.0

- First release: an unofficial, from-scratch successor of ImageOnMap for Minecraft 1.20.1+, with the same
  commands, permissions and data format, and an automatic import of the old plugin's maps.
