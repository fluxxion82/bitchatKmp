# Bitchat Embedded

Kotlin/Native `linuxArm64` binary that runs bitchat on an Orange Pi Zero 3 with an HDMI/USB capacitive touch display and an M5Stack CardKB I2C keyboard. The older Elecrow SPI resistive screen is still supported. No JVM, no desktop environment.

Rendering is DRM/GBM/EGL with upstream Skiko (`skiko-linuxarm64:0.150.1`, whose bundled Skia is EGL-only since 0.9.47).

## LoRa and the current PCB

Use the [Orange Pi Zero 3 PCB profile](docs/ORANGEPI_ZERO3_PCB.md): SPI1.1, DIO0 GPIO 70/header 11, no software reset. RESET physically reaches header 7/GPIO 73, shared with the PMIC interrupt. Software must drive neither that line nor the unrelated GPIO 71. SPI1 needs the `spi1-cs1-lora` overlay on a fresh board (the first board keeps its hand-built `spi1-enable` + `spi1-cs1-touch`), even when touch uses USB.

The saved Settings → LoRa selection picks the radio owner at startup: MeshCore (`meshcored`/TCP 5000), Meshtastic (`meshtasticd`/TCP 4403) or direct BitChat SPI. The daemon units stay installed but disabled at boot; `bitchat.service` stays enabled. The old environment/config-file overrides are unused. A failed shutdown of the old owner blocks a new start. A failed initialization allows a fresh, bounded, explicit retry without claiming a connected radio.

Radio runtime changes use the audit/apply workflow in `scripts/configure-pi-lora.sh --help`, separate from app deployment. It makes backups and keeps identities, channels, credentials and the saved protocol. For the default read-only probe see [LoRa testing](../../scripts/LORA_TESTING.md). Protocol initialization and over-the-air messages need their own verification.

## Prerequisites

- **macOS** (Apple Silicon or Intel): the Kotlin/Native cross-compiler runs on macOS and targets linuxArm64
- **Docker**: extracts Linux ARM64 headers and libraries from Debian packages

## Building

### 0. Forked Compose and Koin artifacts (one-time)

Compose Multiplatform and Koin have no upstream `linuxArm64` artifacts. Local forks must be built and published to `~/.m2` before this module resolves. The forks are listed in the root README's [Forks section](../../README.md#forks).

Skiko needs nothing. It comes from Maven Central as `org.jetbrains.skiko:skiko-linuxarm64:0.150.1` (pinned by `embedded.skikoVersion` in `gradle.properties`). Since 0.9.47 its Skia is built with `skia_use_egl=true`, so `DirectContext.makeGL()` loads GL through `eglGetProcAddress`: no X11/GLX, no Skiko fork.

### 1. Create the sysroot (one-time)

The compiler runs on macOS but needs Linux ARM64 headers (cinterop) and shared libraries (linking). Extract them from Debian bookworm packages into `sysroot/`. From `bitchatKmp/`:

```bash
docker run --rm --platform linux/arm64 \
  -v "$(pwd)/apps/embedded/sysroot":/out \
  arm64v8/debian:bookworm bash -c '
    apt-get update -qq && \
    cd /tmp && \
    apt-get download libdrm-dev libgbm-dev libegl-dev libgles-dev linux-libc-dev libc6-dev \
      libdrm2 libgbm1 libegl1 libegl-mesa0 libgles2 libglvnd0 libglapi-mesa \
      libfontconfig1 libfontconfig-dev libfreetype6 libfreetype-dev libpng16-16 libpng-dev \
      zlib1g zlib1g-dev libbz2-1.0 libbz2-dev libexpat1 libexpat1-dev \
      libgl1 libgl-dev libglx0 libglx-dev libglx-mesa0 \
      libx11-6 libx11-dev libxext6 libxcb1 libxcb1-dev \
      2>/dev/null && \
    for f in *.deb; do dpkg-deb -x "$f" /out; done && \
    echo "Sysroot created successfully"
  '
```

