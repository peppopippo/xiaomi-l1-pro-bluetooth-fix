# Bug report: Bluetooth stack aborts on unsolicited vendor HCI event 0xFCCE around standby/wake, soundbar not reconnected and A2DP policy left FORBIDDEN

**Product:** Xiaomi Smart Projector L1 Pro (manufacturer FORMOVIE, model C045RGN, Google TV / Android 14)
**Build:** `Xiaomi/Brooke/tianshan:14/UKNV.260130.001/14809224:user/release-keys`
**Severity:** Medium. A paired Bluetooth soundbar is intermittently not reconnected after standby, with no sound until the user intervenes (and sometimes even manual "Connect" does nothing).
**Reproducibility:** Intermittent; frequent in daily use.

**Tracked upstream:** Android issue tracker [591364022](https://issuetracker.google.com/issues/591364022).

## Summary

After the projector wakes from standby, the soundbar often does not reconnect automatically. Pressing "Connect" in *Settings → Remotes & Accessories* works most of the time, but sometimes does nothing at all, even after a full power cycle of the soundbar.

Root cause analysis from `logcat` and `dumpsys` shows three linked defects:

1. **The Bluetooth stack (`com.android.bluetooth`) aborts (SIGABRT) around standby/wake** because the controller/HAL delivers a `COMMAND_STATUS` event for the **vendor opcode `0xFCCE`**, which the host never sent. Android's `HciLayer` asserts on any command-status whose opcode doesn't match the command it is waiting for.
2. **`com.mediatek.tv.service` (`BluetoothReconnectService`) makes a single reconnect attempt on `SCREEN_ON`**. If that attempt races a stack crash/restart, `setConnectionPolicy(<soundbar>, CONNECTION_POLICY_ALLOWED)` fails and is never retried.
3. **The soundbar's A2DP connection policy is then `0` (CONNECTION_POLICY_FORBIDDEN)**, so every later connect request (including the Settings "Connect" button) is silently ignored until something sets the policy back to 100.

## Environment

| | |
|---|---|
| Device | Xiaomi Smart Projector L1 Pro, model `C045RGN`, product `Brooke`, device `tianshan`, board/hardware `m7332` |
| Manufacturer | FORMOVIE (brand Xiaomi) |
| Android | 14 (SDK 34), security patch 2026-01-01 |
| Build | `UKNV.260130.001`, incremental `14809224`, user/release-keys |
| Kernel | `5.15.180++ #2 SMP PREEMPT Thu Jan 29 15:54:13 CST 2026` |
| Bluetooth module | `com.android.btservices` APEX, `Bluetooth@UKNV.260130.001` |
| BT driver | `btmtk` (MediaTek USB Bluetooth, log tags `btmtk_info`, `btmtk_usb_*`) |
| Bonded devices | Samsung soundbar (classic BR/EDR, A2DP), the LE remote "Bluetooth RC", two BR/EDR game controllers |

## Steps to reproduce

1. Pair a Bluetooth soundbar (A2DP). Confirm audio plays through it.
2. Put the projector into standby with the remote. Wait 30 seconds or longer.
3. Wake the projector with the remote.

**Expected:** the soundbar reconnects automatically within a few seconds.
**Actual:** frequently it does not. `mActiveDevice` is `null`, the soundbar shows "Disconnected", and sometimes "Connect" in Settings has no effect.

A cold boot (full power off, then on) always reconnects. The failure is specific to the standby/wake path.

## Evidence

### 1. Repeated Bluetooth stack aborts

`logcat -b crash` covering about 14 hours since the last boot (including overnight standby) contains 337 `Fatal signal 6 (SIGABRT)` entries. Of those, 320 are this signature (the other 17 are unrelated adbd restarts):

| Count | Abort message |
|---|---|
| 278 | `assertion 'waiting_command_ == op_code' failed - Waiting for 0x2043 (LE_EXTENDED_CREATE_CONNECTION), got 0xfcce (Unknown OpCode: 64718)` |
| 28 | `assertion 'op_code == OpCode::NONE' failed - Received COMMAND_STATUS event with OpCode 0xfcce (Unknown OpCode: 64718) without a waiting command(is the HAL sending commands, but not handling the events?)` |
| 14 | `assertion 'waiting_command_ == op_code' failed - Waiting for 0x200e (LE_CREATE_CONNECTION_CANCEL), got 0xfcce (Unknown OpCode: 64718)` |
| (seen in earlier logs) | `... Waiting for 0x2011 (LE_ADD_DEVICE_TO_FILTER_ACCEPT_LIST), got 0xfcce` |

The crashing thread is `bt_stack_manager` in `libbluetooth_jni.so`:
`bluetooth::hci::HciLayer::impl::handle_command_response<CommandStatusView>` ← `on_command_status` ← `on_hci_event`.

### 2. Crashes coincide with suspend/resume and WoBLE setup

Directly before the aborts the kernel driver logs the wake-on-BLE setup:

```
[btmtk_info] btmtk_usb_unify_woble_suspend
[btmtk_info] btmtk_usb_handle_entering_WoBLE_state: begin
[btmtk_info] btmtk_usb_set_Woble_APCF: woble_setting_apcf[0].length 42
[btmtk_info] Send woble_setting_apcf[0]  57 FD 27 06 00 0A 46 ...
```

and `mi_disp_EnterStrMode` / `Suspending console(s)` appear a second or two before each abort. On wake the abort typically lands within a second or two of `SCREEN_ON`.

### 3. Crash loop while in standby (example, 2026-11-28)

The stack aborted and restarted roughly every 15 seconds for about three minutes (21:47:20 to 21:50:30 local) with the screen off, i.e. 8 consecutive crashes. `dumpsys bluetooth_manager` shows `Enabled due to RESTARTED by android` for each.

### 4. The vendor reconnect attempt fails and is not retried

```
BluetoothReconnectService: acition=android.intent.action.SCREEN_ON
BluetoothReconnectService: MSG_A2DP_CONNECT mPowerManager.isInteractive(): true mBtAdapter.getState(): 12 ...
BluetoothReconnectService: getLastConnectedA2dpDevices device address = <soundbar>, isConnected=false
BluetoothReconnectService: Connect the last BT Device <soundbar>
BluetoothA2dp: setConnectionPolicy(<soundbar>, 100)
   (stack aborts and restarts about 1 second before this call)
BluetoothReconnectService: [Error] BluetoothReconnectService.MSG_A2DP_CONNECT CONNECTION_POLICY_ALLOWED, Fail
BluetoothReconnectService: mBTA2dpServiceConnection onServiceDisconnected
```

(from package `com.mediatek.tv.service`, class `com.mediatek.tv.agent.BluetoothReconnectService`). There is no retry after this failure.

### 5. Resulting stuck state

With the stack stable again, via the BluetoothA2dp profile proxy: `getConnectionPolicy(soundbar) == 0`, `getConnectionState == 0`, `getActiveDevice() == null`. The "Connect" action in TV Settings does not change the policy, and the connection never starts. I have not determined which component sets the policy to 0; it was 100 earlier the same day.

## Analysis

- The stack assumes every `COMMAND_STATUS` matches the command it is waiting on. A controller or HAL that emits unsolicited vendor command-status events (here opcode `0xFCCE`, apparently tied to WoBLE/APCF setup on suspend/resume) crashes it with a hard assertion.
- A related upstream change shows the same class of problem on MediaTek hardware: the Linux `btmtk` driver gained an event filter so that MediaTek vendor events (e.g. opcode `0xfc5d`) are not passed to the host stack ([lkml, 2026-04](https://lkml.rescloud.iu.edu/hypermail/linux/kernel/2604.1/06931.html)). That is a different opcode and path, but the same failure shape.
- The vendor reconnect service has no retry and no handling for the adapter restarting mid-call, which converts a transient crash into a persistent "forbidden" state.

## Suggested fixes

**Xiaomi / FORMOVIE / MediaTek (device firmware):**
1. Stop forwarding unsolicited vendor `COMMAND_STATUS` (`0xFCCE`) events to the host stack, or complete them inside the HAL/driver, especially during the WoBLE suspend/resume sequence.
2. In `BluetoothReconnectService`: retry `setConnectionPolicy` + `connect` with backoff, and re-run it when the adapter returns to `STATE_ON` after a restart.
3. Make sure a failed reconnect never leaves the A2DP policy at `CONNECTION_POLICY_FORBIDDEN`.

**Android (AOSP Bluetooth stack):**
- Handle `COMMAND_STATUS` for an unknown/unsolicited opcode defensively (log and drop) instead of aborting the whole Bluetooth process.

## Workaround

An on-device watcher (no root) detects the wake event and re-applies the A2DP policy and connection, retrying through crashes: `https://github.com/peppopippo/xiaomi-l1-pro-bluetooth-fix`. It connected the soundbar in about 1.5 to 2 seconds on a real failure, and it has been verified across a cold reboot.

## Attachments to include when submitting

- `adb bugreport` taken right after a failed wake
- `logcat -b crash` (the abort messages and backtraces)
- `dumpsys bluetooth_manager`
