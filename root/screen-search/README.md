# Merks: read the screen

A module for KernelSU or Magisk. On Android 15 and newer, pressing and holding the bar at the bottom (with buttons: Home) starts the phone's screen search, Circle to Search. With this module it starts Merks instead, which gets a picture of the screen and reads the appointments on it. How to use it is in the [README](../../README.md#read-the-screen-with-a-long-press); the built module, `merks-screen-search.zip`, comes with each release.

What it does:

- **overlay/**: an overlay for the system's own resources that sets `config_defaultContextualSearchPackageName`, the app the system starts with the screen's picture, to Merks. It is placed in `/product/overlay`, as Android looks for overlays only there and on the other vendor partitions, not on `/system`. It is changeable rather than static, so it can be put above the overlay that names the Google app, and switched off.
- **system/etc/permissions**: declares the feature `com.google.android.feature.CONTEXTUAL_SEARCH`, without which the launcher does not hand on the long press. Phones with Circle to Search declare it already.
- **customize.sh**: on installing, switches the long press on (`search_all_entrypoints_enabled`) and keeps what it was.
- **service.sh**: at every start, switches the overlay on and puts it above all others. The launcher reads the app for the long press once when it starts, so it is restarted when that changed, which is after the first start.
- **action.sh**: the "Action" button switches the long press off and on, and shows which app it starts.
- **uninstall.sh**: sets the long press back as it was.

`build.sh` builds the zip: `build.sh ANDROID_JAR BUILD_TOOLS_DIR OUT_ZIP`.
