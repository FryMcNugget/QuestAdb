# Quest ADB

Turn on wireless ADB on a Meta Quest from inside the headset, without a USB cable, and see the address to connect to.

Quest hides Android's Wireless debugging screen. This app switches it on and shows the headset's `ip:port`, with a button to copy it.

## Setup (once, over USB)

1. Enable developer mode on the headset and allow USB debugging from your computer (tick **Always allow from this computer**).
2. Install the APK from [Releases](../../releases) and grant the permission it needs to change the setting:

   ```
   adb install QuestAdb-1.0.apk
   adb shell pm grant dev.questadb android.permission.WRITE_SECURE_SETTINGS
   ```

The permission survives reboots, so the cable isn't needed again.

## Use

1. Open **Quest ADB** (in the library under Unknown Sources) and tap **Turn wireless debugging on**.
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

## License

MIT. See [LICENSE](LICENSE).
