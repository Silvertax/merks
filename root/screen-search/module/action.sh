#!/system/bin/sh
# The module's "Action" button: switches the long press on, sets everything up again and shows what is
# in place, with the launcher's last words on the long press. Switched off by turning off the module.
MODDIR=${0%/*}
. "$MODDIR/common.sh"
merks_switch_on
if merks_ensure; then
  merks_restart_launcher
  echo "Set up again, launcher restarted. / Neu eingerichtet."
fi
echo "Merks: read the screen $(sed -n 's/^version=//p' "$MODDIR/module.prop")"
[ -f "$MODDIR/boot.log" ] && echo "Start: $(tail -n 1 "$MODDIR/boot.log")"
# Right away, for two minutes, whatever the start set up.
merks_tell_system
merks_status