It creates `apps/embedded/sysroot/` with `usr/include/` (C headers for DRM, GBM, EGL, GLES2, evdev, I2C) and `usr/lib/aarch64-linux-gnu/` (ARM64 libraries for linking). The directory is gitignored: recreate it on each machine.

### 2. Build the binary

```bash
./gradlew -Pembedded.enabled=true :apps:embedded:compose:linkDebugExecutableLinuxArm64
./gradlew -Pembedded.enabled=true :apps:embedded:compose:linkReleaseExecutableLinuxArm64
```

Output: `apps/embedded/compose/build/bin/linuxArm64/{debug,release}Executable/bitchat-embedded.kexe`.

## Deploying to the device

### Device setup (one-time)

Flash **Armbian Minimal / IOT** for Orange Pi Zero 3 onto an SD card, connect the Elecrow 5" display through a micro-HDMI adapter, boot, and install the runtime libraries:

```bash
sudo apt update
sudo apt install libdrm2 libgbm1 libegl-mesa0 libgles2-mesa libfontconfig1 libfreetype6 \
  libpng16-16 zlib1g libbz2-1.0 libexpat1 libgl1 libglx-mesa0 libx11-6 libxcb1
```

Check that DRM exists with `ls /dev/dri/card*`.

### One-time device preparation

Needs the password once. Run on the device as the account you ssh in as (`$USER`):

```bash
sudo mkdir -p /opt/bitchat/releases && sudo chown "$USER:$USER" /opt/bitchat/releases
sudo install -o "$USER" -g "$USER" -m 644 /dev/null /opt/bitchat/bitchat.service   # placeholder; the script overwrites it in place
sudo usermod -aG systemd-journal "$USER"                                           # journal read access for the post-restart check
```

Also add a sudoers entry that lets the ssh user run, without a password, `systemctl daemon-reload`, `systemctl {start,stop,restart,status,enable,disable,is-active} bitchat.service` and `install -m 644 -o root -g root /opt/bitchat/bitchat.service /etc/systemd/system/bitchat.service`.

Key-based ssh must work (`-o BatchMode=yes`). The user must be in the `video`, `render` and `input` groups. The post-restart check runs `journalctl` and `systemctl is-active`/`show` without sudo, so the user needs journal read access (the `systemd-journal` group above). Reconnect after `usermod` so the group applies.

### Deploy

No device, account or address is checked into this repository. Point the script at yours with `PI_HOST` (an ssh destination: `user@host`, or a `Host` alias from `~/.ssh/config`) or `--host`. Both are unset by default and the script refuses to run without one. The unit's account is the user part of that target (`PI_HOST=pi@box` installs `User=pi`). Set `PI_USER` (and `PI_GROUP`, default the same) for a bare host or alias.

```bash
export PI_HOST=user@orangepi            # required; or pass --host to every invocation
scripts/deploy-pi.sh                    # debug build to $PI_HOST
scripts/deploy-pi.sh --release          # release build
scripts/deploy-pi.sh --no-build         # reuse the existing link output (sidecar must match the kexe)
scripts/deploy-pi.sh --no-restart       # upload, verify and switch current; do not install/restart the unit
scripts/deploy-pi.sh --dry-run          # build and stage locally, print BUILD_INFO and SHA256SUMS, no ssh
scripts/deploy-pi.sh --host user@host   # one-off target, overrides $PI_HOST
PI_USER=pi scripts/deploy-pi.sh --host orangepi   # ssh alias: name the account explicitly
```

The script, in order:

