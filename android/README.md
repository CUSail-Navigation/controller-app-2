# Overview

The `android/` directory contains the Android app ("RC") that is used to sail the boat by hand. The 
app connects to the Pico W over Bluetooth LE, and the Pico then forwards its commands to the boat 
over an XBee radio (see [`pico/README.md`](../pico/README.md)). Up to two clients (for now, phones) 
can be connected at once, and each drives the controls that it has claimed.


---

## Source Code (`app/src/main/`)

### MainActivity (`MainActivity.java`)
The app's only screen. It holds all of the controls, the claim switches, and the connection status. 
It turns the controls into command packets for the Pico, and applies the status packets that the 
Pico sends back (namely, which client owns each control, and their current values).

### BleManager (`BleManager.java`)
Handles everything Bluetooth related: scanning for the Pico (which advertises as `boat_ctrl`), 
connecting, checking the Pico's firmware version, sending commands, and reading status packets. 
Note that Android only allows one Bluetooth write at a time, so commands are queued; if several 
are waiting, only the newest one is sent. The packet formats are documented in 
[`pico/README.md`](../pico/README.md#protocol).

### Views (`CenteredSeekBar.java` and `MatchLinesDrawable.java`)
There are two custom views: the rudder slider, which fills outward from the center, and the lines 
that link the mainsail and jib sliders while "match" mode is turned on.

### Layout and Resources (`res/`)
`layout/activity_main.xml` is the screen layout. 
`values/strings.xml` holds the version text and the incompatible firmware messages.


---

## Using the App
Turn on the Pico, open the app, and press **Connect**. The connection status should go from 
**Scanning** to **Connecting** to **Connected**. Note that nothing is sent to the boat until 
a control is actually touched, so connecting on its own won't move anything.

Each control has a claim switch next to it; if the switch is on, the control belongs to this client, 
and moving it drives the boat. The controls are:
- **Control Mode**: `RC`, `DETERM`, or `ROS`. Sets what input is currently sailing the boat 
  (this app, the Teensy's deterministic sailing algorithm, or ROS on the Jetson).
- **Mainsail** and **Jib**: `0°` to `90°`. The lock button between them toggles "match" mode; while 
  "match" mode is on, the two sliders move together (this requires both to be claimed).
- **Jib Side**: `PORT` or `STBD`.
- **Rudder**: `-45°` to `45°`. The « and » buttons move it by `5°`, while ‹ and › move it by `1°`, 
  and 0 centers it. "Sticky" mode (on by default) recenters the rudder when the slider is let go; 
  long-press 0 to toggle it.

### Multiple Clients
Only one client can own a control at a time. A control owned by another client is greyed out, its 
claim switch can't be turned on, and its value follows whatever the other client sets. Turning a 
claim switch off releases the control, which keeps its last value. If all but one client 
disconnects, the remaining client is given every control.

### Version Numbers
The top-right corner of the app shows the app version, and once connected, the Pico's firmware 
version underneath it. If the major versions don't match, the app disconnects and says whether to 
update the app or reflash the Pico. See the root [`README.md`](../README.md#version-numbers) for 
more about how version numbers work.

The app version is `appVersionName` at the top of [`app/build.gradle`](app/build.gradle). Note that
Android's `versionCode` is calculated from it automatically, so when updating the version number, 
this is the only line that needs to change.


---

## Getting Started
Below are the steps to set up your development environment to install and improve the app.

### Prerequisites:
- [Android Studio](https://developer.android.com/studio) is installed.
- The [`controller-app-2`](https://github.com/CUSail-Navigation/controller-app-2) repository is 
  cloned.
- An Android phone (Android 7 or newer) has 
  [USB debugging](https://developer.android.com/studio/debug/dev-options) turned on.

### Steps:
1. In Android Studio, open the `android/` directory. Make sure the `android/` directory is the 
   project root (rather than the repository root), and wait for the Gradle sync to finish.
2. Plug in the phone, select it in the device dropdown at the top, and press `Run` (the green arrow).
3. The first time that **Connect** is pressed, the app asks for Bluetooth permissions; allow them.

To build from the command line instead, run `./gradlew assembleDebug` from the `android/` directory. 
The `.apk` ends up in `app/build/outputs/apk/debug/`. Alternatively, it is possible to obtain the
built app by downloading `app-debug-apk` from the summary page of an [Android CI](../.github/workflows/android.yml)
run. Either way, once you have obtained the `.apk`, simply install it on the phone.
