#!/data/data/com.termux/files/usr/bin/sh
# Termux:Boot entry (~/.termux/boot/start-watcher.sh). Keeps the watcher alive via local adb.
export PATH=/data/data/com.termux/files/usr/bin:$PATH
A="adb -s 127.0.0.1:5555"
termux-wake-lock 2>/dev/null
while true; do
  adb start-server >/dev/null 2>&1
  adb connect 127.0.0.1:5555 >/dev/null 2>&1
  if [ "$($A shell 'echo ok' 2>/dev/null | tr -d '\r')" = ok ]; then
    if ! $A shell 'kill -0 $(cat /data/local/tmp/watch.pid 2>/dev/null) 2>/dev/null'; then
      $A shell 'setsid nohup sh /data/local/tmp/watch.sh >/dev/null 2>&1 &'
    fi
  fi
  sleep 60
done