1. Runs `./gradlew -Pembedded.enabled=true :apps:embedded:compose:link{Debug,Release}ExecutableLinuxArm64`.
2. Reads the `bitchat-embedded.build-info` sidecar next to the kexe and checks the kexe's SHA-256 against it.
3. Stages the kexe, `compose-resources/`, `systemd/bitchat.service` (placeholders `__BITCHAT_USER__`/`__BITCHAT_GROUP__` filled from `PI_USER`/`PI_GROUP`), `systemd/wait-for-input-devices.sh`, `systemd/bluetooth.service.d/bitchat-ble.conf` (as `bluetooth-bitchat-ble.conf`), `BUILD_INFO` and `SHA256SUMS`.
4. rsyncs the stage to `/opt/bitchat/releases/<sha12>[-dirty]-<build>-<digest8>/`.
5. Runs `sha256sum -c` and `bitchat-embedded.kexe --version` on the device. The output must equal the sidecar's `identity=` line.
6. Swaps the `/opt/bitchat/releases/current` symlink atomically.
7. Installs the unit through the sudoers rule and reloads systemd.
8. Re-reads `After=` of `bitchat.service` and `multi-user.target`. Warns loudly, never fatally, if the ordering cycle is back (see "Boot ordering").
9. Enables and restarts the unit.
10. Polls the new invocation's journal for the same identity line, then polls about four more seconds (two 2 s polls) to confirm the unit is still `active` under the same invocation.
11. Checks that the installed bluetoothd drop-in matches the shipped copy and that the running `bluetoothd` has its command line. Warns, never fails, with the fixing command (see "Pairing prompts on iPhones").

On a clean tree a second run is UP-TO-DATE in Gradle, reuses the release directory and rewrites only `BUILD_INFO` and `SHA256SUMS`.

The four seconds only prove the process started. Koin, DRM/EGL, Skia and input setup come later. After a deploy, especially `--release`, run the startup smoke. It restarts the unit and requires the identity line, `[Renderer] Skia DirectContext created` and `[Main] Entering event-driven loop` from one invocation, then 30 s more with the same invocation and no `Uncaught Kotlin exception` (`--help` for options):

```bash
scripts/embedded-smoke.py --build release   # uses $PI_HOST like deploy-pi.sh; exit 0 only if it came all the way up
```

Release links use Kotlin/Native 2.5.0-Beta1, which carries the KT-88544 fix, so they need no compiler workaround. `scripts/verify.sh embedded` links both build types.

### Release layout on the device

```
/opt/bitchat/releases/
├── 73fdbbf4f5ce-debug-5222940b/      # <sha12>[-dirty]-<debug|release>-<digest8 of the payload>
│   ├── bitchat-embedded.kexe
│   ├── compose-resources/            # must sit beside the binary (resolved via /proc/self/exe)
│   ├── bitchat.service
│   ├── wait-for-input-devices.sh     # ExecStartPre=; waits for CardKB and touch, always exits 0
│   ├── bluetooth-bitchat-ble.conf    # bluetoothd drop-in; installed once by hand (see "Pairing prompts on iPhones")
│   ├── BUILD_INFO                    # sidecar fields + release, deployed_from, deployed_at
│   └── SHA256SUMS
└── current -> /opt/bitchat/releases/73fdbbf4f5ce-debug-5222940b
```

`bitchat-embedded.kexe --version` prints the identity line and exits without opening DRM, e.g. `bitchat-embedded 1.0.0 (73fdbbf4f5ce, reentry/session-2, clean, debug, built 2026-09-06T21:16:43-07:00)`. The service logs the same line as its second journal line.

Every deploy also points `~/bitchat-embedded.kexe` at `/opt/bitchat/releases/current/bitchat-embedded.kexe`. It is a symlink, never a copy: `/proc/self/exe` resolves symlinks fully, so the app still finds `compose-resources/` beside the real path. A regular file already there (a hand-copied binary with no `compose-resources/`, which fails with `MissingResourceException`) is renamed once to `~/bitchat-embedded.kexe.stale-<date>`; delete it whenever you like. On the device:

```bash
~/bitchat-embedded.kexe --version          # safe any time: --version exits before touching DRM
sudo systemctl stop bitchat.service        # the service holds DRM master; stop it before running the app by hand
~/bitchat-embedded.kexe
sudo systemctl start bitchat.service       # hand it back afterwards
```

### One app per board

