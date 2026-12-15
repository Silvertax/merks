#!/system/bin/sh
# At every start: the overlay switched on and put above any other that names the app for the long
# press. The launcher reads that app once when it starts, so it is restarted when something changed.
PKG=de.silvertax.merks.screensearch
until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
sleep 3
before=$(cmd overlay list --user 0 android 2>/dev/null)
cmd overlay enable --user 0 "$PKG" >/dev/null 2>&1
cmd overlay set-priority --user 0 "$PKG" highest >/dev/null 2>&1
after=$(cmd overlay list --user 0 android 2>/dev/null)
if [ "$before" != "$after" ]; then
  home=$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1 | cut -d/ -f1)
  case "$home" in ""|android) ;; *) am force-stop "$home" ;; esac
fi
