# Shared by the module's scripts; they run as root on a running phone.
MERKS=de.silvertax.merks
# The setting in the system's own resources that names the app for the long press.
RES=android:string/config_defaultContextualSearchPackageName
# A made-up overlay sets it: it needs no partition, as the root manager may not put files onto /product.
FAB_NAME=MerksScreenSearch
FAB=com.android.shell:$FAB_NAME
# The overlay the module also puts into /product/overlay, where the root manager does.
APK=de.silvertax.merks.screensearch

overlays() { cmd overlay list --user 0 android 2>/dev/null; }

# Sets the app for the long press to Merks, above any other overlay that names an app. True when
# something changed, which the launcher only notices when it starts again.
merks_ensure() {
  before=$(overlays)
  if ! printf '%s\n' "$before" | grep -q "$FAB\$"; then
    cmd overlay fabricate --target android --name "$FAB_NAME" "$RES" string "$MERKS" >/dev/null 2>&1
  fi
  for o in "$APK" "$FAB"; do
    cmd overlay enable --user 0 "$o" >/dev/null 2>&1
    cmd overlay set-priority --user 0 "$o" highest >/dev/null 2>&1
  done
  [ "$before" != "$(overlays)" ]
}

# The long press itself, as the switch for Circle to Search has it.
merks_switch_on() { settings put secure search_all_entrypoints_enabled 1 >/dev/null 2>&1; }

merks_launcher() {
  cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1 | cut -d/ -f1
}

# The launcher reads the app for the long press once, when it starts.
merks_restart_launcher() {
  home=$(merks_launcher)
  case "$home" in ""|android) ;; *) am force-stop "$home" ;; esac
}

merks_status() {
  app=$(cmd overlay lookup --user 0 android "$RES" 2>/dev/null)
  switch=$(settings get secure search_all_entrypoints_enabled 2>/dev/null)
  feature=$(pm has-feature com.google.android.feature.CONTEXTUAL_SEARCH 2>/dev/null)
  takes=$(cmd package query-activities --brief -a android.app.contextualsearch.action.LAUNCH_CONTEXTUAL_SEARCH 2>/dev/null | grep -c "$MERKS/")
  version=$(dumpsys package "$MERKS" 2>/dev/null | grep -m 1 versionName | tr -d ' ')
  echo "Android $(getprop ro.build.version.release) (API $(getprop ro.build.version.sdk))"
  echo "Merks: ${version:-not installed}"
  echo "Long press starts: ${app:-?}"
  echo "Switch: $switch  Feature: $feature  Merks takes it: $takes"
  echo "Launcher: $(merks_launcher)"
  overlays | grep -n -E "$FAB|$APK" | sed 's/^/Overlay /'
  echo "Overlays for android: $(overlays | grep -c '^\[')"
  echo "-- launcher log --"
  logcat -d -s ContextualSearchInvoker NavHandleLongPressHandler ContextualSearchStMgr 2>/dev/null | grep -v '^-' | tail -n 6 | cut -c 1-160
  echo "--"
  if [ "$app" != "$MERKS" ]; then
    echo "! The long press still starts ${app:-another app}: restart the phone once more."
    echo "! Der lange Druck startet noch ${app:-eine andere App}: Handy noch einmal neu starten."
  elif [ "$takes" = "0" ]; then
    echo "! Merks 0.20.0 or newer is needed. / Merks 0.20.0 oder neuer ist nötig."
  elif [ "$feature" != "true" ]; then
    echo "! Restart the phone, so that the screen search is offered. / Handy neu starten."
  else
    echo "Ready: hold the bar at the bottom. / Bereit: lange auf die Leiste unten drücken."
  fi
}
