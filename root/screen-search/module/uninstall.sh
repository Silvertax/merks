#!/system/bin/sh
# The module is removed while the phone starts: the long press is set back as it was once the phone is up.
MODDIR=${0%/*}
before=$(cat "$MODDIR/search_before" 2>/dev/null)
case "$before" in
  0|1) (until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done; settings put secure search_all_entrypoints_enabled "$before") & ;;
esac
