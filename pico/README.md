# Overview

The `pico/` directory contains the firmware for the Raspberry Pi Pico W, which sits between the 
controller clients (for now, phones running the app; see [`android/README.md`](../android/README.md)) 
and the boat. Currently, up to two clients can connect to it over Bluetooth LE at once. 

The Pico enforces which client controls each field, and forwards the resulting commands to the 
boat's Teensy over an XBee radio. Telemetry from the boat comes back the same way, and is passed 
back on to the clients.


---

## Hardware
- **Raspberry Pi Pico W**: this microcontroller has a Bluetooth chip built into the board.
- **XBee**: on `uart1` at 9600 baud (8N1). Pico GP4 (TX) connects to the XBee's DIN, Pico GP5 (RX) 
  connects to the XBee's DOUT, and the grounds are connected.
- **USB**: for power, flashing, and the serial log.


---

## Source Code

### Main (`server.c`)
All of the firmware is in this one file. Roughly in order, it handles:
- **Clients**: one slot per connected client (up to `MAX_CLIENTS`).
- **Field ownership**: which client controls the control mode, sail, rudder, jib, and jib side (see 
  [Multiple Clients](#multiple-clients)).
- **Status**: builds a status packet for each client, and sends it after every command, ownership 
  change, and telemetry packet. One is also sent every 10 seconds in the background 
  (`status_refresh_timer`).
- **Sending to the boat**: as soon as a value changes, a command is sent over the XBee (at most once 
  every 50 ms, and always with the latest values). If nothing has been sent for one second, the 
  current values are resent as a keep-alive. Note that nothing is sent to the boat until a client 
  sends its first command.
- **Reading from the boat**: every 10 ms, any telemetry waiting on the XBee is read byte by byte
  (in the same way that the Teensy firmware reads Serial data).
- **Bluetooth**: advertising (only while there is room for another client), connecting and 
  disconnecting, and handling reads and writes from the clients.

### GATT Profile (`boat_ctrl.gatt`)
Defines the Bluetooth services that the Pico offers: Device Information (which holds the firmware 
version) and the boat control service (status and commands). It is compiled into 
`build/boat_ctrl.h` as part of the build.

### BTstack Config (`btstack_config.h`, `btstack_config_common.h`)
Settings for the Bluetooth stack. `MAX_NR_HCI_CONNECTIONS` sets the maximum number of clients 
(currently 2).

### Build (`CMakeLists.txt`)
The build setup, and the firmware version (`project(boat_controller VERSION ...)`). Note that the 
block marked "DO NOT EDIT" is managed by the Raspberry Pi Pico VS Code extension (it sets the Pico 
SDK version, among other things).


---

## Multiple Clients
A client claims a field by including it in its commands (which is what the app's claim switches do). 
A free field goes to the first client that claims it; if another client already owns it, the 
claim is refused. A client releases a field by leaving it out of its commands or by disconnecting,
and, upon release, the field keeps its last value. Note that if only one client is connected, it 
owns every field, and can't release any of them.

Each client receives a status packet that states which client owns each field, which is how the app 
knows to grey out the other client's controls.


---

## Protocol
All values are a single byte unless noted otherwise. Every packet starts with `0xFF` and ends with 
`0xEE`.

### App-Pico (Bluetooth LE)
The Pico advertises as `boat_ctrl`, and offers the following characteristics:

| Characteristic                                           | UUID                                   | Direction                                      |
|----------------------------------------------------------|----------------------------------------|------------------------------------------------|
| Firmware Revision (Device Information service, `0x180A`) | `0x2A26`                               | read by the app (version string, e.g. `3.0.0`) |
| Status (service `12345678-1234-5678-1234-56789abcdef0`)  | `12345678-1234-5678-1234-56789abcdef1` | Pico to app (read and notify)                  |
| Command (same service)                                   | `12345678-1234-5678-1234-56789abcdef2` | app to Pico (write)                            |

**Command packet** (app to Pico, 8 bytes): `FF | mask | flag | sail | rudder | jib | side | EE`
- `mask`: which fields the client claims; only those fields are applied. The bits are `0x01` control 
  mode (`flag`), `0x02` sail, `0x04` rudder, `0x08` jib, and `0x10` jib side.
- `flag`: the control mode. `0` is RC, `1` is DETERM, and `2` is ROS.
- `sail` and `jib`: `0` to `90` degrees. 
- `rudder`: `0` to `90` degrees, with `45` degrees as center (the angle plus 45). 
- `side`: `0` for port, `1` for starboard.

**Status packet** (Pico to app, 16 bytes, one per client):
`FF | yours | anyones | flag | sail | rudder | jib | side | wind_hi | wind_lo | sail | rudder | jib | side | dropped | EE`
- `yours` and `anyones`: field masks, with the same bits as above. A field in both is owned by this 
  client, a field in neither is free, and a field only in `anyones` is owned by the other client.
- The next five bytes are the current command values; the rest is the latest telemetry from the 
  boat.

### Pico-Boat (XBee)
**Command packet** (Pico to boat, 7 bytes): `FF | flag | sail | rudder | jib | side | EE`

**Telemetry packet** (boat to Pico, 9 bytes):
`FF | wind_hi | wind_lo | sail | rudder | jib | side | dropped | EE`


---

## Version Numbers
The firmware version is shown in the app, underneath the app version, once a client is connected. 
If the app's major version doesn't match the firmware's, the app refuses to connect. See the root
[`README.md`](../README.md#version-numbers) for more about how version numbers work.

The firmware version is `VERSION` in `project(boat_controller VERSION ...)` in 
[`CMakeLists.txt`](CMakeLists.txt); when updating the version number, this is the only line that 
needs to change.


---

## Getting Started
Below are the steps to set up your development environment to build and flash the firmware, and to 
view the Pico's serial log.

### Prerequisites:
- [VS Code](https://code.visualstudio.com/download) is installed.
- The [`controller-app-2`](https://github.com/CUSail-Navigation/controller-app-2) repository is 
  cloned.

### Steps:
1. In VS Code, click `Extensions` on the left-hand side toolbar, and install Raspberry Pi Pico (by 
   Raspberry Pi) and Serial Monitor (by Microsoft). If MicroPico is installed, disable it for this 
   workspace, since it grabs the Pico's serial port.
2. Open the `pico/` directory. Make sure the `pico/` directory is the project root (rather than the 
   repository root). The first time the project is opened, the Pico extension should download the 
   SDK and toolchain.
3. Press `Compile` in the bottom toolbar. The firmware ends up in `build/boat_controller.uf2`. 
   _(Alternatively, it is possible to obtain the built firmware by downloading `boat-controller-uf2`
   from the summary page of a [Pico CI](../.github/workflows/pico.yml) run)._
4. To flash the Pico, hold its `BOOTSEL` button while plugging it into USB. It shows up as a 
   drive called `RPI-RP2`; drag `build/boat_controller.uf2` onto it, and the Pico reboots into the 
   new firmware.
5. To see the serial log, open the `Serial Monitor` tab in the bottom panel of VS Code, pick the 
   Pico's COM port, and press `Start Monitoring`. Log lines start with `[BLE]`, `[Claim]`, or 
   `[XBee]`. Typing `S` stops and restarts Bluetooth.
