# BabyMoni

[**Download Android APK (ARM64) / 下载安卓 APK（ARM64）**](https://github.com/iamKlufee/BabyMoni/releases/download/v0.1.7-preview.1/BabyMoni-0.1.7-arm64-v8a-debug.apk) · [v0.1.7 preview](https://github.com/iamKlufee/BabyMoni/releases/tag/v0.1.7-preview.1)

BabyMoni is an Android bedside monitor. Its main features are detecting sustained crying and repeated short calls, and checking whether a face is visible in the camera view. Audio and camera frames are processed on the device, and alerts can be sent by email.

BabyMoni 是一款 Android 床旁监控应用，主要在设备本地检测持续哭声、反复短叫，以及摄像头画面中是否能检测到宝宝的脸，并可通过邮件发送提醒。

**New in the v0.1.9 development build** · The optional **Face covering alert (experimental)** flags possible covering of the nose or mouth. It is off by default and has not been validated on infants. The APK linked above is the v0.1.7 preview.

**v0.1.9 开发版新增** · 可选的「口鼻遮挡预警（实验）」会提示疑似遮挡，默认关闭，尚未在婴儿场景验证。上方链接下载的是 v0.1.7 预览版。

## Screenshots

| Monitoring dashboard | Detection settings and email alerts |
| --- | --- |
| <img src="docs/screenshots/monitoring-dashboard.jpg" alt="BabyMoni home screen with a start button and detection controls" width="280"> | <img src="docs/screenshots/detection-and-email-alerts.jpg" alt="BabyMoni detection, cry calibration, and email alert controls" width="280"> |

## Why I built BabyMoni

I started BabyMoni after my daughter was born. I worried that she could suffocate if a blanket or loose clothing covered her face while she slept. I wanted an alert if her face stayed out of view, so I could go and check on her. I also work in my study while she sleeps in her crib, and I can’t always hear her cry or call out when she wakes up. That’s why I added crying and short-call detection with email alerts. I wanted to put a spare Android phone to use, with both kinds of detection running on the device.

## Device requirements / 设备要求

| English | 简体中文 |
| --- | --- |
| **Android version** · Android 8.0 (API 26) or later. | **系统版本** · Android 8.0（API 26）或以上。 |
| **APK** · Use `arm64-v8a` for phones with 64-bit ARM Android, or `x86_64` for an x86-64 Android emulator. Both builds require a 64-bit Android system. | **安装包** · 运行 64 位 ARM Android 的手机选 `arm64-v8a`，x86-64 安卓模拟器选 `x86_64`。两个安装包均要求 64 位 Android 系统。 |
| **Hardware and network** · Face detection uses a rear camera. Cry and short-call detection use a microphone. Sending email alerts requires an internet connection. | **硬件和网络** · 面部监测需要后置摄像头，哭声和短叫监测需要麦克风，发送邮件提醒需要联网。 |
| **16 KB memory pages** · The current APK includes 4 KB-aligned native libraries. Compatibility on devices using 16 KB pages remains unverified. [Android compatibility guide](https://developer.android.com/guide/practices/page-sizes) | **16 KB 内存页** · 当前 APK 的原生库按 4 KB 对齐，使用 16 KB 内存页的设备兼容性待验证。[Android 兼容说明](https://developer.android.com/guide/practices/page-sizes) |

## Use BabyMoni

1. Choose the detection options and grant microphone or camera access when prompted.
2. Open **Email settings**, configure a sender and recipient, and send a test email.
3. Tap **Start monitoring** and leave the monitoring screen open. Monitoring stops when the app leaves that screen.

Use **Language** to switch to English or Simplified Chinese, or follow the device language.

## Build

Use JDK 17 and Android SDK 34.

Save these runtime libraries under `android/app/libs/` using the filenames below.

| Local filename | Maven Central download |
| --- | --- |
| `opencv.aar` | [OpenCV 4.10.0](https://repo.maven.apache.org/maven2/org/opencv/opencv/4.10.0/opencv-4.10.0.aar) |
| `tensorflow-lite.aar` | [TensorFlow Lite 2.14.0](https://repo.maven.apache.org/maven2/org/tensorflow/tensorflow-lite/2.14.0/tensorflow-lite-2.14.0.aar) |
| `tensorflow-lite-api.aar` | [TensorFlow Lite API 2.14.0](https://repo.maven.apache.org/maven2/org/tensorflow/tensorflow-lite-api/2.14.0/tensorflow-lite-api-2.14.0.aar) |

Open `android/` in Android Studio or run these commands from the repository root with the SDK configured.

```sh
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Debug APKs are written to `android/app/build/outputs/apk/debug/`.

## Models and licenses

- **YAMNet v1**, credited to Google MediaPipe, provides audio classification under Apache 2.0. [Model card](https://huggingface.co/litert-community/MediaPipe-AudioClassifier-YAMNet) · [License](licenses/Apache-2.0.txt)
- **YuNet 2023mar** by Wei Wu, Hanyang Peng, and Shiqi Yu provides face detection. OpenCV Zoo distributes these weights under the MIT License. [Model card](https://huggingface.co/opencv/face_detection_yunet) · [License](licenses/YuNet-MIT.txt)
- **AudioSet**, by Google, provides the sound category names for YAMNet. Its ontology is licensed under CC BY-SA 4.0. [Attribution](licenses/AudioSet-NOTICE.txt)

In the app, open **About BabyMoni** to read the bundled license and attribution files.
