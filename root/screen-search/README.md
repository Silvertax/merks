# Merks: read the screen

A module for KernelSU or Magisk. On Android 15 and newer, pressing and holding the bar at the bottom (with buttons: Home) starts the phone's screen search, Circle to Search. With this module it starts Merks instead, which gets a picture of the screen and reads the appointments on it. How to use it is in the [README](../../README.md#read-the-screen-with-a-long-press); the built module, `merks-screen-search.zip`, comes with each release.

Which app the long press starts, Android takes from `config_defaultContextualSearchPackageName` in its own resources. The module sets it to Merks in two ways, so that it works however the root manager puts files in place:

- **A made-up overlay** (`cmd overlay fabricate`, as root): it needs no partition. Created when the module is installed, and at every start if it is missing.
- **overlay/**: the same as an overlay APK in `/product/overlay`, where the root manager puts `system/product`. Android looks for overlays only there and on the other vendor partitions, not on `/system`.

Both are changeable rather than static, so they are switched on and put above the overlay that names the Google app.

- **system/etc/permissions**: declares the feature `com.google.android.feature.CONTEXTUAL_SEARCH`, without which the launcher does not hand on the long press. Phones with Circle to Search declare it already.
- **common.sh**: what the scripts share.
- **customize.sh**: on installing, switches the long press on (`search_all_entrypoints_enabled`), keeps what it was, sets Merks and restarts the launcher, so it works right away.
- **service.sh**: at every start, sets Merks again where needed and restarts the launcher then: it reads the app for the long press once, when it starts. Writes `boot.log`.
- **action.sh**: the "Action" button sets everything up again and shows what is in place, with the launcher's log lines on the long press.
- **uninstall.sh**: switches the made-up overlay off and sets the long press back as it was.

`build.sh` builds the zip: `build.sh ANDROID_JAR BUILD_TOOLS_DIR OUT_ZIP`.
