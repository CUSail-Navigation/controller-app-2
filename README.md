# controller-app-2

This repository contains the remote control system for the CUSail boat. This setup is composed of 
an Android app that talks over Bluetooth LE to a Raspberry Pi Pico W, which then forwards commands 
to the boat over an XBee radio. 

Note that boat-side code is contained in the [`boat`](https://github.com/CUSail-Navigation/boat) 
repository (`teensy/`).


---

## Repository Structure
There are two main directories in this repository, which contain the code for each of the 
aforementioned components:
- The `android/` directory contains the Android app. See [`android/README.md`](android/README.md) for how to 
  build and install the app, and for specifics about its features.
- The `pico/` directory contains the Pico W firmware. See [`pico/README.md`](pico/README.md) for how to build 
  and flash the firmware, how it handles multiple clients, and for more about the app-Pico-boat 
  protocol.

As of now, up to two clients can be connected to the Pico W at once; each claims the controls that 
it wants to drive.


---

## Continuous Integration (CI)

### Building
Changes to files in the `android/` directory run [Android CI](.github/workflows/android.yml).
Similarly, changes to files in the `pico/` directory run [Pico CI](.github/workflows/pico.yml).
Note that each build run keeps the built `.apk` or `.uf2` as a download on the run's summary page.

### Version Numbers
The app and Pico firmware each have a version, `MAJOR.MINOR.PATCH`, which is displayed in the 
top-right corner of the app. A version number must be updated for every functionality change, so 
every PR runs [`version-check`](.github/workflows/version-check.yml):
- **Major change** (e.g. `1.0.0` to `2.0.0`): for changes to the app-Pico communication protocol. 
  The app will actively refuse to connect to a Pico with a different major version, so both sides 
  must be bumped.
- **Minor change** (e.g. `1.0.0` to `1.1.0`): for new features.
- **Patch change** (e.g. `1.0.0` to `1.0.1`): for fixes only.

The version numbers can be found in different places for the app and Pico firmware:
- App version: `appVersionName` in [`android/app/build.gradle`](android/app/build.gradle).
- Pico version: `project(boat_controller VERSION ...)` in [`pico/CMakeLists.txt`](pico/CMakeLists.txt).

Note that Markdown files and changes in the `.github/` directory never need a corresponding version
bump. For other non-functionality related changes that shouldn't cause a bump (e.g. moving files 
around), add the `no-version-bump` label to the PR; this label skips the bump requirement in the
[`version-check`](.github/workflows/version-check.yml) workflow.
