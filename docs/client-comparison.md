# DanceSonic compared with Ultrasonic, DSub2000 and Funkwhale

As of 2027-01-01. Ultrasonic and DSub2000 are open-source Android Subsonic clients under GPLv3. Funkwhale for Android is the open-source client of the Funkwhale server; it uses Funkwhale's own API, not Subsonic. This comparison takes ideas from them, never code.

| Client | Source read | Version |
|---|---|---|
| DanceSonic | this repository | `main` at `afd235b`, with open PRs #194 and #195 |
| [Ultrasonic](https://gitlab.com/ultrasonic/ultrasonic) | source, `develop` branch | `271b76f` (2026-12-31) |
| [DSub2000](https://github.com/paroj/DSub2000) | source and README | `93f8144` (2026-12-24) |
| [Funkwhale for Android](https://dev.funkwhale.audio/funkwhale/funkwhale-android) | source and README | `2d70560` (2024-05-07); standalone ExoPlayer 2.18, target SDK 33 |

The feature lists come from each client's source: screens, services, settings keys and manifest. A "yes" means the feature is in that client's code, not that it was tried on a device.

## Features

Legend: ✅ has it · ❌ does not · 🔶 partly · — not checked · **#N** DanceSonic issue or PR

### Playback and the queue

| Feature | DanceSonic | Ultrasonic | DSub2000 | Funkwhale | Decision for DanceSonic |
|---|---|---|---|---|---|
| Tempo change with time-stretch, beat-aware | ✅ | ❌ | ❌ | ❌ | DanceSonic's own focus |
| Background playback, notification, lock screen | ✅ | ✅ | ✅ | ✅ | — |
| Audio focus, pause on headphone unplug | ✅ | ✅ | ✅ | ✅ | — |
| ReplayGain | ✅ | ✅ | ✅ | ❌ | — |
| Audio cache on disk, size cap | ✅ | ✅ | ✅ | ✅ | — |
| Start streamed tracks without waiting for the prefetch | 🔶 | ✅ | — | — | **PR #194**, refs #169 |
| Keep Wi-Fi awake while streaming | 🔶 | ✅ | ✅ | ❌ | **PR #194** |
| Retry and skip after stream errors | 🔶 | ✅ | ❌ stays stopped | 🔶 skips, no retry | **PR #194** |
| Play an album or artist from the Library | 🔶 | ✅ | ✅ | ✅ | **PR #195** |
| Repeat (off, all, one) and shuffle | ❌ | ✅ | ✅ | ✅ | **#200** |
| Edit the queue: play next, add, reorder, remove | ❌ | ✅ | ✅ | ✅ | **#201** |
| Restore the queue after a restart | ❌ | ✅ | ✅ | ✅ | Not wanted |
| Seek back/forward buttons (fixed seconds) | ❌ | ✅ | ✅ | ❌ | Not wanted: little room on a phone; the time slider is better for finding a spot |
| Gapless playback | 🔶 Media3 default | 🔶 Media3 default | ✅ with a setting | 🔶 ExoPlayer default | No setting needed: dance sets want a pause between tracks |
| Sleep timer | ❌ | ❌ | ✅ | ❌ | Low value for dancing |
| Equalizer | ❌ | ✅ | ✅ | ❌ | Low value; would need testing with the time-stretch |
| Hardware audio offload | ❌ | ✅ | ❌ | ❌ | Not possible: it bypasses the time-stretch |
| USB output at the track's sample rate | ❌ | ❌ | ✅ | ❌ | Small gain, since the time-stretch processes the audio anyway |
| Resume on headphone plug or Bluetooth connect | ❌ | ✅ | 🔶 | ❌ | Not planned |
| Skip back a few seconds when pausing | ❌ | ❌ | ❌ | ✅ | Not needed in dance training. A better idea, still to be thought through: move back to shortly before the last bar |

### Library and metadata

| Feature | DanceSonic | Ultrasonic | DSub2000 | Funkwhale | Decision for DanceSonic |
|---|---|---|---|---|---|
| Browse by artist and album | ✅ | ✅ | ✅ | ✅ | — |
| Browse by dance (DanceBrainz hierarchy) | ✅ | ❌ | ❌ | ❌ | DanceSonic's own focus |
| DanceBrainz metadata, tempo taps, chapters, step taps | ✅ | ❌ | ❌ | ❌ | DanceSonic's own focus |
| Playlists, with offline copies of albums and playlists | ✅ | ✅ | ✅ | ✅ | — |
| Search the library | ❌ | ✅ | ✅ | ✅ tracks | **#197**, in the local database, works offline |
| Favourites (Subsonic stars) | ❌ | ✅ | ✅ | ✅ Funkwhale favourites | **#198**, the standard `star` / `unstar` / `getStarred2` |
| Keep starred tracks offline | ❌ | ❌ | ✅ | ❌ | Possible addition to #198 |
| Genre, year, random and "newest" album lists | ❌ | ✅ | ✅ | 🔶 through radios | Low value beside the Dance tab |
| Similar artists | ❌ | ❌ | ✅ | ❌ | Low value |
| Lyrics | ❌ | ✅ | ✅ | ❌ | Low value |
| Resume position per track (bookmarks) | ❌ | ✅ | ✅ | ❌ | Low value for dance music |
| Scrobbling | ✅ | ✅ | ✅ | ✅ Funkwhale listenings | — |
| Random playback of the whole library, endless | ❌ | 🔶 random songs | 🔶 random songs | ✅ random radio | **#203**, local, without repeats |
| Radios: endless queues the server fills (starred, less played, by tag) | ❌ | ❌ | ❌ | ✅ | A server feature: ademant/folksonic#246 |

### Network and server

| Feature | DanceSonic | Ultrasonic | DSub2000 | Funkwhale | Decision for DanceSonic |
|---|---|---|---|---|---|
| API key authentication only | ✅ | ❌ | ❌ | ❌ OAuth2 | DanceSonic's own rule (AGENTS.md) |
| Lower bitrate on mobile data | ❌ | ✅ | ✅ | 🔶 one setting, not per network | **#196**, chosen per track; needs server transcoding, ademant/folksonic#245 |
| How many tracks to prefetch, per network | 🔶 one | ✅ | ✅ | ❌ | Minor |
| Buffer length and network timeout settings | ❌ | ❌ | ✅ | ❌ | Minor |
| Several servers | ❌ | ✅ | ✅ | ❌ | Out of scope (AGENTS.md) |
| Offline mode | ✅ | ✅ | ✅ | ✅ | — |

### Other devices and integrations

| Feature | DanceSonic | Ultrasonic | DSub2000 | Funkwhale | Decision for DanceSonic |
|---|---|---|---|---|---|
| Android Auto, with a browsable library | 🔶 transport only | ✅ | ✅ | ❌ | **#199** |
| Remote playback on a Studio | ✅ | ❌ | ❌ | ❌ | #88 |
| Jukebox mode (the server plays) | ❌ | ✅ | ✅ | ❌ | Not needed: Studio covers remote playback |
| Chromecast and DLNA casting | ❌ | ❌ | ✅ | ❌ | Poor fit: the receiver plays the stream, so tempo and time-stretch are lost |
| Home screen widget | ❌ | ✅ | ✅ | ❌ | Low value |
| Shares, chat, podcasts, internet radio, video, server admin | ❌ | 🔶 | ✅ | ❌ | Out of scope (AGENTS.md: no social features, music only) |

## Playback robustness in detail

How each client starts a track and recovers from errors. This was the reason for the comparison: DanceSonic sometimes did not start playing directly.

| | DanceSonic before #194 | Ultrasonic | DSub2000 | Funkwhale | DanceSonic with #194 |
|---|---|---|---|---|---|
| Start sequence | `setMediaItems`, `prepare`, `play` | the same | one media source at a time, the next one set ahead | the whole queue as sources, then `prepare` | `setMediaItems`, `prepare`, `play` |
| Prefetch of the starting track | the whole track as one cache file; the player waited for all of it | no competing prefetch | — | — | written in 512 KiB blocks; the player starts after the first |
| Wake lock while streaming | none | `WAKE_MODE_NETWORK` | — | none | `WAKE_MODE_NETWORK` |
| Connection errors | Media3 default, a few quick retries | retries for about 45 s with backoff | — | ExoPlayer default | retries for about 30 s with backoff (1, 2, 4, 8, 15 s) |
| After a fatal error | player stays stopped until the next tap | retry the track twice, then skip; stop after 6 failures in a minute | resets the player and stays stopped | skips to the next track if playing; no retry | retry twice (2 s, 4 s), then skip; stop after 6 failures in a minute |

## Lower bitrate and seeking

Three ways to lower the bitrate when the mobile connection gets worse were compared. DanceSonic chooses the bitrate **per track**, when the track starts (#196): a transcoded dance track is small and downloads within seconds, so a connection that gets worse later matters little. HLS/DASH adaptive streaming was rejected as too much server work. Switching in the middle of a track was rejected because the seam is audible, which is bad for dancing on the beat.

A transcoded stream has no byte ranges, so seeking needs help. The details are in #196 and ademant/folksonic#245:

| Approach | Server | Client | Sound |
|---|---|---|---|
| `timeOffset`: each jump opens a new stream at that time | ffmpeg `-ss` | handles the jump itself | good, Opus |
| Constant-bitrate MP3 with range requests | maps a byte range to a time | Media3 seeks by itself | MP3 needs about 128 kbps for what Opus gives at 96 |
| Transcode the whole track first, then serve it with ranges | a disk cache of transcodes | Media3 seeks by itself | good, but a wait before the start |
| No server help | nothing | seeks within what has arrived | good |

folksonic does not transcode yet; Navidrome does.
