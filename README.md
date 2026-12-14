*This app was made with AI (Claude by Anthropic).*

# TapClip

An Android app for cutting a long video into clips while you watch it.

1. Choose a video (or share one to TapClip from your gallery).
2. It plays. Tap **START** when something good begins and **STOP** when it ends. The video keeps playing.
3. Mark as many clips as you like. Tap **Clips** to see them or delete a mistake.
4. When the video ends, every clip is saved as its own file in `Movies/TapClip/<video name + date>/` (`Clip-01.mp4`, `Clip-02.mp4`, …).

Pressing Back while watching lets you cut the clips you have so far, discard them, or keep watching.

## Settings

- **Start clip early** (0–10 s, default 3 s): each clip begins this many seconds before your START tap.
- **Keep going after Stop** (0–10 s, default 0 s): each clip ends this many seconds after your STOP tap.

## How cutting works

Clips are cut losslessly (no re-encoding), so it is fast and keeps the original quality. Because of this, a clip starts at the nearest keyframe at or before the chosen start, which can be up to a second or two earlier.

## Install

Download `TapClip-<version>.apk` from [Releases](../../releases) and open it on your phone. Android 8.0 or newer.

## Build

Every push to `main` builds the APK with GitHub Actions and publishes it as a Release named after the version in `app/build.gradle.kts`.
