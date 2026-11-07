# CardKb I2C Keyboard Setup for Orange Pi Zero 3

Setup for the M5Stack CardKB (I2C keyboard, address `0x5F`) on an Orange Pi Zero 3 running Armbian.

Navigation:
- embedded app overview: [`../README.md`](../README.md)

Linux applications expect `/dev/input/event*` devices, so a userspace driver reads key presses from the CardKb over I2C and injects them through Linux uinput as a virtual keyboard named `CardKb-I2C`. It works system-wide (console, apps, SSH).

| File in the repository | Installed to | Purpose |
|------|----------|---------|
| [`scripts/cardkb/cardkb-driver.py`](../../../scripts/cardkb/cardkb-driver.py) | `/opt/bitchat/cardkb-driver.py` | Driver |
| [`scripts/cardkb/cardkb.service`](../../../scripts/cardkb/cardkb.service) | `/etc/systemd/system/cardkb.service` | systemd unit (runs as root) |
| [`scripts/cardkb/install-cardkb.sh`](../../../scripts/cardkb/install-cardkb.sh) | n/a | Installer (`--uninstall` removes the driver and unit) |

## Hardware wiring

Connect the CardKb to the Orange Pi Zero 3's 26-pin header:

| CardKb Pin | Orange Pi Pin | Description |
|------------|---------------|-------------|
| VCC        | Pin 1 (3.3V)  | Power       |
| GND        | Pin 6 (GND)   | Ground      |
| SDA        | Pin 3 (GPIO 229 / PH5) | I2C Data |
| SCL        | Pin 5 (GPIO 228 / PH4) | I2C Clock |

## I2C configuration

1. Enable the `i2c3-ph` overlay in `/boot/armbianEnv.txt` (`sudo nano /boot/armbianEnv.txt`). Append `i2c3-ph` to the overlays line if other overlays exist:

   ```
   overlay_prefix=sun50i-h616
   overlays=i2c3-ph
   ```

2. Reboot, then verify `/dev/i2c-2` exists (I2C3 hardware becomes `i2c-2` because Linux numbers buses sequentially):

   ```bash
   sudo reboot
   ls -la /dev/i2c-*
   ```

   Expected: `/dev/i2c-0`, `/dev/i2c-1`, `/dev/i2c-2` (`crw-rw---- 1 root i2c 89, N`).

3. Scan for the CardKb. `5f` must appear at row 50, column f:

   ```bash
   sudo apt install i2c-tools
   sudo i2cdetect -y 2
   ```

   ```
        0  1  2  3  4  5  6  7  8  9  a  b  c  d  e  f
   50: -- -- -- -- -- -- -- -- -- -- -- -- -- -- -- 5f
   ```

I2C bus map: I2C0 internal system use; I2C1 internal (PMIC at 0x36); I2C2 created by `i2c3-ph` (GPIO header).

## Driver installation

```bash
cd /path/to/bitchatKmp/scripts/cardkb
sudo ./install-cardkb.sh
```

The installer checks the overlay, `/dev/i2c-2` and `0x5f`, installs the dependencies (`python3-pip`, `python3-dev`, `python3-smbus`, `build-essential`, `i2c-tools`, `python-uinput`, `smbus2`), loads `uinput` (persisted in `/etc/modules-load.d/uinput.conf`), installs the driver and unit, enables and starts `cardkb`. To install by hand, follow its functions in order.

## Verification

```bash
sudo systemctl status cardkb
sudo apt install evtest
sudo evtest                                # select "CardKb-I2C", press keys
ls /dev/input/by-id/ | grep -i card
```

## Protocol and polling

The CardKb sends one byte per key press, polled by the driver every 10 ms (100Hz).

| Byte | Key |
|------|-----|
| `0x00` | No key pressed |
| `0x08` / `0x0D` / `0x1B` / `0x7F` | Backspace / Enter / Escape / Delete |
| `0xB4` / `0xB5` / `0xB6` / `0xB7` | Left / Up / Down / Right |
| other | ASCII codes for letters, numbers and symbols |

## Troubleshooting

| Symptom | Check |
|---------|-------|
| `i2cdetect` shows nothing at `0x5F` | Wiring (SDA to Pin 3, SCL to Pin 5); 3.3V power, not 5V; `i2c3-ph` overlay enabled and system rebooted |
| `/dev/i2c-2` missing | Overlay in `/boot/armbianEnv.txt`; `dmesg \| grep i2c`; reboot after adding the overlay |
| Driver starts but no key events | `sudo journalctl -u cardkb -f`; `lsmod \| grep uinput`; manual read: `sudo python3 -c "import smbus2; b=smbus2.SMBus(2); print(hex(b.read_byte(0x5f)))"` |
| Permission denied | The service runs as root; use `sudo` for manual tests |

## References

- [Armbian Forum: I2C on Orange Pi Zero 3](https://forum.armbian.com/topic/31493-how-to-enable-i2c3-on-orange-pi-zero-3/)
- [linux-sunxi.org: Orange Pi Zero3](https://linux-sunxi.org/Xunlong_Orange_Pi_Zero3)
- [M5Stack CardKB Documentation](https://docs.m5stack.com/en/unit/cardkb)
