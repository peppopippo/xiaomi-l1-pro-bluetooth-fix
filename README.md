# Xiaomi Smart Projector L1 Pro: Bluetooth soundbar not reconnecting after standby: root cause and fix

**Fix for:** the Xiaomi Smart Projector L1 Pro (FORMOVIE `C045RGN`, Google TV, Android 14, MediaTek `m7332`) not reconnecting to a Bluetooth soundbar, speaker or headphones after waking from standby, where the *Connect* button sometimes does nothing, even after power-cycling the speaker.

> Short version: the projector's Bluetooth stack crashes at wake-up, and a one-shot vendor reconnect then leaves the speaker's A2DP policy stuck at *forbidden*. A small on-device watcher (this repo) re-applies the policy and reconnects within ~2 seconds, with no root and no computer needed. The underlying bug report for Xiaomi / FORMOVIE / MediaTek / Android is in [BUG_REPORT.md](BUG_REPORT.md).

## For developers: the root cause in one screen

```
Device   : Xiaomi Smart Projector L1 Pro, FORMOVIE C045RGN (Brooke/tianshan), MediaTek m7332
Build    : Xiaomi/Brooke/tianshan:14/UKNV.260130.001/14809224:user/release-keys (Android 14, SDK 34)
BT stack : com.android.btservices Bluetooth@UKNV.260130.001, kernel driver btmtk (USB)

Crash    : com.android.bluetooth SIGABRT, thread bt_stack_manager, libbluetooth_jni.so
           bluetooth::hci::HciLayer::impl::handle_command_response<CommandStatusView>
           <- HciLayer::impl::on_command_status <- on_hci_event
Abort    : assertion 'waiting_command_ == op_code' failed -
             Waiting for 0x2043 (LE_EXTENDED_CREATE_CONNECTION), got 0xfcce (Unknown OpCode: 64718)
           (also 0x200e LE_CREATE_CONNECTION_CANCEL, 0x2011 LE_ADD_DEVICE_TO_FILTER_ACCEPT_LIST)
           assertion 'op_code == OpCode::NONE' failed - Received COMMAND_STATUS event with
             OpCode 0xfcce (Unknown OpCode: 64718) without a waiting command
Trigger  : suspend/resume, right after btmtk_usb_handle_entering_WoBLE_state / btmtk_usb_set_Woble_APCF
Effect   : com.mediatek.tv.service BluetoothReconnectService (single attempt on SCREEN_ON):
             setConnectionPolicy(dev, 100) -> "[Error] ... MSG_A2DP_CONNECT CONNECTION_POLICY_ALLOWED, Fail"
           A2DP getConnectionPolicy(dev) == 0 (FORBIDDEN) -> every later connect() is ignored
Fix      : as shell uid (holds BLUETOOTH_PRIVILEGED) via app_process:
             BluetoothA2dp.setConnectionPolicy(dev, 100); BluetoothA2dp.connect(dev)   (src/Reconnect.java)
```

Full write-up with log excerpts and suggested firmware/AOSP fixes: [BUG_REPORT.md](BUG_REPORT.md).

## Are you seeing this?

- After the projector wakes from standby, the soundbar does not connect, but a cold boot always works.
- *Settings → Remotes & Accessories → your soundbar → Connect* works most of the time, but sometimes does nothing at all.
- Power-cycling the soundbar and the projector doesn't help.
- `logcat` shows `Fatal signal 6 (SIGABRT)` in `com.android.bluetooth` with
  `assertion 'waiting_command_ == op_code' failed - Waiting for 0x2043 (LE_EXTENDED_CREATE_CONNECTION), got 0xfcce (Unknown OpCode: 64718)`.
- `BluetoothReconnectService: [Error] BluetoothReconnectService.MSG_A2DP_CONNECT CONNECTION_POLICY_ALLOWED, Fail` appears after wake.

If so, this is very likely the same problem. (Other FORMOVIE / Fengmi / Xiaomi Google TV devices on the same MediaTek platform may behave the same way; I have only tested the L1 Pro.)

## What is actually going wrong

1. At suspend/resume the MediaTek Bluetooth driver sets up wake-on-BLE (`btmtk_usb_set_Woble_APCF`). The controller/HAL then reports a command status for the **vendor opcode `0xFCCE`** that the host never sent, and Android's Bluetooth stack **aborts** on it (`HciLayer`: `waiting_command_ == op_code`). Sometimes it crash-loops about every 15 seconds while the projector is asleep.
2. On `SCREEN_ON`, the vendor service `com.mediatek.tv.service` (`BluetoothReconnectService`) tries **once** to run `setConnectionPolicy(soundbar, 100)` and connect. If that races a crash, it fails and is never retried.
3. The soundbar's **A2DP connection policy is left at `0` (forbidden)**, so every later connect request, including the Settings button, is ignored.

Full evidence and analysis: [BUG_REPORT.md](BUG_REPORT.md).

## The fix (no root)

A tiny watcher runs on the projector itself as the ADB **shell** user (which holds the privileged Bluetooth permission). When the screen turns on it sets the A2DP policy to *allowed* and connects, retrying up to 12 times to ride out stack crashes.

```
Termux:Boot ──> adb (localhost:5555) ──> watch.sh (shell uid, ~3 MB RAM)
                                              │  waits for `screen_toggled: 1`
                                              ▼
                              Reconnect.java via app_process
                              setConnectionPolicy(100) + connect()  (~2 s)
```

Verified on a real standby wake (connected in 1.5 s), against a deliberately forced stuck state, and across a cold reboot.

### Requirements

- Developer options on the projector, with **USB debugging ON**. This keeps `adbd` listening on port 5555 across reboots; Wireless debugging is not needed.
- A computer with `adb` for the one-time setup.
- [Termux](https://github.com/termux/termux-app) and [Termux:Boot](https://github.com/termux/termux-boot) sideloaded on the projector (Play Protect will warn; you must choose *Install anyway* during the install).

### Setup

See [INSTALL.md](INSTALL.md).

## Reporting status

| Where | Status | Link |
|---|---|---|
| Google TV in-device feedback (*Settings → Device Preferences → Home screen → Send feedback*, goes to Google) | Sent 2026-11-29 | n/a (no public link) |
| Xiaomi support (Singapore, email to service.sg@support.mi.com) | Sent 2026-11-29, awaiting ticket number | |
| Xiaomi Community | TODO | |
| FORMOVIE | TODO | |
| MediaTek (via Xiaomi/FORMOVIE) | TODO | |
| Android issue tracker (Bluetooth) | Filed 2026-11-29 | [591364022](https://issuetracker.google.com/issues/591364022) |
| Reddit r/GoogleTV | Posted 2026-11-29 | [thread](https://www.reddit.com/r/GoogleTV/comments/1y86qpt/fix_root_cause_xiaomi_smart_projector_l1_pro_wont/) |

If you hit the same bug, please add your device, build number and a crash excerpt as an issue here, and send the same report to Xiaomi. More reports from different units are what gets firmware fixed.

## Keywords

Xiaomi Smart Projector L1 Pro Bluetooth soundbar not connecting after standby, FORMOVIE C045RGN, Google TV projector Bluetooth does not auto reconnect, Android TV Bluetooth A2DP connection policy forbidden, `0xfcce` unknown opcode Bluetooth crash, `LE_EXTENDED_CREATE_CONNECTION` assertion `waiting_command_`, `BluetoothReconnectService` `CONNECTION_POLICY_ALLOWED` Fail, MediaTek `btmtk` WoBLE crash, Samsung soundbar won't reconnect to projector, adb shell `setConnectionPolicy`.

## License

MIT, see [LICENSE](LICENSE).
