# Run once while the module is installed.
if [ "$API" -lt 35 ]; then
  abort "! Android 15 or newer is needed (Android 15 oder neuer nötig)."
fi
if ! pm path de.silvertax.merks >/dev/null 2>&1; then
  ui_print "! Merks is not installed yet (Merks ist noch nicht installiert)."
fi
# The long press may be switched off, as it was for Google's screen search. Switched on now, and what
# it was is kept to set it back when the module is removed.
before=$(settings get secure search_all_entrypoints_enabled 2>/dev/null)
case "$before" in 0|1) echo "$before" > "$MODPATH/search_before" ;; esac
settings put secure search_all_entrypoints_enabled 1 >/dev/null 2>&1
ui_print "- Restart the phone, then press and hold the bar at the bottom."
ui_print "- Handy neu starten, dann lange auf die Leiste unten drücken."
