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

## Playback and storage in 1.0.6

Open Stream info during playback for startup and stall timings. ExoPlayer measures the first rendered frame. MPV uses the first positive playback clock reading, which is less precise. The player remembers successful engine choices for up to 64 titles during a session. Manual pins, playlist overrides and engine-only choices take priority.

Timeline thumbnails use up to 30 frames sampled from scenes already watched. They are held in memory. Movie and next-episode preparation now resolves the host without requesting video bytes. This avoids competing with Play for a connection. ExoPlayer checks the first response for HLS and DASH hints and can rebuild the source on a format error. For eligible unrecognized streams with no custom headers, ExoPlayer and MPV can retry with a browser-style user agent. Enable at least one reconnect attempt to allow recovery.

The artwork disk cache is capped at 48 MiB. Playlist databases, recordings and offline downloads use additional space.

## What to test

Start with **Fast start + deep buffer**. Compare the same troublesome channel at the same quality for ten minutes in each player. Note the time to first picture, number of pauses, longest pause and whether playback recovers. Try a film separately.

* After a live interruption, both engines target four seconds of playable media on Balanced. With pre-buffer off, ExoPlayer targets 350 ms of media to start live TV and 400 ms for films. Actual opening time also includes reading the file and starting the decoder. Shorter live buffers limit the wait, and explicit pre-buffer choices take precedence.
* ExoPlayer gives an incoming response one chance to refill. Further delays to a reconnect require the playable buffer to grow.
* mpv checks for a frozen clock even on the first frame. It also waits for three seconds of media after a film underrun on Auto.

Longer refills can lengthen an individual pause. If short pauses continue, try **Stable** live latency and a **5 second** pre-buffer. A sustained bandwidth shortfall or provider outage can still interrupt playback.

## Build from source

Use JDK 25 and Android SDK 37. From this branch run

```sh
git submodule update --init --recursive
./gradlew :app:assembleStandardDebug
cd OwnTV_Core
./gradlew :player-core:testDebugUnitTest
```

On Windows use `gradlew.bat`. The standard APK targets ARM and ARM64. The submodule pins the player revision. Leave `owntv.corePath` unset unless testing another checkout.
