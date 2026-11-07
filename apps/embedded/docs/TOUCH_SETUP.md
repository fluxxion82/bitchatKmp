# Touch input on Orange Pi Zero 3

Navigation:
- embedded app overview: [`../README.md`](../README.md)

## Current HDMI/USB capacitive screen

The current screen provides HDMI video and USB touch (`QDtech MPI5001`); it uses no header GPIO or SPI.

- Keep CardKB enabled.
- Keep the LoRa SPI1 overlay (`spi1-cs1-lora` on a fresh board, `spi1-cs1-touch` on the first board), because it supplies the radio's CS1. See the [current PCB profile](ORANGEPI_ZERO3_PCB.md).
- The startup helper accepts a readable `QDtech MPI5001` or `XPT2046 Touchscreen` input node and a readable `CardKb-I2C` node; `BITCHAT_TOUCH_NAME` overrides the exact touch name. It waits at most 20 seconds, then starts with an accurate missing-device message. The app discovers touch capabilities independently.
- The explicit LoRa/USB runtime setup disables `xpt2046-touch.service` for this USB profile. Do not install or start the SPI-touch daemon below for the USB screen.
- The app unit retains `After=multi-user.target cardkb.service` ordering; it does not depend on the obsolete touchscreen daemon.

## Historical Elecrow resistive screen setup

The remaining sections record the previous GPIO/SPI XPT2046 setup, for that screen only. Header SPI bank labels have been corrected; physical pin 26 / PC10 / GPIO 74 below is the old screen's software chip select, never the LoRa RESET pin.

### Hardware

Orange Pi Zero 3 (Allwinner H618) with an Elecrow 5" HDMI 800x480 display; its XPT2046 (ADS7846-compatible) resistive controller is on SPI, not USB. No kernel driver is loaded, so a Python daemon (`xpt2046_touch.py`) reads SPI with a software CS, creates a uinput device and emits evdev touch events. The app (`TouchInput.kt`) reads `/dev/input/event0`.

### The three issues

| Issue | Cause | Solution |
|-------|-------|----------|
| SPI not enabled | Default device tree has SPI1 disabled | Hand-built overlay `spi1-enable` (step 1) |
| Chip select mismatch | Display expects T_CS on pin 26 (PC10); hardware SPI1 CS is pin 24 (PH9) | Software CS on GPIO 74 (PC10, pin 26); alternative: solder a jumper from pin 24 to pin 26 |
| SPI mode | Mode 2 returns Y and Z but X always 0; Mode 0 returns valid X, Y and Z | SPI Mode 0 |

Pins T_CLK 23, T_DIN 19 and T_DO 21 match the SPI1 header pins; only T_CS differs.

### Setup

#### 1. Enable SPI1 (one-time)

Create `/tmp/spi1-enable.dts` (`sudo nano /tmp/spi1-enable.dts`):

```dts
/dts-v1/;
/plugin/;

/ {
    compatible = "allwinner,sun50i-h618";

    fragment@0 {
        target-path = "/soc/spi@5011000";

        __overlay__ {
            status = "okay";
            #address-cells = <1>;
            #size-cells = <0>;

            spidev@0 {
                compatible = "rohm,dh2228fv";
                reg = <0>;
                spi-max-frequency = <1000000>;
            };
        };
    };
};
```

The `.dtbo` filename must start with `sun50i-h616-` to match the `overlay_prefix` in `/boot/armbianEnv.txt`, even though the chip is H618.

```bash
sudo apt install device-tree-compiler
sudo dtc -@ -I dts -O dtb -o /boot/dtb/allwinner/overlay/sun50i-h616-spi1-enable.dtbo /tmp/spi1-enable.dts
sudo nano /boot/armbianEnv.txt   # add or modify: overlays=spi1-enable
sudo reboot
ls /dev/spidev*                  # should show /dev/spidev1.0
```

#### 2. Software chip select on GPIO 74

To make it persistent, add the commands to `/etc/rc.local` or create a systemd service.

```bash
echo 74 | sudo tee /sys/class/gpio/export
echo out | sudo tee /sys/class/gpio/gpio74/direction
echo 1 | sudo tee /sys/class/gpio/gpio74/value   # CS inactive
```

#### 3. Dependencies and daemon

```bash
sudo apt install python3-spidev python3-evdev
```

Save the daemon as `~/xpt2046_touch.py`:

