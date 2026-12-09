# Overview

The `pico` directory contains the firmware for the Raspberry Pi Pico W, which sits between the phones and the boat.
Up to two phones running the app (see [../android/README.md](../android/README.md)) can connect to it over Bluetooth
LE at once. The Pico decides which phone controls which field, and forwards the commands to the boat's Teensy over an
XBee radio. Telemetry from the boat comes back the same way and gets passed on to the phones.

---


## Hardware
- Raspberry Pi Pico W (the Bluetooth chip is built into the board).
- An XBee on `uart1` at 9600 baud (8N1). Pico GP4 (TX) goes to the XBee's DIN, Pico GP5 (RX) goes to the XBee's
  DOUT, and the grounds are connected.
- USB, for power, flashing, and the serial log.


## Source Code

### Main (`server.c`)
All of the firmware is in this one file. Roughly in order, it handles:
- Clients: one slot per connected phone (up to `MAX_CLIENTS`).
- Field ownership: which phone controls the control mode, sail, rudder, jib, and jib side (see
  [Using two phones](#using-two-phones)).
- Status: builds the status packet for each phone and sends it after every command, every ownership change, and every
  telemetry packet. It also sends one every 10 seconds in the background (`status_refresh_timer`).
- Sending to the boat: as soon as a value changes, the Pico sends a command over the XBee (at most once every 50 ms,
  and always with the latest values). If nothing has been sent for a second, it resends the current values as a
  keep-alive. Note that nothing is sent to the boat until a phone sends its first command.
- Reading from the boat: every 10 ms, the Pico reads any telemetry waiting on the XBee, byte by byte. This works the
  same way as `read_packet` on the Teensy.
- Bluetooth: advertising (only while there's room for another phone), connecting and disconnecting, and handling reads
  and writes from the phones.

### GATT Profile (`boat_ctrl.gatt`)
Defines the Bluetooth services the Pico offers: Device Information (which holds the firmware version) and the boat
control service (status and commands). It gets compiled into `build/boat_ctrl.h` as part of the build.

### BTstack Config (`btstack_config.h`, `btstack_config_common.h`)
Settings for the Bluetooth stack. `MAX_NR_HCI_CONNECTIONS` sets the maximum number of phones (currently 2).

### Build (`CMakeLists.txt`)
The build setup, and the firmware version (`project(boat_controller VERSION ...)`). Note that the block marked
"DO NOT EDIT" is managed by the Raspberry Pi Pico VS Code extension (it sets the Pico SDK version, among other things).

---


## Using two phones
A phone claims a field by including it in its commands (this is what the claim switches in the app do). If the field
is free, the first phone to claim it gets it. If the other phone already owns it, the claim is refused. A phone gives
a field up by leaving it out of its commands or by disconnecting, and the field keeps its last value. If only one
phone is connected, it owns every field and can't give any of them up.

Both phones get a status packet saying who owns what, which is how the app knows to grey out the other phone's
controls.

---


## Protocol
All values are a single byte unless noted. Every packet starts with `0xFF` and ends with `0xEE`. Note that this means
no data byte can be `0xFF` or `0xEE` (we plan to fix this in a standard way later).

### Bluetooth LE (phone and Pico)
The Pico advertises as `boat_ctrl` and offers these characteristics:

| Characteristic | UUID | Direction |
|---|---|---|
| Firmware Revision (Device Information service, `0x180A`) | `0x2A26` | phone reads it (version string, e.g. `3.0.0`) |
| Status (service `12345678-1234-5678-1234-56789abcdef0`) | `12345678-1234-5678-1234-56789abcdef1` | Pico to phone (read and notify) |
| Command (same service) | `12345678-1234-5678-1234-56789abcdef2` | phone to Pico (write) |

The command packet (phone to Pico) is 8 bytes: `FF | mask | flag | sail | rudder | jib | side | EE`
- `mask` says which fields the phone claims, and only those fields are applied. The bits are `0x01` control mode
  (flag), `0x02` sail, `0x04` rudder, `0x08` jib, and `0x10` jib side.
- `flag` is the control mode: 0 is RC, 1 is DETERM, and 2 is ROS.
- `sail` and `jib` are 0 to 90 degrees. `rudder` is 0 to 90 with 45 as center (the angle plus 45). `side` is 0 for
  port and 1 for starboard.

The status packet (Pico to phone) is 16 bytes, and each phone gets its own:
`FF | yours | anyones | flag | sail | rudder | jib | side | wind_hi | wind_lo | sail | rudder | jib | side | dropped | EE`
- `yours` and `anyones` are field masks with the same bits as above. If a field is in both, the phone owns it. If it's
  in neither, it's free. If it's only in `anyones`, the other phone owns it.
- The next five bytes are the current command values, and the rest is the latest telemetry from the boat (`wind` is
  16 bits).

### XBee (Pico and boat)
The command packet (Pico to boat) is 7 bytes: `FF | flag | sail | rudder | jib | side | EE`

The telemetry packet (boat to Pico) is 9 bytes, every 500 ms:
`FF | wind_hi | wind_lo | sail | rudder | jib | side | dropped | EE`

Note that the Teensy builds this telemetry packet in `TelemetryControlTask`, but it doesn't send it over the XBee
(`Serial2`) yet, so the telemetry in the status packet is currently all 0.

---


## Getting Started

### Prerequisites:
- [VS Code](https://code.visualstudio.com/download) is installed.
- The [controller-app-2](https://github.com/CUSail-Navigation/controller-app-2) repository is cloned.

### Steps:
1. In VS Code, click "Extensions" on the left-hand side toolbar and install Raspberry Pi Pico (by Raspberry Pi) and
   Serial Monitor (by Microsoft). If you have MicroPico installed, disable it for this workspace, since it grabs the
   Pico's serial port.
2. Open the `pico/` folder. Make sure the `pico/` folder is the project root, not the repository root. The first time,
   the Pico extension downloads the SDK and toolchain.
3. Press Compile in the bottom toolbar. The firmware ends up in `build/boat_controller.uf2`.
4. To flash it, hold the BOOTSEL button on the Pico while plugging it into USB. It shows up as a drive called
   `RPI-RP2`. Drag `build/boat_controller.uf2` onto it, and the Pico reboots into the new firmware.
5. To see the serial log, open the Serial Monitor tab in the bottom panel, pick the Pico's COM port, and press Start
   Monitoring. Log lines start with `[BLE]`, `[Claim]`, or `[XBee]`. Typing `S` stops and restarts Bluetooth.

If you just want to flash the firmware without building it, download `boat-controller-uf2` from the Summary page of
a [Pico CI](../.github/workflows/pico.yml) run and flash that.

### Bumping the version
The firmware version is `VERSION` in `project(boat_controller VERSION ...)` in [CMakeLists.txt](CMakeLists.txt). See
[../README.md](../README.md#version-numbers) for how versions work.
