#!/system/bin/sh
# The module is removed while the phone starts: once it is up, the made-up overlay is switched off and
# the long press set back as it was.
MODDIR=${0%/*}
before=$(cat "$MODDIR/search_before" 2>/dev/null)
(
  until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
  cmd overlay disable --user 0 com.android.shell:MerksScreenSearch >/dev/null 2>&1
  cmd contextual_search set temporary-package >/dev/null 2>&1
  case "$before" in 0|1) settings put secure search_all_entrypoints_enabled "$before" ;; esac
  home=$(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1 | cut -d/ -f1)
  case "$home" in ""|android) ;; *) am force-stop "$home" ;; esac
) &
