# OwnTV Stability

This branch builds a separate Android TV app named **OwnTV Stability**. It uses its own storage, so you can keep the original app installed. Add your playlist to the new app or restore a trusted OwnTV backup. Stop playback in the original app first if your provider limits simultaneous streams.

## Live playback preset

Open the live tuning section of Video player settings. Changes take effect on the next channel open. Each preset updates two global controls together. Per-playlist overrides still win.

| Preset | Live latency | Pre-buffer | Best for |
| --- | --- | --- | --- |
| Quick start | Balanced | Off | Switching channels quickly |
| Fast start + deep buffer | Stable | Off | Early picture and more headroom during playback |
| Smooth | Stable | 2 seconds | Occasional network dips |
| Extra buffer | Stable | 5 seconds | Frequent short interruptions |

Adjust either control independently to fine-tune playback. Other combinations display as Custom.

## Channel previews

Automatic previews wait 250 ms for focus to settle. They skip the global pre-buffer, respect explicit playlist overrides and request up to 720p when a suitable rendition exists. Full screen removes that preview limit and restores the usual quality settings. When ExoPlayer promotes an existing preview it keeps the connection and its startup policy.

For the fastest transition from the pane, choose ExoPlayer first for Live TV. You can still choose mpv. Switching engines requires a new open. Dolby Vision and Dolby audio depend on the stream, decoder, TV and audio setup.

## Movies and episodes

Hold Left or Right on the timeline to preview a jump. After the last press, the player waits 160 ms and seeks once to a nearby keyframe. The actual landing time can differ from the preview. For a few seconds after jumping, mpv can resume with one second of media. Its usual three-second refill then returns. Resume and intro skip retain their existing positioning.

For an ordinary HTTP or HTTPS movie, open the bottom controls and move one step right from the MPV or ExoPlayer switch to **Play in external player**. The same action appears beside **Retry** if playback fails. Android lists compatible apps. A TV browser may appear if it accepts web links and the TV supports alternate intents.

Choose only a trusted app. The stream URL may contain account details. Video players can also receive request headers and the current position, which some players ignore. When launched from the playback controls, compatible apps can return their position and duration. Otherwise OwnTV keeps the point where you switched players. Protected content, Jellyfin sessions and catch-up archives stay in OwnTV.

## Movie playback and storage

### Starting a movie

Hisense TVs use ExoPlayer first when there is no saved engine choice. Explicit settings, title pins and remembered working engines take priority. To switch an existing setup, open **Settings → Video player → Movies & Series player** and choose ExoPlayer first. To use the browser on every movie, choose it under **External player → Movies** if Android lists it.

Opening the URL and decoding the first picture have separate deadlines. ExoPlayer waits for known video dimensions before attempting a software rescue on a film. A slow transfer alone no longer triggers that retry. An eligible MPV file-open failure or HTTP 400 can try a browser-style request once. Custom headers are preserved.

### Parallel movie loading

In **Settings → Video player**, turn **Parallel movie loading** on or off. Reopen the movie after changing it. Turn it off if another TV shares the subscription or the extra connection makes the stream slower.

The app prepares the server address while you browse. For eligible direct titles, a small prefix can load after focus settles. Unverified or single-session sources still start only on Play. For a direct MP4, MKV or WebM from a playlist reporting at least two connections, both engines can use the same local range reader. It checks the first response for a precise byte range, file length and strong ETag before fetching ahead. Single-connection and unknown limits, custom headers, expiring portal links, Jellyfin, protected content and declared adaptive playlists use normal playback.

The reader forwards the requested data as it arrives and only caches complete blocks. When a host is known to allow one session, movie playback bypasses the reader. If a server ignores the first range and sends a complete supported movie, the reader can reuse that response. It can fetch up to four ranges at once, subject to the device and playlist limit, check the end of an MP4 for an index and estimate the position of a remote-control jump. The player's exact request takes priority. A changed file identity interrupts the read. An unsupported initial response falls back to the original stream. A failed parallel request reduces concurrency for that film. The shared in-memory range cache holds up to 16 MiB on lower-memory TVs, 96 MiB on mid-tier devices and 256 MiB on memory-rich devices, further limited by the Java heap. The optional bounded disk cache stores completed blocks. Memory pressure drops cached blocks.

### Recovery and player choice

ExoPlayer inspects the first response for HLS and DASH playlists and rejects recognizable error pages. Eligible films can retry with a browser-style user agent. Keep at least one reconnect attempt enabled. If MPV falls back to software above 1080p, it can retry using hardware decoding with GPU compositing before handing off to ExoPlayer. The high-resolution software safeguard remains enabled by default.

