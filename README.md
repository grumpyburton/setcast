# SetCast

![SetCast banner: a record, level meters and signal arcs](branding/setcast-banner-readme.jpg)

Stream DJ sets from an Android phone or tablet to Mixcloud Live, or any RTMP server. Needs Android 10 or later.

![SetCast on a tablet during a set, with level meters, the picture and a tracklist](exports/manual/v0.1.0/screenshots/tablet-18-marked.png)

**Status:** version 0.1.0, an early personal project. It has streamed a 4-hour set from a Galaxy Tab S8+ with a USB mixer. There's no download yet, so you need to [build it](#building). SetCast isn't affiliated with Mixcloud or YouTube.

## Going live
1. Copy your stream key from mixcloud.com/live (needs a Mixcloud Pro account).
2. Paste it under **Servers > Mixcloud** and tap Save.
3. Choose audio and picture, and set the gain so the meters peak near the top of the green.
4. Slide the crossfader right. To end, pull it left and hold for 1.5 seconds.

Defaults: `rtmp://rtmp.mixcloud.com/broadcast`, 1280x720 at 30 fps, 2500 kbps H.264, 320 kbps AAC at 48 kHz stereo.

New to SetCast? Read the [user guide](exports/manual/v0.1.0/SetCast-User-Guide-v0.1.0.pdf), or open **Help** in the app.

## What it does
- **Audio:** USB mixer or interface (with channel pairs if Android reports more than two), wired input, built-in mic, or another app.
- **Picture:** camera, artwork, USB camera or a YouTube video, with a title and logo overlay.
- **Several servers at once.** One failing doesn't affect the others.
- **Reconnects** by itself, and lowers picture quality on slow networks while audio stays at full bitrate.
- **Recordings** go to `Movies/SetCast` as MP4. If the app is killed mid-set, the file is recovered on the next launch.
- **Tracklist:** tap Mark track, name tracks later, share as text or a cue sheet.
- **Saves battery:** the preview pauses after 5 minutes without a touch when you aren't live or recording. Tap to resume.

## Your stream keys
Keys and passwords are encrypted on the device and left out of Android backups. They're only sent to the server you stream to. Plain `rtmp://` isn't encrypted on the network, and that includes the Mixcloud default. Use `rtmps://` for servers that support it.

## Limits
- Another app can refuse audio capture, which gives silence. Capture also ends if the device locks, so the screen stays on.
- YouTube plays muted in its own embedded player, so ads can appear and some videos refuse to play. Only stream videos you have permission to use.
- USB camera is experimental. Using it with USB audio needs a powered hub.
- Recordings share the stream's encoder, so a slow network lowers their picture quality too.

## Building
Needs JDK 21 and Android SDK platform 37.0.

```
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleRelease   # app/build/outputs/apk/release/app-release.apk
```

- **Use release builds with real stream keys.** The RTMP library logs publish commands, including the key. Release builds strip that; debug builds don't.
- Release is signed with your computer's debug key, for installing it yourself. Set up your own signing key before sharing an APK.
- The YouTube link is filled in with a public Sydney Harbour live stream. Change `DEFAULT_YOUTUBE_LINK` in `data/Models.kt` to use another.
- Debug builds include a stereo test tone (1000 Hz left, 440 Hz right):
  `adb shell am broadcast -n app.setcast/.ToneReceiver --ei seconds 30`

## Help and manual
The **Help** tab is `ui/HelpScreen.kt`, with pictures in `res/drawable-nodpi` (phone) and `res/drawable-sw600dp-nodpi` (tablet). The user guide is in `exports/manual`. Update both when a label or step changes.

## Code map
`stream/` engine, service and reconnect rules · `audio/` capture, limiter, meters · `video/` picture sources and overlay · `record/` recording and MP4 conversion · `data/` settings and encrypted keys · `ui/` screens (all colours and type in `Theme.kt`) · `branding/` original logo and banner

## Licence
Apache 2.0 with the Commons Clause; see [LICENSE](LICENSE). In short:
- You can use, change and share SetCast for free, including at paid gigs and on monetised streams.
- You can't sell it, or sell a product or service whose value comes entirely or substantially from it, without permission. To ask, open an issue.

The `LICENSE` file is what counts if this summary differs.

### Libraries

SetCast uses RootEncoder and UVCAndroid (both Apache 2.0). UVCAndroid's compiled libraries include libusb (LGPL 2.1), libuvc (BSD), libjpeg-turbo and libyuv. This repository doesn't contain them, but an APK does, so include their licence notices and meet the LGPL's terms before sharing one.
