#!/system/bin/sh
# The module's "Action" button: switches the long press on or off, and shows whether it reaches Merks.
PKG=de.silvertax.merks.screensearch
if [ "$(settings get secure search_all_entrypoints_enabled)" = "0" ]; then
  settings put secure search_all_entrypoints_enabled 1
  echo "Long press on the bar: ON  (Langer Druck auf die Leiste: AN)"
else
  settings put secure search_all_entrypoints_enabled 0
  echo "Long press on the bar: OFF  (Langer Druck auf die Leiste: AUS)"
fi
echo
app=$(cmd overlay lookup --user 0 android android:string/config_defaultContextualSearchPackageName 2>/dev/null)
echo "It starts (startet): ${app:-?}"
cmd overlay list --user 0 android 2>/dev/null | grep "$PKG"
if [ "$app" != "de.silvertax.merks" ]; then
  echo
  echo "Not Merks yet: restart the phone once more."
  echo "Noch nicht Merks: das Handy noch einmal neu starten."
fi
