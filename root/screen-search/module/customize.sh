# Run once while the module is installed, with the phone running: it takes effect right away.
if [ "$API" -lt 35 ]; then
  abort "! Android 15 or newer is needed (Android 15 oder neuer nötig)."
fi
. "$MODPATH/common.sh"
if ! pm path "$MERKS" >/dev/null 2>&1; then
  ui_print "! Merks is not installed yet (Merks ist noch nicht installiert)."
fi
# The long press may be switched off, as it was for Google's Circle to Search. Switched on now; what it
# was is kept (also from an earlier version of the module) to set it back when the module is removed.
OLD=/data/adb/modules/merks_screen_search/search_before
if [ -f "$OLD" ]; then
  cp "$OLD" "$MODPATH/search_before"
else
  before=$(settings get secure search_all_entrypoints_enabled 2>/dev/null)
  case "$before" in 0|1) echo "$before" > "$MODPATH/search_before" ;; esac
fi
merks_switch_on
if merks_ensure; then merks_restart_launcher; fi
if [ "$(cmd overlay lookup --user 0 android "$RES" 2>/dev/null)" = "$MERKS" ]; then
  ui_print "- Ready: hold the bar at the bottom. Bereit: lange auf die Leiste unten drücken."
else
  ui_print "- Restart the phone, then hold the bar at the bottom."
  ui_print "- Handy neu starten, dann lange auf die Leiste unten drücken."
fi
