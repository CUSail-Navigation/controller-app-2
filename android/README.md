# Overview

The `android` directory contains the Android app ("RC") that we use to sail the boat by hand. The app connects to the
Pico W over Bluetooth LE, and the Pico forwards its commands to the boat over an XBee radio (see
[../pico/README.md](../pico/README.md)). Up to two phones can be connected at once, and each phone drives the
controls it has claimed.

---


## Source Code (`app/src/main/`)

### MainActivity (`MainActivity.java`)
The app only has one screen, and this is it. It holds all of the controls, the claim switches, and the connection
status. It turns the controls into command packets for the Pico, and it applies the status packets the Pico sends
back (who owns which control, and what the current values are).

### BleManager (`BleManager.java`)
Handles the Bluetooth side of things: scanning for the Pico (it advertises as `boat_ctrl`), connecting, checking the
Pico's firmware version, sending commands, and reading status packets. Android only allows one Bluetooth write at a
time, so commands are queued, and if several are waiting only the newest one is sent. The packet formats are
documented in [../pico/README.md](../pico/README.md#protocol).

### CenteredSeekBar (`CenteredSeekBar.java`) and MatchLinesDrawable (`MatchLinesDrawable.java`)
Two custom views: the rudder slider, which fills outward from the center, and the lines that link the mainsail and
jib sliders while Match is on.

### Layout and Resources (`res/`)
`layout/activity_main.xml` is the screen layout. `values/strings.xml` holds the version text and the
incompatible firmware messages.

---


## Using the App
Turn on the Pico, open the app, and press Connect. The status should go from Scanning to Connecting to Connected.

Each control has a claim switch next to it. If the switch is on, the control is yours and moving it drives the boat.
Note that nothing is sent to the boat until you actually touch a control, so connecting won't move anything.

The controls are:
- Control Mode: RC, DETERM, or ROS. This sets who sails the boat (this app, the Teensy's deterministic algorithms, or
  ROS on the Jetson).
- Mainsail and Jib: 0° to 90°. The lock button between them turns Match on and off. With Match on, the two sliders
  move together (this needs both of them claimed).
- Jib Side: PORT or STBD.
- Rudder: -45° to 45°. The « and » buttons move it 5°, ‹ and › move it 1°, and 0 centers it. Sticky mode (on by
  default) recenters the rudder when you let go of the slider. Long-press 0 to turn it on or off.

### Using two phones
Only one phone can own a control at a time. If the other phone owns a control, it shows up greyed out on your phone,
you can't turn its switch on, and its value follows whatever the other phone sets. Turning your switch off gives the
control up, and it keeps its last value. If one phone disconnects, the other phone gets every control.

### Versions
The top-right corner of the app shows the app version, and once connected, the Pico's firmware version underneath it.
If the major versions don't match, the app disconnects and tells you whether to update the app or reflash the Pico.
See [../README.md](../README.md#version-numbers) for how versions work.

---


## Getting Started

### Prerequisites:
- [Android Studio](https://developer.android.com/studio) is installed.
- The [controller-app-2](https://github.com/CUSail-Navigation/controller-app-2) repository is cloned.
- An Android phone (Android 7 or newer) with
  [USB debugging](https://developer.android.com/studio/debug/dev-options) turned on.

### Steps:
1. In Android Studio, open the `android/` folder. Make sure the `android/` folder is the project root, not the
   repository root. Wait for the Gradle sync to finish.
2. Plug in your phone, select it in the device dropdown at the top, and press Run (the green arrow).
3. The first time you press Connect, the app will ask for Bluetooth permissions. Allow them.

If you'd rather build from the command line, run `./gradlew assembleDebug` from the `android/` folder. The `.apk` ends
up in `app/build/outputs/apk/debug/`.

If you just want to install the app without building it, download `app-debug-apk` from the Summary page of an
[Android CI](../.github/workflows/android.yml) run and install the `.apk` on your phone.

### Bumping the version
The app version is `appVersionName` at the top of [app/build.gradle](app/build.gradle). Android's `versionCode` is
calculated from it automatically, so that's the only line you need to change.
