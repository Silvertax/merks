#!/system/bin/sh
# At every start: Merks set as the app for the long press, above any other; the launcher restarted when
# that changed. After the first start the long press is switched on, should installing have missed it.
MODDIR=${0%/*}
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
sleep 3
. "$MODDIR/common.sh"
if [ ! -f "$MODDIR/switched_on" ]; then
  merks_switch_on
  touch "$MODDIR/switched_on"
fi
if merks_ensure; then
  merks_restart_launcher
  echo "$(date '+%F %T') set up, launcher restarted" >> "$MODDIR/boot.log"
else
  echo "$(date '+%F %T') already set up" >> "$MODDIR/boot.log"
fi
tail -n 20 "$MODDIR/boot.log" > "$MODDIR/boot.log.new" && mv "$MODDIR/boot.log.new" "$MODDIR/boot.log"
