# BabyMoni – Android baby monitor with email alerts

[**Download Android APK (ARM64) / 下载安卓 APK（ARM64）**](https://github.com/iamKlufee/BabyMoni/releases/download/v0.1.9-preview.1/BabyMoni-0.1.9-arm64-v8a-debug.apk) · [v0.1.9 preview](https://github.com/iamKlufee/BabyMoni/releases/tag/v0.1.9-preview.1)

BabyMoni turns a spare Android phone into a baby monitor with email alerts. It detects sustained baby crying and repeated short calls, and checks whether a face is visible in the camera view. Audio and camera frames are processed on the phone. Alert emails contain the event and its time.

BabyMoni 可以把闲置安卓手机变成床旁婴儿监控器。它在本机检测持续哭声、反复短叫，以及宝宝的脸是否还在摄像头画面中，并可通过邮件发送事件和时间。

**New in the v0.1.9 preview** · The optional **Face covering alert (experimental)** flags possible covering of the nose or mouth. It is off by default and has not been validated on infants.

**v0.1.9 预览版新增** · 可选的「口鼻遮挡预警（实验）」会提示疑似遮挡，默认关闭，尚未在婴儿场景验证。

## Screenshots

| Monitoring dashboard | Detection settings and email alerts |
| --- | --- |
| <img src="docs/screenshots/monitoring-dashboard.jpg" alt="BabyMoni home screen with a start button and detection controls" width="280"> | <img src="docs/screenshots/detection-and-email-alerts.jpg" alt="BabyMoni detection, cry calibration, and email alert controls" width="280"> |

## Why I built BabyMoni

I started BabyMoni after my daughter was born. I worried that she could suffocate if a blanket or loose clothing covered her face while she slept. I wanted an alert if her face stayed out of view, so I could go and check on her. I also work in my study while she sleeps in her crib, and I can’t always hear her cry or call out when she wakes up. That’s why I added crying and short-call detection with email alerts. I wanted to put a spare Android phone to use, with both kinds of detection running on the device.

## Use a spare Android phone as a bedside monitor

If you're working in another room while your baby naps, leave an Android phone running BabyMoni and receive alerts in the email app or webmail you already use. You can turn on microphone monitoring, camera monitoring, or both. An old phone with a working camera or microphone can serve as the monitor.

## What BabyMoni detects

### Baby cry detection and short-call alerts

The microphone checks for sustained crying and repeated brief calls, with separate switches for the two alerts. The app shows the recent cry score and lets you adjust the crying threshold. Use **Calibrate with a cry recording** to try the detector on a recording saved on the phone. You can also add a background sample to check whether common room noise triggers a false alert.

### Face visibility in the camera view

The rear camera checks whether it can see a face and shows a detection box in the preview. If a face stays out of view, BabyMoni can send an alert to prompt you to check in person. Face visibility describes what the camera can see in the current view.

### Experimental face covering alerts

In the v0.1.9 APK, the optional **Face covering alert** estimates whether part of the nose or mouth area may be covered. Face visibility and face covering are separate checks. The camera can still locate a face when part of it is covered. The experimental check can show an uncertain result when the face is hard to see. To try it, pause monitoring, enable **Face detection** and **Face covering alert**, then start monitoring again.

## Email alerts and on-device processing

The phone analyzes the camera frames and microphone audio locally. For email delivery, configure a sending account and the address that should receive alerts. BabyMoni includes presets for Gmail, Yahoo Mail, iCloud Mail, NetEase 163 and 126, and QQ Mail, plus a custom SMTP option. Use **Send a test email** to check delivery before enabling automatic alerts.

The monitoring phone needs internet access to send email. Wi-Fi is sufficient for a spare phone without a cellular plan. The device that receives the email can use a different network. You can still use the local detection screen without configuring email.

## Device requirements / 设备要求

| English | 简体中文 |
| --- | --- |
| **Android version** · Android 8.0 (API 26) or later. | **系统版本** · Android 8.0（API 26）或以上。 |
| **APK** · Use `arm64-v8a` for phones with 64-bit ARM Android, or `x86_64` for an x86-64 Android emulator. Both builds require a 64-bit Android system. | **安装包** · 运行 64 位 ARM Android 的手机选 `arm64-v8a`，x86-64 安卓模拟器选 `x86_64`。两个安装包均要求 64 位 Android 系统。 |
| **Hardware and network** · Face detection uses a rear camera. Cry and short-call detection use a microphone. Sending email alerts requires an internet connection. | **硬件和网络** · 面部监测需要后置摄像头，哭声和短叫监测需要麦克风，发送邮件提醒需要联网。 |
| **16 KB memory pages** · The current APK includes 4 KB-aligned native libraries. Compatibility on devices using 16 KB pages remains unverified. [Android compatibility guide](https://developer.android.com/guide/practices/page-sizes) | **16 KB 内存页** · 当前 APK 的原生库按 4 KB 对齐，使用 16 KB 内存页的设备兼容性待验证。[Android 兼容说明](https://developer.android.com/guide/practices/page-sizes) |

## Set up BabyMoni on an Android phone

1. Install the ARM64 preview APK on the Android phone you want to reuse.
2. Choose which detection features to run. Grant microphone and camera permissions for the features you turn on when Android prompts you.
3. To receive alerts off the monitoring phone, open **Email settings**, configure your sender and recipient, and send a test email. Turn on automatic alerts after confirming it arrives.
4. Tap **Start monitoring** and leave BabyMoni visible. The app keeps the screen awake while it is open and stops monitoring when it goes into the background.

Use **Language** to switch to English or Simplified Chinese, or follow the device language.

## Build

Use JDK 17 and Android SDK 34. The public source builds the core monitoring features. The v0.1.9 preview APK linked above includes the experimental face covering check.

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

## On-device models and licenses

- **YAMNet v1**, credited to Google MediaPipe, provides audio classification under Apache 2.0. [Model card](https://huggingface.co/litert-community/MediaPipe-AudioClassifier-YAMNet) · [License](licenses/Apache-2.0.txt)
- **YuNet 2023mar** by Wei Wu, Hanyang Peng, and Shiqi Yu provides face detection. OpenCV Zoo distributes these weights under the MIT License. [Model card](https://huggingface.co/opencv/face_detection_yunet) · [License](licenses/YuNet-MIT.txt)
- **FaceOcc v1.0.0** estimates which parts of a face are visible for the experimental covering alert in the v0.1.9 preview APK. The APK bundles the checkpoint's MIT license and attribution. [Model card](https://huggingface.co/mertakin/FaceOcc)
- **AudioSet**, by Google, provides the sound category names for YAMNet. Its ontology is licensed under CC BY-SA 4.0. [Attribution](licenses/AudioSet-NOTICE.txt)

In the app, open **About BabyMoni** to read the bundled license and attribution files.

## Feedback and device compatibility

If you try BabyMoni on another Android phone, share your phone model, Android version, and which detection features you used. A short description of the room lighting or background noise can help explain a missed or unexpected alert. [Report a problem or suggest an improvement](https://github.com/iamKlufee/BabyMoni/issues)
