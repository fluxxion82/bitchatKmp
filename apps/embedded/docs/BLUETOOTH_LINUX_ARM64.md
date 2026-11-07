# Bluetooth Low Energy on linuxArm64

BLE support for the linuxArm64 embedded app, for mesh networking with iOS and Android bitchat clients. The app talks to BlueZ (the official Linux Bluetooth stack) through two C libraries:

| Library | Role | Capabilities |
|---------|------|--------------|
| **GattLib** | Central (client) | Scanning, connecting, GATT read/write, notifications |
| **D-Bus** | Peripheral (server) | Advertising, GATT server, accepting connections |

GattLib supports only the Central role, so the Peripheral role (advertising and hosting GATT services) uses D-Bus directly.

## Quick Start

Native libraries and the Docker image: [CROSS_COMPILE_LINUX_ARM64.md](CROSS_COMPILE_LINUX_ARM64.md).

```bash
./scripts/build-native-linux-arm64.sh
./gradlew -Pembedded.enabled=true :apps:embedded:compose:linkDebugExecutableLinuxArm64
scripts/deploy-pi.sh     # stages a release and restarts bitchat.service, see ../README.md
```

`bitchat.service` runs as the deploy account, not root. A kexe copied on its own fails to start (no `compose-resources/` beside it); for a hand run use `~/bitchat-embedded.kexe` from the current release, with the unit stopped.

## Board-Specific Setup

### Orange Pi Zero3 (Unisoc UWE5622)

The Orange Pi Zero3 uses an AW859A module with a Unisoc UWE5622 WiFi/BT combo chip. A kernel module must create the serial device before BlueZ can use it.

```bash
# Load the Bluetooth serial driver (creates /dev/ttyBT0)
sudo modprobe sprdbt_tty

# Persist across reboots, initialize the chip via /dev/ttyBT0, restart BlueZ
echo "sprdbt_tty" | sudo tee /etc/modules-load.d/sprdbt.conf
sudo systemctl restart aw859a-bluetooth
sudo systemctl restart bluetooth

# Verify; should show: hci0: Type: Primary  Bus: UART  ... UP RUNNING
hciconfig
```

If `hciconfig` shows nothing:
- Check `ls -la /dev/ttyBT0`. If it is missing, the `sprdbt_tty` module is not loaded.
- Check `sudo systemctl status aw859a-bluetooth`.

### Raspberry Pi

Not used by this project. A Pi 3/4/5 with built-in Bluetooth needs `sudo systemctl enable hciuart`, `sudo systemctl start hciuart`, then `sudo systemctl restart bluetooth`.

## Prerequisites (All Boards)

### Install BlueZ and Runtime Libraries

```bash
sudo apt update
sudo apt install -y bluez bluetooth libbluetooth3 libglib2.0-0 libdbus-1-3
sudo systemctl enable bluetooth
sudo systemctl start bluetooth
```

### Configure BlueZ

The boards leave `/etc/bluetooth/main.conf` alone. bluetoothd runs with the drop-in `../systemd/bluetooth.service.d/bitchat-ble.conf` (`--noplugin=...`, so iPhones get no pairing prompt; install steps in [the embedded README](../README.md)). `RegisterApplication` and `LEAdvertisingManager1` work without `Experimental = true` on BlueZ 5.82. For a hand setup on another board, `main.conf` offers `ControllerMode = le` (LE only; `dual` adds BR/EDR) and `Name = <advertised name>`; restart bluetoothd after editing.

### Verify BLE

```bash
hciconfig        # UP RUNNING, "LE" in the features list
sudo bluetoothctl
[bluetooth]# scan le    # nearby BLE devices should appear
```

### User permissions

`bitchat.service` runs as the deploy account with no extra capabilities: BlueZ's D-Bus policy lets a local user talk to `org.bluez`, and the app never opens a raw HCI socket, so `setcap` is not needed. For a hand run as another user, add it to the `bluetooth` group (`sudo usermod -aG bluetooth $USER`, then log in again).

## Build Details

GattLib (a git submodule, built by `data/remote/transport/bluetooth/native/build-gattlib-linux-arm64.sh`) and the Docker image's GLib, D-Bus and BlueZ headers are covered in [CROSS_COMPILE_LINUX_ARM64.md](CROSS_COMPILE_LINUX_ARM64.md).