```python
#!/usr/bin/env python3
"""
XPT2046 SPI Touch to uinput daemon.
Reads touch events from XPT2046 via SPI and creates a virtual input device.
"""

import spidev
import time
from evdev import UInput, AbsInfo, ecodes

# Screen dimensions
SCREEN_WIDTH = 800
SCREEN_HEIGHT = 480

# Calibration values - adjust based on actual touch readings
X_MIN = 200
X_MAX = 3800
Y_MIN = 200
Y_MAX = 3800

# Touch detection thresholds for SPI Mode 0
Z_TOUCH_MIN = 100
Z_TOUCH_MAX = 2500

# GPIO chip select
GPIO_CS = "/sys/class/gpio/gpio74/value"

def cs_low():
    with open(GPIO_CS, "w") as f:
        f.write("0")
    time.sleep(0.0001)

def cs_high():
    time.sleep(0.0001)
    with open(GPIO_CS, "w") as f:
        f.write("1")

def map_value(value, in_min, in_max, out_min, out_max):
    if value < in_min:
        value = in_min
    if value > in_max:
        value = in_max
    return int((value - in_min) * (out_max - out_min) / (in_max - in_min) + out_min)

def main():
    print("[XPT2046] Starting touch daemon...")

    cs_high()
    time.sleep(0.01)

    spi = spidev.SpiDev()
    spi.open(1, 0)
    spi.max_speed_hz = 500000
    spi.mode = 0  # Mode 0 works for this setup

    capabilities = {
        ecodes.EV_ABS: [
            (ecodes.ABS_X, AbsInfo(value=0, min=0, max=SCREEN_WIDTH-1, fuzz=0, flat=0, resolution=0)),
            (ecodes.ABS_Y, AbsInfo(value=0, min=0, max=SCREEN_HEIGHT-1, fuzz=0, flat=0, resolution=0)),
            (ecodes.ABS_PRESSURE, AbsInfo(value=0, min=0, max=4095, fuzz=0, flat=0, resolution=0)),
        ],
        ecodes.EV_KEY: [ecodes.BTN_TOUCH],
    }

    ui = UInput(capabilities, name="XPT2046 Touchscreen", vendor=0x1234, product=0x5678)
    print(f"[XPT2046] Created uinput device: {ui.device.path}")

    was_touching = False

    try:
        while True:
            cs_low()
            x_resp = spi.xfer2([0xD0, 0x00, 0x00])
            y_resp = spi.xfer2([0x90, 0x00, 0x00])
            z_resp = spi.xfer2([0xB0, 0x00, 0x00])
            cs_high()

            raw_x = ((x_resp[1] << 8) | x_resp[2]) >> 3
            raw_y = ((y_resp[1] << 8) | y_resp[2]) >> 3
            raw_z = ((z_resp[1] << 8) | z_resp[2]) >> 3

            is_touching = (Z_TOUCH_MIN < raw_z < Z_TOUCH_MAX and
                           raw_x > 50 and raw_y < 4000)

            if is_touching:
                screen_x = map_value(raw_x, X_MIN, X_MAX, 0, SCREEN_WIDTH - 1)
                screen_y = map_value(raw_y, Y_MIN, Y_MAX, 0, SCREEN_HEIGHT - 1)

                if not was_touching:
                    ui.write(ecodes.EV_KEY, ecodes.BTN_TOUCH, 1)

                ui.write(ecodes.EV_ABS, ecodes.ABS_X, screen_x)
                ui.write(ecodes.EV_ABS, ecodes.ABS_Y, screen_y)
                ui.write(ecodes.EV_ABS, ecodes.ABS_PRESSURE, raw_z)
                ui.syn()
                was_touching = True

            elif was_touching:
                ui.write(ecodes.EV_KEY, ecodes.BTN_TOUCH, 0)
                ui.write(ecodes.EV_ABS, ecodes.ABS_PRESSURE, 0)
                ui.syn()
                was_touching = False

            time.sleep(0.01)  # ~100Hz polling

    except KeyboardInterrupt:
        pass
    finally:
        ui.close()
        spi.close()

if __name__ == "__main__":
    main()
```

#### 4. Permissions, start, run

```bash
sudo chmod 666 /dev/uinput
python3 ~/xpt2046_touch.py   # foreground, for testing
nohup python3 -u ~/xpt2046_touch.py > /tmp/xpt2046.log 2>&1 &
sudo chmod 666 /dev/input/event0   # after the daemon creates it
sudo ./bitchat-embedded.kexe
```

The app detects the touch device at `/dev/input/event0`.

### Calibration

Adjust `X_MIN`, `X_MAX`, `Y_MIN`, `Y_MAX` in the daemon per display: run it with debug output, touch the four corners, note the raw X/Y values and update the MIN/MAX values. Typical raw ranges (12-bit ADC, noisy edges): X 200-3800, Y 200-3800, Z (pressure) 100-2500 touching and 0-50 not touching.

### Troubleshooting

| Symptom | Check |
|---------|-------|
| No `/dev/spidev1.0` | SPI overlay enabled in `/boot/armbianEnv.txt`; reboot after changes |
| Touch not detected (all zeros) | GPIO 74 set up as output; SPI wiring (CLK, MOSI, MISO); try SPI modes 0, 1, 2, 3 |
| Coordinates wrong | Swap `X_MIN`/`X_MAX` or `Y_MIN`/`Y_MAX` to flip an axis; adjust calibration values |
| App does not see touch device | Daemon running (`ps aux \| grep xpt2046`); device exists (`ls -la /dev/input/event*`); permissions on `/dev/input/event0` |

## Orange Pi Zero 3 GPIO reference

The Orange Pi Zero 3 has a 26-pin header (not 40-pin like Raspberry Pi). Key pins for SPI1:

| Pin | Function | GPIO |
|-----|----------|------|
| 19  | SPI1_MOSI | PH7 / GPIO 231 |
| 21  | SPI1_MISO | PH8 / GPIO 232 |
| 23  | SPI1_CLK  | PH6 / GPIO 230 |
| 24  | SPI1_CS1  | PH9 / GPIO 233 (hardware CS) |
| 26  | GPIO      | PC10 (software CS for Elecrow) |

GPIO number formula: `GPIO = (letter - 'A') * 32 + pin`. PC10 = (2 * 32) + 10 = 74.

## References

- [XPT2046 Datasheet](https://www.sparkfun.com/datasheets/LCD/ads7846.pdf) (ADS7846 compatible)
- [Orange Pi Zero 3 GPIO](http://www.orangepi.org/html/hardWare/computerAndMicrocontrollers/details/Orange-Pi-Zero-3.html)
- [Elecrow 5" HDMI Display](https://www.elecrow.com/5-inch-hdmi-800-x-480-capacitive-touch-lcd-display-for-raspberry-pi-pc-sony-ps4.html)
