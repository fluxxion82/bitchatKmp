# MeshCore Runbook (Orange Pi Zero 3 + BitChat KMP)

> **Historical record — corrected September 10, 2026.** These are observations and commands from the earlier bring-up, not current installation instructions. Use [the current PCB profile](ORANGEPI_ZERO3_PCB.md) and the MeshCore and Meshtastic setup guides, kept outside this repository. The earlier claim “GPIO 71 = physical pin 7” is incorrect: GPIO 71 is header 22; header 7 is PC9/GPIO 73, shared with the PMIC interrupt. Current software omits radio reset and must not unexport, pulse, or take over either line. Both daemon configurations use SPI1.1. GPIO 71 in the historical software configuration does not establish a physical change to the custom PCB. The February Meshtastic recovery used an Adafruit breakout; the older measurements and outcomes below have not been reinterpreted as current PCB tests.

The app now owns protocol startup from its saved settings. Historical commands below that start a daemon, send messages, or change RF settings require a separate maintenance context; they are not the current installation workflow. The retained reset hook is now an explicit no-op, and the default diagnostic is read-only.

This runbook documents how MeshCore was brought up end-to-end on the Orange Pi Zero 3 with an SX1276/RFM95W radio and the bitchatKmp embedded app.

## Scope and layout

- Platform: Orange Pi Zero 3 (Allwinner H618, aarch64); LoRa class SX1276/RFM95W; app: `bitchatKmp` embedded target.
- Daemon: `meshcored` (MeshCore companion radio daemon).

On the Pi:

| Item | Location |
|---|---|
| Source repo | `~/meshcore-linux` (fork `fluxxion82/MeshCore`, branch `orangepi-zero3-sx1276`) |
| Runtime binary | `/usr/local/bin/meshcored` |
| Runtime config | `/etc/meshcored/meshcored.ini` |

```bash
git clone -b orangepi-zero3-sx1276 https://github.com/fluxxion82/MeshCore.git meshcore-linux
```

## Known-good baseline

`spidev: /dev/spidev1.1`; `gpio_chip: gpiochip1`; IRQ (DIO0): pin 70; RESET: pin 71. Radio params: 910.525 MHz, BW=62.5 kHz, SF=7, CR=5, TX power=10.

## Custom patches

The upstream `linux` branch does not support SX1276 on Orange Pi. These patches are tracked in `fluxxion82/MeshCore` branch `orangepi-zero3-sx1276`:

| # | File | Problem | Fix |
|---|---|---|---|
| 1 | `LinuxBoard.cpp` | Default `gpioInit(64)` is too small for gpiochip1 pins 70/71 | `gpioInit(256)` |
| 2 | `LinuxBoard.h`, `LinuxBoard.cpp` | Hardcoded `gpiochip0`; the LoRa pins are on `gpiochip1` | `gpio_chip` field (default `"gpiochip0"`) configurable via `meshcored.ini` |
| 3 | `platformio.ini` | No PlatformIO environment for SX1276 companion radio | `[env:linux_companion_sx1276]` with `RADIO_CLASS=LinuxSX1276` and `WRAPPER_CLASS=LinuxSX1276Wrapper` |
| 4 | `target.cpp` | See below | `resetAGC()` after setting params |
| 5 | `target.h` | `LinuxSX1276Wrapper` did not compile in | `#ifdef` guards and includes |
| 6 | `examples/companion_radio/main.cpp` | No TCP companion interface on Linux | `PORTDUINO_PLATFORM` support with `LinuxTcpInterface` for TCP companion protocol |
| 7 | `examples/companion_radio/DataStore.cpp` | Portduino fails to build on aarch64 | Compilation fix |

**Patch 4 detail.** After `CMD_SET_RADIO_PARAMS`, RadioLib's setters (`setFrequency`, `setBandwidth`, `setSpreadingFactor`) put the radio into STANDBY internally. The `RadioLibWrapper` state machine still thinks it is in RX mode, so `recvRaw()` never calls `startReceive()` again and the radio goes deaf after any param change. `resetAGC()` resets the wrapper state to IDLE; on the next `recvRaw()` the wrapper sees `state != STATE_RX` and restarts receive mode. `RadioLibWrapper::idle()` does the same but is `protected`; `resetAGC()` is the public equivalent.

## Radio parameters bug

**Symptom:** the Orange Pi could transmit (phones showed received packets) but could not receive.

**Root cause:** `correctRadioParamsIfNeeded()` in `MeshCoreProtocol.kt` had hardcoded expected params that did not match the phone network, so every startup sent `CMD_SET_RADIO_PARAMS` with wrong BW/SF and overrode meshcored's correct config.

**Fix:** expected values in `MeshCoreProtocol.kt` now match the phone network:

```kotlin
val expectedFreqKhz = 910_525L
val expectedBwHz = 62_500L   // Was wrong — must match phones
val expectedSf = 7            // Was wrong — must match phones
val expectedCr = 5
```

## GPIO 73 issue

**Symptom:** using GPIO 73 for RESET caused intermittent failures; the pin was sometimes claimed by another kernel driver.

**Fix:** RESET moved from pin 73 to pin 71 (reliably available on the Orange Pi Zero 3) in `meshcored.ini` and all documentation.

## Build, deploy and validate

```bash
cd ~/meshcore-linux
FIRMWARE_VERSION=dev ./build.sh build-firmware linux_companion_sx1276
sudo cp ./out/meshcored /usr/local/bin/meshcored
sudo chmod +x /usr/local/bin/meshcored
# Stop meshtasticd first (shares SPI/GPIO)
sudo systemctl stop meshtasticd
sudo systemctl daemon-reload
sudo systemctl restart meshcored
sudo systemctl status meshcored --no-pager -l
sudo journalctl -u meshcored -n 50 --no-pager
```

Healthy indicators:

- `RadioLibWrapper: noise_floor = -10x` (radio is in RX mode, actively listening)
- No GPIO claim errors

## Known issue: PUSH_CODE_LOG_DATA (0x88)

`PUSH_CODE_LOG_DATA` (0x88) appears as `Unknown response: code=0x88` in the Kotlin app logs. meshcored forwards its debug output over the companion protocol because `MESH_DEBUG=1` is set in the build config. It is harmless and does not affect messaging.

## Repro checklist for a new device

Clone the fork and check `git -C meshcore-linux branch --show-current` prints `orangepi-zero3-sx1276`. Build and install the binary, create `/etc/meshcored/meshcored.ini` with the correct pin/SPI config and a systemd service (see the setup guide). Stop meshtasticd, start meshcored and confirm the `noise_floor` log line. Run the BitChat embedded app, confirm the `Radio params OK` log line, then test bidirectional messaging with MeshCore phones.

## If it fails again

```bash
sudo systemctl status meshcored --no-pager -l
sudo journalctl -u meshcored -n 200 --no-pager
sudo gpioinfo gpiochip1 | grep -E "70|71"
sudo systemctl status meshtasticd   # is it holding the pins?
```

- GPIO `resource busy` -> meshtasticd or another process holds the GPIO lines. Stop it first.
- Radio goes deaf after startup -> radio params mismatch or standby bug. Check Kotlin app logs for `Radio params mismatch`.
- `Unknown response: code=0x88` -> harmless debug log forwarding, ignore.

## See also

- [Meshtastic runbook](./MESHTASTIC_RUNBOOK.md)
- The MeshCore and Meshtastic setup guides are kept outside this repository.
