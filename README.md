# Drive Guard — Android app

Phone app that **controls** the Drive Guard driver drowsiness monitor
(Raspberry Pi + OpenMV camera) through **Firebase**: start / stop the monitoring
system and check its operational status — from anywhere with internet. Also shows the driver status live and alerts
with an animated pop-up, notification, sound and vibration.
The camera stays a separate hardware part on the Pi.

**APK:** `DriveGuard.apk` (in this folder, ~55 KB, Android 7.0+)

## Features

| | |
|---|---|
| **System control** | **▶ Start system / ⏹ Stop system** (Firebase, PIN-protected). Shows Running / Stopped / Starting / Stopping / Pi offline, uptime, fps, Pi temperature, boot checks (Camera, Face AI, Cloud, Buzzer). Stop asks for confirmation. |
| **Live** | Big animated status circle: pulses red on danger, amber on warnings, breathes green when OK. Cards for driver present / camera connected / last update. Today's alert counts. |
| **Alert pop-up** | Full-screen animated card (pops in, emoji shakes) with "I'm awake" button. Closes by itself when the driver is OK again. |
| **Notifications** | Heads-up phone notification with sound + strong vibration for every alert — also when the app is in the background. |
| **Background** | Keeps watching while the app is closed (quiet "Drive Guard is watching" notification). Can be switched off. |
| **History** | Every status change with time (phone + Pi), grouped by day, today's statistics, clear button. Stored on the phone. |
| **Settings** | System PIN, turn pop-up / notification / vibration / background on or off, **Test alert** button, cloud connection status (read-only — the Firebase address is built in and can't be changed by mistake). |
| **Firebase only** | Reads `/alert` (driver) and `/system` (Pi state + 10 s heartbeat), writes `/control` (start / stop). No local network needed. |
| **Robust** | Auto-reconnect with back-off, dead-connection detection, clear states (Live / Reconnecting / No access / Pi offline). Every network or data error is caught — it can't crash the app. |

## Status shown

| Firebase `alert/status` | App | Level |
|---|---|---|
| `OK` | 🙂 Driver OK | ok (green) |
| `EYES CLOSED` | 😴 Eyes Closed! | danger (red) |
| `HEAD NOD` | 😪 Head Nodding! | danger |
| `DROWSY` | 💤 Drowsy Driver! | danger |
| `LOOKING AWAY` | 👀 Looking Away | warning (amber) |
| `HEAD TILT` | 🙃 Head Tilted | warning |
| `YAWNING` | 🥱 Yawning | warning |
| `NO DRIVER` | 🚫 No Driver | idle (blue) |
| `WAITING` | 🔍 Waiting for Driver | idle |
| `OFF` | 🔌 System Off | offline (grey) |
| `NO CAMERA` | 📷 Camera Disconnected | danger |

Danger and warning statuses trigger the pop-up + notification.

## 1. Firebase rules (one time — required)

Firebase console -> **Realtime Database** -> **Rules** -> replace everything with
this -> **Publish**:

```json
{
  "rules": {
    ".read": false,
    ".write": false,
    "alert":  { ".read": true },
    "system": { ".read": true },
    "control": {
      ".write": "newData.exists() && newData.child('pin').val() === root.child('config/pin').val()",
      ".validate": "newData.hasChildren(['command', 'pin', 'time']) && (newData.child('command').val() === 'start' || newData.child('command').val() === 'stop')"
    }
  }
}
```

- `alert`, `system`: anyone can read the status
- `control`: a Start / Stop is accepted only with the right PIN (Firebase
  compares it with `/config/pin`, which the Pi writes and nobody can read)
- everything else stays locked; the Pi writes with its database secret

## 2. PIN

App **Settings -> System control**: PIN `1234` = `[control] pin` in the Pi's
`config.toml`. Change it in both places (then on the Pi:
`sudo systemctl restart driveguard`).

## 3. Install on the phone

**USB cable:** enable *Developer options -> USB debugging* on the phone, connect it, then:

```sh
./build.sh install
```

**Or copy the file:** send `DriveGuard.apk` to the phone (USB, Bluetooth,
WhatsApp, Drive ...), open it, allow *Install unknown apps* when asked.

First start: allow notifications. Use **Settings -> Test alert** to see the
pop-up and notification without the Pi.

## 4. Build

```sh
./build.sh              # -> DriveGuard.apk
./build.sh install      # build + install on a USB-connected phone
```

In VS Code: **Ctrl+Shift+B** = Build APK. Other tasks (Terminal -> Run Task):
*Build + install on phone*, *Show phone log*.

Needs: JDK 17+ (`javac`), Android SDK in `~/Android/Sdk` with
`platforms/android-36`, `build-tools/37.0.0`, `platform-tools`.
No Gradle and no extra libraries — plain Android framework, so the build is
fast and the APK tiny. Signing key is created in `keystore/` on the first build;
keep it to install updates over the old app.

## Project layout

| Path | What |
|---|---|
| `build.sh` | Build script (aapt2 -> javac -> d8 -> zipalign -> apksigner) |
| `app/AndroidManifest.xml` | App, permissions, background service |
| `app/src/.../MainActivity.java` | Screens: Live, History, Settings, alert pop-up |
| `app/src/.../StatusOrbView.java` | Animated status circle |
| `app/src/.../SystemControl.java` | Pi control via Firebase: `/system` state + heartbeat, `/control` start / stop with PIN |
| `app/src/.../FirebaseStream.java` | Firebase live connection (REST streaming, auto-reconnect) |
| `app/src/.../Monitor.java` | App state, history, alert triggering |
| `app/src/.../MonitorService.java` | Background watching |
| `app/src/.../AlertNotifier.java` | Notifications, sound, vibration |
| `app/src/.../StatusInfo.java` | Status codes -> title, emoji, color, level |
| `app/src/.../Prefs.java` | Settings + history storage |
| `app/res/` | Layouts, colors, theme, icons |

## Customize

- **Colors:** `app/res/values/colors.xml`
- **Status texts / emoji / levels:** `StatusInfo.java`
- **Vibration pattern:** `AlertNotifier.java` (`VIBRATION`)
- **Firebase address:** `Prefs.java` (`DEFAULT_URL`), then rebuild — it is not editable in the app on purpose
- After changes: `./build.sh` (bump `VERSION_CODE` in `build.sh` for updates)

## Troubleshooting

| Problem | Fix |
|---|---|
| **No access** / command refused | Publish the Firebase rules above; PIN in Settings must match `[control] pin` on the Pi |
| **Pi offline** | Pi switched on and online? On the Pi: `systemctl status driveguard` |
| Start pressed, nothing happens | After 25 s the app says "No answer from the Pi" — check the Pi's internet |
| Chip shows **Reconnecting** | Phone has no internet — it reconnects by itself |
| No notifications | Allow notifications for Drive Guard in phone settings |
| No alerts when app is closed | Settings -> *Keep watching in background* on; some phones (Xiaomi, Oppo, ...) also need *Battery -> No restrictions* for the app |
| "App not installed" on update | The signing key changed — uninstall the old app first |
| Crash / error details | VS Code task *Show phone log* with the phone on USB |
