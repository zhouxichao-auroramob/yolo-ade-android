# YOLO ADE for Android

The Android companion to [YOLO ADE](https://github.com/zhouxichao-auroramob/yolo-ade), a macOS app for running Claude Code, Codex and Gemini agents side by side. The agents keep running on your Mac; the phone shows what they are doing and lets you answer.

The interface is in Simplified Chinese.

## What it does

- Lists every project and task, and marks which ones are working or waiting for you.
- Opens a conversation, sends messages, pictures and files, and interrupts a running turn.
- Turns the choices an agent offers into buttons.
- Takes voice input.
- Opens HTML reports, laid out for the phone's width.
- Notifies you when a task needs you or finishes a turn (can be turned off).
- Tells you about new versions and installs them after you confirm.

## Install

Download the [APK](https://zhouxichao-auroramob.github.io/yolo-ade/dl/YOLO-ADE-android.apk) (Android 9 or later). In YOLO ADE on the Mac, open 多设备 and generate a QR code, then scan it from the phone.

## Build

Needs JDK 17 and Android SDK 36.

```sh
./gradlew testDebugUnitTest assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/`. It is signed with your own debug key, so it can't be installed over the published one: uninstall that first.

## How it connects

The phone and the Mac each open a TLS connection to a relay server, which matches them by account and passes data between them. Inside that connection they use a second TLS session of their own. The phone pins the Mac's certificate: from the QR code when you scan, or on first connection when you sign in by email. The relay only forwards the encrypted data.

The app uses the relay at `ade.apitonx.com`. Its server code is not in this repository. The address is set in `Bridge.kt`, and its certificate is `app/src/main/res/raw/cloud.der`.

## Code

Kotlin and Jetpack Compose, all under `app/src/main/java/dev/yoloade/mobile/`:

| File | What it holds |
|---|---|
| `Bridge.kt` | Sign-in, the relay connection and requests to the Mac |
| `MobileState.kt` | App state |
| `MainActivity.kt` | Home, conversation and settings screens |
| `ActionCards.kt`, `TodoParser.kt` | Cards for questions and choices |
| `MessageFormat.kt`, `MarkdownWidgets.kt` | Rendering messages |
| `VoiceInput.kt`, `VoiceBrain.kt` | Voice input |
| `NotifyService.kt` | Background notifications |
| `AppUpdate.kt` | Updates |

## License

[MIT](LICENSE)
