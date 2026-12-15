# Merks: read the screen

A module for KernelSU or Magisk. On Android 15 and newer, pressing and holding the bar at the bottom (with buttons: Home) starts the phone's screen search, Circle to Search. With this module it starts Merks instead, which gets a picture of the screen and reads the appointments on it. How to use it is in the [README](../../README.md#read-the-screen-with-a-long-press); the built module, `merks-screen-search.zip`, comes with each release.

Which app the long press starts, Android takes from `config_defaultContextualSearchPackageName` in its own resources. Two sides read it, and differently:

- **The launcher** checks that the app takes the long press. Like every app, it sees all overlays, also those switched on later.
- **The system** starts the app, with the picture of the screen. It reads the setting once, when the phone starts, from the resources the start sets up: only static overlays are in them.

So the module sets it three ways:

- **overlay/**: a static overlay APK in `/system_ext/overlay`, where the root manager puts `system/system_ext`. Android looks for overlays only on `/product`, `/system_ext`, `/vendor` and the like, not on `/system`, and `/system_ext` comes last, so with its high priority this overlay comes above the one that names the Google app. It takes effect from the next start.
- **A made-up overlay** (`cmd overlay fabricate`, as root) for the apps: it needs no partition and works at once.
- **Telling the system directly** (`cmd contextual_search set temporary-package`, two minutes at a time): right after installing and on the "Action" button, so that it can be tried before a restart; and for good, renewed every 90 seconds, when at the start the system still reads another app.

The other files:

- **system/etc/permissions**: declares the feature `com.google.android.feature.CONTEXTUAL_SEARCH`, without which the launcher does not hand on the long press. Phones with Circle to Search declare it already.
- **common.sh**: what the scripts share.
- **customize.sh**: on installing, switches the long press on (`search_all_entrypoints_enabled`), keeps what it was, sets Merks and restarts the launcher.
- **service.sh**: at every start, sets Merks again where needed, restarts the launcher then (it reads the app once, when it starts), and notes in `boot.log` which app the system reads.
- **action.sh**: the "Action" button sets everything up again and shows what is in place: what the apps see, what the system starts, the switch, the overlays and the launcher's log lines on the long press.
- **uninstall.sh**: switches the made-up overlay off, stops telling the system, and sets the long press back as it was.

`build.sh` builds the zip: `build.sh ANDROID_JAR BUILD_TOOLS_DIR OUT_ZIP`.
