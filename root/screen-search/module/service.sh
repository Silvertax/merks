#!/system/bin/sh
# At every start: Merks set as the app for the long press, for the apps above any other overlay, and the
# launcher restarted when that changed. The system reads the app once, at its start: when that is not
# Merks (the static overlay did not reach it), Merks is told to it directly, again and again.
MODDIR=${0%/*}
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
sleep 3
. "$MODDIR/common.sh"
if [ ! -f "$MODDIR/switched_on" ]; then
  merks_switch_on
  touch "$MODDIR/switched_on"
fi
system=$(merks_system_app)
note="system reads $system"
if merks_ensure; then
  merks_restart_launcher
  note="$note, launcher restarted"
fi
[ "$system" != "$MERKS" ] && note="$note, telling it Merks"
echo "$(date '+%F %T') $note" >> "$MODDIR/boot.log"
tail -n 20 "$MODDIR/boot.log" > "$MODDIR/boot.log.new" && mv "$MODDIR/boot.log.new" "$MODDIR/boot.log"
if [ "$system" != "$MERKS" ]; then
  while true; do
    merks_tell_system
    sleep 90
  done
fi
