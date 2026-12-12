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

## What to test

Start with **Fast start + deep buffer**. Compare the same troublesome channel at the same quality for ten minutes in each player. Note the time to first picture, number of pauses, longest pause and whether playback recovers. Try a film separately.

* After a live interruption, both engines target four seconds of playable media on Balanced. With pre-buffer off, ExoPlayer targets 350 ms of media to start live TV and 750 ms for films. These are buffer thresholds, not promises about opening time. Shorter live buffers limit the wait, and explicit pre-buffer choices take precedence.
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
