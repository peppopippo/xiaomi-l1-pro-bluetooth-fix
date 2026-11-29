#!/system/bin/sh
# Runs on the projector as the adb shell user. Waits for Android's screen_toggled=1 event (wake from
# standby) and makes sure the Bluetooth audio device is connected, retrying through Bluetooth-stack crashes.
# Config: /data/local/tmp/soundbar.addr must contain the device's Bluetooth address (AA:BB:CC:DD:EE:FF).
ADDR=$(cat /data/local/tmp/soundbar.addr 2>/dev/null)
DEX=/data/local/tmp/reconnect.dex
LOG=${LOG:-/data/local/tmp/reconnect.log}
PIDFILE=${PIDFILE:-/data/local/tmp/watch.pid}

[ -z "$ADDR" ] && { echo "missing /data/local/tmp/soundbar.addr" >&2; exit 1; }

log() {
  echo "$(date '+%F %T') $*" >> "$LOG"
  [ "$(wc -c < "$LOG")" -gt 100000 ] && tail -n 300 "$LOG" > "$LOG.tmp" && mv "$LOG.tmp" "$LOG"
}

reconnect() {
  i=1
  while [ $i -le 12 ]; do
    out=$(CLASSPATH=$DEX app_process /system/bin Reconnect connect $ADDR 2>&1 | tr '\n' ' ')
    log "attempt $i: $out"
    case "$out" in *CONNECTED*) return 0;; esac
    i=$((i + 1)); sleep 3
  done
  log "gave up after 12 attempts"
}

echo $$ > "$PIDFILE"
log "watcher started pid $$"
while true; do
  SINCE=$(date '+%m-%d %H:%M:%S.000')
  logcat -b "${EBUF:-events}" -T "$SINCE" -v brief 'screen_toggled:I' '*:S' | while read -r line; do
    case "$line" in
      *screen_toggled*": 1")
        log "screen on"
        sleep 3
        reconnect
        ;;
    esac
  done
  sleep 2
done