Without the `stop`, the hand-run copy is refused. Both embedded binaries take one lock (`SingleInstanceLock` in `:apps:embedded`, a `flock` on `~/.bitchat/instance.lock`). The second prints `another bitchat embedded app is running (bitchat-embedded, pid 700)` on stderr and exits with status 75 before touching DRM, the radio or Bluetooth. `bitchat.service` has `RestartPreventExitStatus=75`, so a unit refused that way goes to `failed` instead of retrying. Details: [`tui/README.md`](tui/README.md#one-app-per-board).

### State directory check

Before the lock, both binaries check the directory their state lives in. They print one line on stderr and exit with status 78 (`status=78/CONFIG` in `systemctl status`) when it is not their user's own, e.g. `bitchat-tui: /home/u/.bitchat belongs to uid 0, not to the user this app runs as (uid 1000); not starting`. Causes: `HOME` unset or not absolute, `~/.bitchat` owned by someone else, or `~/.bitchat` a symbolic link. The identity keys are written there, so nothing starts on a directory whose owner could swap them.

The units keep restarting and the app comes up by itself once the directory is fixed (`sudo chown -R "$USER": ~/.bitchat`, or replace the link with the directory). The directories inside it (`prefs`, `settings`, `tor`, `data`, incoming files) are held to the same rule by the data layer when it first needs each one. A refusal there is an exception naming the directory during startup, not this line.

### Boot ordering

`bitchat.service` is `After=multi-user.target cardkb.service`. Naming the target there is load-bearing. The USB profile no longer depends on `xpt2046-touch.service`. `cardkb.service` is the CardKB I2C-to-uinput daemon, tracked at `scripts/cardkb/cardkb.service` (installed by `scripts/cardkb/install-cardkb.sh`). `xpt2046-touch.service` is the touch daemon and exists only on the device. Both are `After=multi-user.target` and `WantedBy=multi-user.target`.

The measured rule: systemd adds an implicit `After=` from a target to every unit it `Wants`, unless an ordering dependency between them already exists, which suppresses the implicit edge. On the device:

```
multi-user.target After bitchat.service        -> YES   (while bitchat.service declared no ordering with the target)
multi-user.target After cardkb.service         -> no    (suppressed: cardkb.service is After=multi-user.target)
multi-user.target After xpt2046-touch.service  -> no    (suppressed the same way)
```

Dropping `multi-user.target` from `After=` while keeping `After=cardkb.service` left the implicit target -> bitchat edge and closed the cycle bitchat -> cardkb -> multi-user.target -> bitchat. systemd breaks a cycle by deleting a job, and at the next boot it deleted `bitchat.service/start` (`multi-user.target: Found ordering cycle ... Job bitchat.service/start deleted`). `systemctl restart` does not exercise this, which is why the deploy's post-restart check passed. `deploy-pi.sh` re-runs the same two `systemctl show -p After` queries after installing the unit and prints an ERROR banner if the cycle is back.

### Input devices at startup

The app scans for input devices once (`KeyboardInput.findKeyboardDevice`, `TouchInput.findTouchDevice`). So `ExecStartPre` runs `wait-for-input-devices.sh` (shipped in the release directory; `TimeoutStartSec=120` covers it). It waits up to 20 s for `CardKb-I2C` and either `QDtech MPI5001` or `XPT2046 Touchscreen` (`BITCHAT_TOUCH_NAME` overrides the touch name) to appear in `/sys/class/input/event*/device/name` (the name is on the parent input device), and for their `/dev/input/event*` node to be readable (udev sets permissions asynchronously). It always exits 0 and logs what was missing if it gave up. By hand, with an optional timeout:

```bash
/opt/bitchat/releases/current/wait-for-input-devices.sh 5
```

### After a reboot

Autostart is only proven by a reboot. Afterwards, on the device:

```bash
journalctl -b -g 'ordering cycle'      # must print nothing
systemctl is-active bitchat.service    # active
journalctl -b -u bitchat.service       # ExecStartPre notice (if any), identity line, [Main] Entering event-driven loop
```

### Logs, state and rollback

On the device:

```bash
journalctl -u bitchat.service -f                                   # follow the app log
systemctl is-enabled bitchat.service; systemctl is-active bitchat.service   # no sudo needed
ls /opt/bitchat/releases                                           # pick an older release, then:
ln -sfn /opt/bitchat/releases/<old> /opt/bitchat/releases/current.tmp \
  && mv -T /opt/bitchat/releases/current.tmp /opt/bitchat/releases/current \
  && sudo systemctl restart bitchat.service
```

A deploy prints the rollback command only when it replaced a different previous release. Old release directories are never deleted; remove them by hand.

At startup the binary prints its identity, opens `/dev/dri/card0`, picks the connected display mode, brings up GBM/EGL and Skia, opens the touch and CardKB evdev devices and enters the Compose render loop. `[Main] Entering event-driven loop` in the journal means it got that far.

### Keyboard logging

`BITCHAT_INPUT_DEBUG` is read once at startup and only after `BuildIdentity.isDebug`, so release builds log no keyboard events whatever it is set to. Debug builds (the `deploy-pi.sh` default) have three states:

| `BITCHAT_INPUT_DEBUG` | per key-down | |
|---|---|---|
| unset (default) or any other value | nothing after the first key | one `[Keyboard] first key event received (class=..., consumed=...); per-key logging off` line on the very first key-down, then silence |
| `classes` | `[Keyboard] class=<modifier\|control\|printable> consumed=<true\|false>` | which kind of key, never which key |
| `keys` | `[Keyboard] evdev=... key=... codePoint=... mods=... consumed=...` | the typed text itself |

The journal is persistent, so per-key logging is opt-in. Even the class-only trace leaks message and password length, capitalisation pattern and inter-keystroke timing, and `=keys` keylogs everything typed. Never set either while typing messages, passwords or other secrets, and unset it afterwards. The startup banner names the active mode. `KeyboardEventData.toString()` is redacted (no key code, no code point) so a stray `println("$event")` cannot reintroduce a keylogger.

### Pairing prompts on iPhones

bitchat never needs an encrypted or bonded link (Noise encrypts the payload), but bluetoothd's own GATT client reads more than the bitchat service. On every LE link (the one gattlib opens with `Device1.Connect()` and a phone's link to our GATT server alike) bluetoothd discovers the peer's whole database and hands each service it recognises (Battery, GAP, Device Information, HID, LE Audio, ...) to that profile plugin, which reads and subscribes. An iPhone answers some of those with `Insufficient Authentication`. bluetoothd then raises the link's security itself, the kernel sends `SMP: Pairing Request`, and the phone shows a pairing dialog that cannot succeed (no agent is registered; bluetoothd logs `new_auth() No agent available for request type 2`), again on every reconnect. Neither our code nor gattlib can narrow that discovery: it happens inside `Device1.Connect()`.

