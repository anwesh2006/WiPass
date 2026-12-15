# WiPass

Save a profile for each Wi‑Fi network that uses a captive portal. Android joins the wireless network. This app signs in to the web portal while monitoring is active.

## Set up a profile

1. Join the Wi‑Fi through Android Settings. If Android offers **Sign in to network**, open it to find the portal's HTTPS sign-in page URL.
2. In WiPass, select **New profile** and choose how to match the Wi‑Fi name.

   | Match | Pattern | Example |
   | --- | --- | --- |
   | Exact name | `K-VIT` | `K-VIT` |
   | Starts with | `Guest-` | `Guest-Lobby` |
   | Ends with | `-VIT` | `K-VIT`, `R-VIT` |
   | Contains | `Campus` | `East-Campus-Guest` |

3. Enter the trusted HTTPS login page, username, and password. Tap **Save profile**.
4. Tap **Start monitoring** and grant precise location access for Android's Wi‑Fi name lookup. Turn on Location in Android settings and allow notifications to see the monitoring status.
5. Use **Check now** to retry. **Stop monitoring** ends the foreground service. Saving or deleting a profile stops monitoring, so start it again after editing.

Rules are case-sensitive. An exact match wins. Otherwise, the longest matching pattern wins, with ties going to the first saved profile.

## Supported portals

The app supports standard username and password HTML forms with a same-origin HTTPS POST action. It discovers the field names, preserves hidden values such as CSRF tokens and keeps session cookies for the attempt. It checks internet access over the same Wi‑Fi after submitting. Profiles are encrypted with Android Keystore and stored on the device.

Use **Open Wi‑Fi settings** for HTTP-only sign-in pages, CAPTCHA, OTP, SSO, JavaScript-only forms, or terms-only splash pages. Some networks use a separate redirect host. When the detected redirect host differs from the saved portal host, the app prompts for manual sign-in. A Wi‑Fi passphrase belongs in Android Settings.

Monitoring starts from the app and stays active through an Android foreground service until stopped or ended by the system. Start it again after reboot. Android 12 and later are supported.

## Build

Open this directory in Android Studio with JDK 17 and Android SDK 35 installed, or run:

```sh
./gradlew assembleDebug
```

The debug APK is under `app/build/outputs/apk/debug/`.
