# Meshtastic Runbook (Orange Pi Zero 3 + BitChat KMP)

> **Historical record — corrected September 10, 2026.** These are observations and commands from the earlier bring-up, not current installation instructions. Use [the current PCB profile](ORANGEPI_ZERO3_PCB.md) and the MeshCore and Meshtastic setup guides, kept outside this repository. The earlier claim “GPIO 71 = physical pin 7” is incorrect: GPIO 71 is header 22; header 7 is PC9/GPIO 73, shared with the PMIC interrupt. Current software omits radio reset and must not unexport, pulse, or take over either line. Both daemon configurations use SPI1.1. GPIO 71 in the historical software configuration does not establish a physical change to the custom PCB. The February Meshtastic recovery used an Adafruit breakout; the older measurements and outcomes below have not been reinterpreted as current PCB tests.

The app now owns protocol startup from its saved settings. Historical commands below that start a daemon, send messages, or change RF settings require a separate maintenance context; they are not the current installation workflow. The retained reset hook is now an explicit no-op, and the default diagnostic is read-only.

This runbook documents how Meshtastic was brought up end-to-end (direct daemon sends and BitChat app sends).

## Scope and layout

Platform: Orange Pi Zero 3; LoRa class SX1276/RFM95-compatible; app: `bitchatKmp` embedded target; daemon: `meshtasticd`, built from firmware source. On the Pi:

| Item | Location |
|---|---|
| Firmware source | `~/firmware` (`fluxxion82/firmware`, branch `orangepi-rfm95w`) |
| Build venv/tooling | `~/meshtastic-build` |
| Runtime binary | `/usr/bin/meshtasticd` |

Use the fork branch to reproduce the exact Orange Pi behavior (it also tracks Pi-only patch snapshots under `orangepi/runtime-captures/`: `LinuxGPIOPin.cpp.patched` and `SX127x.cpp.patched`):

```bash
git clone -b orangepi-rfm95w --recursive https://github.com/fluxxion82/firmware.git
```

## Known-good baseline

`spidev: spidev1.1`; IRQ: line 70; RESET: line 71 (pin 7); `spiSpeed: 500000`. Test board during recovery: Adafruit RFM9X breakout.

## 1. Build and install meshtasticd

```bash
cd ~
python3 -m venv ~/meshtastic-build
source ~/meshtastic-build/bin/activate
pip install -U pip platformio
cd ~/firmware
pio run -e native
sudo systemctl stop meshtasticd || true
sudo cp .pio/build/native/meshtasticd /usr/bin/meshtasticd
sudo chmod +x /usr/bin/meshtasticd
```

## 2. Configure LoRa pins and SPI

Create or update `/etc/meshtasticd/config.d/lora-rfm95w-opi3.yaml`:

```yaml
Lora:
  Module: RF95
  spidev: spidev1.1
  spiSpeed: 500000
  gpiochip: 1
  IRQ:
    pin: 70
    gpiochip: 1
    line: 70
  Reset:
    pin: 71
    gpiochip: 1
    line: 71
```

## 3. Reset script

GPIO line-ownership issues caused daemon aborts during recovery. For stabilization testing, `/usr/local/bin/reset-lora.sh` was a no-op prestart script, which avoids libgpiod contention while isolating RF behavior:

```bash
#!/bin/bash
set -euo pipefail
echo "LoRa reset skipped (stabilization mode)"
```

The tracked `scripts/meshtastic/reset-lora.sh` is also a no-op but differs in its message (`LoRa software reset disabled: PCB RESET shares the PMIC interrupt; no GPIO is driven`), so the inline script is kept.

## 4. Start and validate

```bash
sudo systemctl reset-failed meshtasticd
sudo systemctl start meshtasticd
sudo systemctl status meshtasticd --no-pager -l
sudo journalctl -u meshtasticd -n 120 --no-pager
```

Healthy indicators: `RF95 init success` and `API server listen on TCP port 4403`.

## 5. Direct TCP tests (script `~/meshtastic_send.py`)

```bash
python3 ~/meshtastic_send.py --host 127.0.0.1 --port 4403 --info
python3 ~/meshtastic_send.py --host 127.0.0.1 --port 4403 --channels
python3 ~/meshtastic_send.py --host 127.0.0.1 --port 4403 "bikTwo-direct-test"
```

## 6. Frequency slot and HackRF

`lora.channel_num` changes the RF frequency. Slot 20 (US band) is about 906.875 MHz; verify in the logs `Radio freq=906.875` and `channel_num: 20`.

```bash
~/meshtastic-build/bin/meshtastic --host 127.0.0.1 --set lora.channel_num 20
~/meshtastic-build/bin/meshtastic --host 127.0.0.1 --get lora.channel_num
```

## 7. BitChat integration

The BitChat Meshtastic path takes its channel config from `MeshtasticProtocol` constants, which hardcode the channel name and PSK (for example `bikTwo`). If you change name or PSK in app code, all peers must match name, PSK and LoRa params.

## 8. Repro on a new device

Wire the SX1276/RFM95-class board to SPI1 + DIO0 + RESET, apply overlays and confirm `spidev1.1` exists, then follow sections 1, 2, 4 and 5 (healthy: `RF95 init success`, TCP 4403). Optionally set slot 20 (section 6), then test BitChat app send and receive.

## 9. If it fails again

```bash
sudo systemctl status meshtasticd --no-pager -l
sudo journalctl -u meshtasticd -n 200 --no-pager
gpioinfo | grep -E 'line\s+70:|line\s+71:'
```

- `RF95 begin ... -2` / `No RF95 radio` -> SPI/radio comm issue.
- `line request is null` / `resource busy` -> reset GPIO ownership conflict.