`systemd/bluetooth.service.d/bitchat-ble.conf` starts bluetoothd without those plugins. It overrides `ExecStart=`, so check the path first, then install it once (needs the password) after a deploy has put the copy in the release directory:

```bash
systemctl cat bluetooth.service | grep '^ExecStart='    # must be /usr/libexec/bluetooth/bluetoothd
sudo install -D -m 644 -o root -g root /opt/bitchat/releases/current/bluetooth-bitchat-ble.conf \
  /etc/systemd/system/bluetooth.service.d/bitchat-ble.conf
sudo systemctl daemon-reload && sudo systemctl restart bluetooth.service && sudo systemctl restart bitchat.service
journalctl -b -u bluetooth.service | grep 'Excluding (cli)'    # one line per disabled plugin this BlueZ has
```

Restarting bluetoothd drops bitchat's advertisement and GATT application, hence the bitchat restart. Every deploy re-checks the installed file and the running command line and prints a WARNING with the fix if either drifted (a reflash, a BlueZ package that moves bluetoothd).

To confirm on hardware, capture while an iPhone running bitchat connects and exchanges messages, then read it back on the device:

```bash
sudo btmon -w /tmp/ble.btsnoop                                                  # Ctrl-C when done
btmon -r /tmp/ble.btsnoop | grep -c 'SMP:'                                      # must print 0
btmon -r /tmp/ble.btsnoop | grep -E 'Insufficient (Authentication|Encryption)'  # must print nothing
btmon -r /tmp/ble.btsnoop | grep -iE -A2 'f47b5e2d|ATT: (Read|Write) Request'   # bitchat's handle range, then every handle read or written
sudo rm /tmp/ble.btsnoop                                                        # btmon writes it as root
```

