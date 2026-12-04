# Quest Dev Tools

Developer switches Meta Quest hides, from inside the headset:

- **Wireless debugging** on or off, with the headset's `ip:port` to connect to and a button to copy it. It can also listen on the fixed port 5555, and turn either on again after a restart.
- **Proximity sensor** off, so the display stays on while the headset sits on the desk.
- **Boundary** paused.
- **Performance**: refresh rate, CPU and GPU levels, eye resolution and foveation, optionally set again after a restart.
- **App profiles**: performance settings saved for one app, set when you start it from the app.
- **Casting and recording**: capture size, bitrate and frame rate, plus screenshots and recordings.
- **Apps**: install APKs from Downloads, and grant permissions such as `WRITE_SECURE_SETTINGS` to other apps.
- **Logs**: read the recent log, or save it or a full bug report to Downloads.
- **Hidden settings**: open Android settings pages that Quest's menus hide.
- **Headset status**: battery, temperatures and controllers.
- **Updates** from this repository's releases, installed from inside the app.

Everything after wireless debugging needs headset access (see Setup).

## Setup (once, over USB)

1. Enable developer mode on the headset and allow USB debugging from your computer (tick **Always allow from this computer**).
2. Install the APK from [Releases](../../releases) and grant the permission it needs to change the setting:

   ```
   adb install QuestDevTools-2.0.apk
   adb shell pm grant dev.questadb android.permission.WRITE_SECURE_SETTINGS
   ```

3. For everything else, the app also needs headset access, which runs adb commands on the headset itself. Run this, then tap **Set up headset access** in the app and choose **Allow** on the headset's prompt:

   ```
   adb tcpip 5555
   ```

The permission and the access survive reboots, so the cable isn't needed again.

## Use

1. Open **Quest Dev Tools** (in the library under Unknown Sources) and turn **Wireless debugging** on.
2. The first time on a network, the headset asks to allow wireless debugging there. Tick **Always allow on this network**.
3. Connect from the computer with the address the app shows:

   ```
   adb connect 192.168.1.23:41235
   ```

   Or find it without reading the headset: `adb mdns services` lists it as `_adb-tls-connect._tcp`.

## Notes

- No pairing code is needed. Quest has no pairing screen, but a computer that was allowed once over USB can connect directly.
- The port changes every time wireless debugging is turned on.
- Wireless debugging turns itself off when the headset restarts or changes network. Open the app and turn it on again.
- Headset access works while wireless debugging is on or port 5555 is open.
- The proximity sensor, boundary, performance and capture settings all reset when the headset restarts, unless you choose to set them again.
- Performance and capture settings apply to apps started after the change.
- Version 1.0 has no updater. Install 2.0 over it once by hand; the permission grant carries over.

## Releasing

Raise `versionCode` and `versionName` in `app/build.gradle`, then run `./release.sh`. It builds the signed APK and publishes it as release `v<versionName>`, which installed copies offer as an update. Updates must be signed with the same key as the installed app.

## License

MIT. See [LICENSE](LICENSE).