The app remembers a working engine for a title for up to 30 days and successful browser-style requests for a provider for seven days. Engine pins, per-playlist engine choices and engine-only settings take precedence. Reset saved player choices to clear the learned routes.

Open **Video player → External player** and select Live TV, Movies or Series. Choose the built-in players, the Android default, or a listed app. Movies and series also offer **On playback error** for a trusted app. Android only lists apps that advertise compatible intents. The manual external button still opens a chooser. An external app can receive the full stream URL, including account details.

### Stream info

Check startup time, stalls, decoder and video format. For range playback the extra readings show the connection mode, last range speed in Mbps, cache hits and last HTTP status. The mode is a concurrency limit. MPV reports the first positive playback clock reading and ExoPlayer reports the first rendered frame. Keep in mind that range speed is a short sample, not the average bitrate of the movie.

Timeline thumbnails use up to 30 frames from recently watched scenes. The artwork disk cache is capped at 48 MiB. Playlist databases, recordings and offline downloads use additional space.

## What to test

Start with **Fast start + deep buffer**. Compare the same troublesome channel at the same quality for ten minutes in each player. Note the time to first picture, number of pauses, longest pause and whether playback recovers. Try a film separately.

* After a live interruption, both engines target four seconds of playable media on Balanced. With pre-buffer off, ExoPlayer targets 350 ms of media to start live TV and 200 ms for films. Actual opening time also includes reading the file and starting the decoder. Shorter live buffers limit the wait, and explicit pre-buffer choices take precedence.
* ExoPlayer gives an incoming response one chance to refill. Further delays to a reconnect require the playable buffer to grow.
* mpv checks for a frozen clock even on the first frame. It also waits for three seconds of media after a film underrun on Auto.

Longer refills can lengthen an individual pause. If short pauses continue, try **Stable** live latency and a **5 second** pre-buffer. A sustained bandwidth shortfall or provider outage can still interrupt playback.

## Playback performance validation

The **Android Native Player** button opens the private platform MediaPlayer screen for eligible remote movies and episodes. It also supports resume position and basic audio and subtitle selection. Its available HDR, tracks and formats depend on the platform. Prefer it manually or as the optional playback-error recovery player. It does not share ExoPlayer's adaptive quality selection.

Parallel loading now uses the provider's reported connection allowance, capped at four on memory-rich devices and two on low-memory TVs. It increases the number of requests only while measured batch throughput benefits and reduces concurrency on refusal. The **Temporary movie cache** setting cycles Off, 256 MiB, 512 MiB, 1 GiB, 2 GiB and 4 GiB. The default is 2 GiB. Auto film buffering now targets 60, 120 or 240 seconds across device tiers, with maximum MPV forward RAM of 128 MiB, 512 MiB or 1 GiB when available memory permits. ExoPlayer uses a quarter of the Java heap, or up to a third on non-low-memory devices with a heap of at least 512 MiB. Startup still uses its short buffer target. The disk cache is evicted and removed when playback ends, and avoids writes on low-storage devices. A small validated file prefix and optional MP4 index can be reused when the focused title is played.

Use the player's **Stream info** overlay for startup, buffering, download speed, active connections, cache bytes, track information and seek recovery. The startup measurements are first rendered video frame for ExoPlayer and the platform player, and first advancing playback position for mpv. Seek recovery is measured when playback reaches the requested area again. Live ExoPlayer measures the first rendered picture after a tune.

Use the same URLs, TV, display mode and player preferences when comparing versions. Collect at least five cold and warm trials at 1080p and 4K and record median and slowest startup, seek recovery, stalls, dropped frames and hardware decoder. Compare with the platform player and installed external player. Verify a single-connection source, a parallel-capable source, MP4 with an index at the end, MKV, adaptive HLS and Dolby Vision with supported audio. Ensure manual refresh remains available and automatic metadata requests yield between network calls while viewing.

Engineering targets for compatible content:

| Operation | Target |
| --- | --- |
| Movie startup after pressing Play | < 1000 ms |
| Preloaded movie startup | < 500 ms |
| Seek recovery | < 1000 ms |
| Live channel switching | < 1000 ms |
| Preloaded next episode | < 500 ms |
| 4K | Sustained hardware decoding without recurring stalls |

These are acceptance targets for on-device measurement. They are not established benchmark results.

## Build from source

Use JDK 25 and Android SDK 37. From this branch run

```sh
git submodule update --init --recursive
./gradlew :app:assembleStandardDebug
cd OwnTV_Core
./gradlew :player-core:testDebugUnitTest
```

On Windows use `gradlew.bat`. The standard APK targets ARM and ARM64. The submodule pins the player revision. Leave `owntv.corePath` unset unless testing another checkout.
