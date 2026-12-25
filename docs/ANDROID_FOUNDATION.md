# Android foundation — 0.1.0

## Build environment

- Android Studio with Android SDK Platform 35
- JDK 17
- Gradle 8.10.2
- Android Gradle Plugin 8.8.2
- Kotlin 2.0.21
- Minimum Android API 26

Open the repository root in Android Studio and sync Gradle. The first build needs the Android SDK and build dependencies on the development workstation. The app itself has no Internet permission.

## Current scope

- Kotlin + Jetpack Compose application shell.
- Android Storage Access Framework audio picker for audio/*.
- Displays selected file name and reported size.
- Provider-neutral local ASR contract with segment timestamps and model metadata.
- CI workflow builds the debug APK.

The current screen deliberately does not claim to transcribe audio. ASR execution stays disabled until a model/runtime has been reviewed and integrated.

## Privacy decisions

- No INTERNET permission.
- No broad storage permission.
- No analytics or crash-reporting SDK.
- No audio contents are read, copied, logged, or persisted in this foundation milestone.
- The selected URI is held only in in-memory UI state.

## Next implementation gate

Verify the official model/runtime source, license, Android ABI support, model size, Vietnamese accuracy, timestamp behavior, and compatibility with the target device before selecting the first model. Benchmark on the OnePlus 11 before locking the app to a single provider.