| Item | Path |
|------|------|
| GattLib static library | `data/remote/transport/bluetooth/native/gattlib/build/linux-arm64/install/lib/libgattlib.a` |
| GattLib headers | `data/remote/transport/bluetooth/native/gattlib/include/gattlib.h` |
| Cinterop, GattLib GATT client API | `data/remote/transport/bluetooth/src/nativeInterop/cinterop/gattlib.def` |
| Cinterop, D-Bus IPC for GATT server | `data/remote/transport/bluetooth/src/nativeInterop/cinterop/dbus.def` |
| Kotlin BLE services | `data/remote/transport/bluetooth/src/linuxMain/kotlin/com/bitchat/bluetooth/service/BlueZ*.kt` |

## Architecture

### Service UUIDs

Compatible with iOS/Android bitchat clients:

```kotlin
const val SERVICE_UUID = "F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5C"
const val CHARACTERISTIC_UUID = "A1B2C3D4-E5F6-4A5B-8C9D-0E1F2A3B4C5D"
```

### Chunking Protocol

BLE has a limited MTU (~512 bytes), so large messages are chunked:

| Chunk Type | Byte Value | Format |
|------------|------------|--------|
| CHUNK_START | 0xFC (-4) | `[type][totalSize:4-BE][payload]` |
| CHUNK_CONTINUE | 0xFD (-3) | `[type][payload]` |
| CHUNK_END | 0xFE (-2) | `[type][payload]` |

Max payload per chunk: 499 bytes. Delay between chunks: 25ms.

### Kotlin Service Classes

```
BlueZManager            -- Shared adapter and D-Bus connection
    |
    +-- BlueZScanningService      -- CentralScanningService (GattLib)
    +-- BlueZGattClientService    -- GattClientService (GattLib)
    +-- BlueZGattServerService    -- GattServerService (D-Bus)
    +-- BlueZAdvertisingService   -- AdvertisingService (D-Bus)
    |
BlueZConnectionService  -- BluetoothConnectionService (orchestrator)
```

## D-Bus GATT Server

### Object Tree

```
/org/bitchat/gatt
    └── service0                     (org.bluez.GattService1)
        └── char0                    (org.bluez.GattCharacteristic1)
```

### Required Interfaces

| Interface | Members |
|-----------|---------|
| `org.bluez.GattApplication1` | `GetManagedObjects()` returns the object tree |
| `org.bluez.GattService1` | `UUID`, `Primary` |
| `org.bluez.GattCharacteristic1` | `UUID`, `Service` (path to parent service), `Flags` (`["read", "write", "notify"]`), `ReadValue(options)`, `WriteValue(value, options)`, `StartNotify()`, `StopNotify()` |

### Registration Flow

Create D-Bus objects with introspection XML, register handlers for ReadValue/WriteValue, call `org.bluez.GattManager1.RegisterApplication()`, then handle incoming connections via method calls.

### Advertising (LEAdvertisingManager1)

```
/org/bitchat/advertisement0        (org.bluez.LEAdvertisement1)
    Type: "peripheral"
    LocalName: "bitchat"
    ServiceUUIDs: ["F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5C"]
```

Register with `org.bluez.LEAdvertisingManager1.RegisterAdvertisement(path, options)`.

## Troubleshooting

| Symptom | Check or fix |
|---------|--------------|
| "Adapter not found" | `hciconfig -a`; if down, `sudo hciconfig hci0 up` |
| "Permission denied" | The unit runs as the deploy account; for a hand run as another user, `sudo usermod -aG bluetooth $USER` and log in again |
| "D-Bus connection failed" | `systemctl status dbus`, `systemctl status bluetooth` |
| "Advertising failed" | `sudo btmgmt info`; look for "le" and "advertising" in the supported features |
| "GATT server registration failed", no advertisement | `bluetoothctl show` must list `ActiveInstances: 1`; if it says 0 after a restart, restart the unit again (a restart that lands in a pending dial leaves no advertisement) |

### Debugging

```bash
# bluetoothctl: power on, scan le, devices, connect XX:XX:XX:XX:XX:XX, menu gatt, list-attributes
sudo bluetoothctl

# Watch BlueZ D-Bus traffic
sudo dbus-monitor --system "sender='org.bluez'"

# Introspect BlueZ
dbus-send --system --print-reply \
    --dest=org.bluez /org/bluez \
    org.freedesktop.DBus.Introspectable.Introspect
```

## References

- [BlueZ D-Bus GATT API](https://git.kernel.org/pub/scm/bluetooth/bluez.git/tree/doc/gatt-api.txt)
- [BlueZ D-Bus Advertising API](https://git.kernel.org/pub/scm/bluetooth/bluez.git/tree/doc/advertising-api.txt)
- [GattLib GitHub](https://github.com/labapart/gattlib)
- [gobbledegook (C++ GATT server example)](https://github.com/nettlep/gobbledegook)
- [Punchthrough BLE Tutorial](https://punchthrough.com/creating-a-ble-peripheral-with-bluez/)