The capture still shows bluetoothd discovering the phone's whole database (`Read By Group Type`, `Read By Type`, `Find Information`) and using the phone's Generic Attribute service (Service Changed, Database Hash, Client Supported Features), as every GATT client does. None of that is protected. Every other read or write must fall inside the bitchat service's handle range.

## Architecture

DRM/KMS with Compose Multiplatform:

```
Compose UI (@Composable functions)
    |
    v
CanvasLayersComposeScene -- Compose scene management
    |
    v
Skia DirectContext (EGL backend) -- 2D graphics rendering
    |
    v
OpenGL ES 3.1 (Mali-G31 Panfrost) -- GPU rendering
    |
    v
EGL surface -- OpenGL ES context on GBM
    |
    v
GBM (buffer management) -- double-buffered surface
    |
    v
DRM (/dev/dri/card0) -- kernel mode setting, scanout
    |
    v
HDMI Display (800x480 @ 60Hz)
```

### Source files

```
src/linuxArm64Main/kotlin/com/bitchat/embedded/
    Main.kt                     -- entry point, Compose scene, event loop (select on DRM, touch, keyboard)
    State.kt                    -- render state: subsystems, scene, render-request flag, buffer tracking
    PageFlip.kt                 -- page-flip handler, per-frame render, initial render
    FlushCoroutineDispatcher.kt -- queues Compose tasks so they run on the main thread when flushed
    Drm.kt                      -- DRM device, connector, CRTC, mode selection
    DrmFramebuffer.kt           -- DRM framebuffer per GBM buffer object, cached in its user data
    Gbm.kt                      -- GBM device + surface for buffer management
    Egl.kt                      -- EGL display, context, surface initialization
    Renderer.kt                 -- Skia DirectContext and per-frame rendering
    TouchInput.kt               -- evdev touch device discovery, calibration, events
    KeyboardInput.kt            -- evdev keyboard device discovery and key events
```

### cinterop definitions

```
src/nativeInterop/cinterop/
    drm.def    -- xf86drm.h, xf86drmMode.h
    gbm.def    -- gbm.h
    egl.def    -- EGL/egl.h, EGL/eglext.h
    gles2.def  -- GLES2/gl2.h
    evdev.def  -- linux/input.h (touch and keyboard input)
    select.def -- sys/select.h fd_set helpers for the event loop
    i2c.def    -- linux/i2c-dev.h (defined but unused: CardKB reaches the app as an evdev device)
```

## Troubleshooting

- **`Could not find kotlin-native-prebuilt-...-linux-aarch64.tar.gz`**: you are building inside an ARM64 container. The compiler runs only on macOS and Linux x86_64; build on the Mac (the sysroot supplies the ARM64 headers and libraries).
- **`unable to find library -ldrm`**: the sysroot is missing; run the Docker command from step 1.
- **`undefined reference: stat64@GLIBC_2.33`**: the `--allow-shlib-undefined` linker flag is missing. It is set in `build.gradle.kts`; the glibc symbols resolve at runtime on the device.
- **Blank screen on device**:
  - DRM exists: `ls /dev/dri/card*`; another process holds it: `sudo fuser /dev/dri/card0`
  - Service log: `journalctl -u bitchat.service -n 50`; look for `[DRM]`, `[EGL]`, `[Touch]`, `[Keyboard]` lines before `[Main] Entering event-driven loop`
  - Run by hand with the service stopped: `sudo systemctl stop bitchat.service && /opt/bitchat/releases/current/bitchat-embedded.kexe`
  - GPU libraries: `apt install mesa-utils && eglinfo`
