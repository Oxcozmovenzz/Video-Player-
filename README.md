# TwinPlay

Play two videos at the same time and compare them. Video and audio stay in sync.

## Features
- Layouts: side by side, stacked, wipe (drag the divider), flip (tap to switch A/B)
- One timeline, one play button; if either video buffers, both wait
- Sync engine: the audible video is the master, the other is nudged (up to 5 % speed) or re-seeked if it drifts
- Offset control for B (±1 / 10 / 100 ms) to line up clips that start at different moments
- Frame stepping, speed 0.25x to 2x, loop, audio A / B / both / muted
- Pinch to zoom both videos together (double-tap resets)

## Build
Push to `main`. GitHub Actions builds the APK and attaches it to a new Release
(`Releases` page, tap `TwinPlay.apk` on your phone). Builds are signed with the
key in `app/twinplay.keystore`, so each new build installs over the old one.

Local build: `gradle :app:assembleRelease` (needs the Android SDK).
