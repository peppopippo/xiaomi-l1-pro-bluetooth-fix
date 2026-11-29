# Install

Everything below is done once. You need `adb` on a computer and a USB or network connection to the projector.

> **Security note.** This uses USB debugging and two sideloaded apps (Termux, Termux:Boot). Play Protect will flag them because they are unsigned-by-Google GitHub debug builds; only continue if you accept that. Termux and Termux:Boot are open source (https://github.com/termux). Download them from the GitHub releases page and verify the published SHA-256.

## 1. Enable debugging on the projector
Settings → Device Preferences → About → tap *Android TV OS build* 7 times → back → Developer options → **USB debugging: ON**. (Wireless debugging is *not* required: USB debugging keeps `adbd` on TCP 5555 across reboots on this model.) Connect from the computer: `adb connect <projector-ip>:5555` and accept the prompt with *Always allow*.

## 2. Build and push the helper
You need a JDK (17) and `d8` (from Google's `r8.jar`), no `android.jar` required (the helper uses reflection).

```sh
javac -d out src/Reconnect.java
java -cp r8.jar com.android.tools.r8.D8 --min-api 34 --lib $JAVA_HOME --output dex out/Reconnect*.class
adb push dex/classes.dex /data/local/tmp/reconnect.dex
adb push device/watch.sh /data/local/tmp/watch.sh && adb shell chmod 755 /data/local/tmp/watch.sh
adb shell 'echo AA:BB:CC:DD:EE:FF > /data/local/tmp/soundbar.addr'    # your soundbar's Bluetooth address
```

Test the fix by hand (reproduces the stuck state, then repairs it):

```sh
adb shell 'CLASSPATH=/data/local/tmp/reconnect.dex app_process /system/bin Reconnect break   AA:BB:CC:DD:EE:FF'
adb shell 'CLASSPATH=/data/local/tmp/reconnect.dex app_process /system/bin Reconnect connect AA:BB:CC:DD:EE:FF'
```

## 3. Termux and Termux:Boot
1. `adb install` the Termux (matching your CPU, `armeabi-v7a` on this model) and Termux:Boot APKs. Choose *Install anyway* when Play Protect asks, **while the install is running**.
2. Launch Termux once (`adb shell am start -n com.termux/.app.TermuxActivity`), wait for it to finish unpacking, then launch Termux:Boot once (`adb shell am start -n com.termux.boot/.BootActivity`).
3. Install `adb` inside Termux and upgrade its C++ runtime: `pkg install android-tools` then `apt-get install --only-upgrade libc++`.
4. Put the boot script in place:
   `adb shell 'run-as com.termux sh -c "mkdir -p files/home/.termux/boot && cat > files/home/.termux/boot/start-watcher.sh && chmod 700 files/home/.termux/boot/start-watcher.sh"' < device/termux-boot.sh`
5. Authorise Termux's own adb key: run `adb connect 127.0.0.1:5555` inside Termux and accept *Always allow* on the projector.
6. Reboot the projector. About 1.5 minutes after boot `/data/local/tmp/reconnect.log` should show `watcher started`.

## Troubleshooting
- Log: `adb shell cat /data/local/tmp/reconnect.log`.
- No `watcher started` after boot: open Termux:Boot once more, and exclude Termux from battery optimisation if your build has such a setting.
- Android can revoke an unused ADB authorisation after 7 days; the supervisor loop uses it every minute so it stays fresh.
