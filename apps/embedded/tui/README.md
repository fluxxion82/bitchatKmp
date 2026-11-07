# Embedded terminal UI deployment

The Mosaic terminal UI board. It is independent of the Compose board: its README, `/opt/bitchat/releases` and `bitchat.service` are separate and unchanged.

`apps:embedded:tui:linkDebugExecutableLinuxArm64` produces (the release task uses `releaseExecutable`):

```text
apps/embedded/tui/build/bin/linuxArm64/debugExecutable/bitchat-tui.kexe
apps/embedded/tui/build/bin/linuxArm64/debugExecutable/bitchat-tui.build-info
```

The sidecar records the binary SHA-256 and its `identity=` line. `bitchat-tui.kexe --version` prints that line and exits before opening `/dev/tty`, initializing Mosaic or touching Bluetooth, so the deployer's non-PTY SSH check is safe.

## Deploy

No device name or account is stored in this repository. Set `PI_HOST` to an SSH destination or pass `--host`; key-based SSH must work in BatchMode. `PI_USER` defaults to the user part of `user@host` and must be set for a bare host or alias. `PI_GROUP` defaults to `PI_USER`.

```bash
export PI_HOST=user@tui-pi
scripts/deploy-pi.sh --ui tui
scripts/deploy-pi.sh --ui tui --release
scripts/deploy-pi.sh --ui tui --no-build
scripts/deploy-pi.sh --ui tui --no-restart
scripts/deploy-pi.sh --ui tui --dry-run
PI_USER=user scripts/deploy-pi.sh --ui tui --host tui-pi
```

Each release is staged under `/opt/bitchat-tui/releases/<sha12>[-dirty]-<debug|release>-<digest8>/` and selected by an atomic `/opt/bitchat-tui/releases/current` symlink. It holds the executable, launcher, tmux config, attach script, rendered `bitchat-tui.service`, `bluetooth-bitchat-ble.conf`, `BUILD_INFO` and `SHA256SUMS`. The digest covers the payload, not the deployment timestamp in `BUILD_INFO`.

`--dry-run` builds and stages locally and prints the release, `BUILD_INFO`, manifest and staged size. No SSH, rsync, link change, unit install or restart.

## Owner setup before the first deploy

Run once on the device with the owner's password (replace `sterling` only if the deploy account differs):

```sh
sudo install -d -o sterling -g sterling -m 755 /opt/bitchat-tui /opt/bitchat-tui/releases
sudo install -o sterling -g sterling -m 644 /dev/null /opt/bitchat-tui/bitchat-tui.service
sudo usermod -aG systemd-journal sterling
sudo apt install tmux
sudo systemctl enable --now getty@tty2.service
# Only give tty1 away once tty2 really has a login on it: the && is load-bearing. Run this over SSH,
# or from tty2 itself - stopping tty1's getty kills a login session on tty1.
systemctl is-active getty@tty2.service && sudo systemctl disable --now getty@tty1.service
```

`bitchat-tui.service` owns tty1: its launcher and console tmux client use it, and the app runs in tmux's pty. There is no login on tty1. At the device, `Alt+F2` (or `Alt+Right`) switches to the tty2 login console and `Alt+F1` switches back. Without tty2 (or another console), SSH is the only way in if the TUI fails. Reconnect after `usermod` so journal permissions apply.

`Ctrl+C` only restarts the app (`Restart=always`, back after five seconds). To stop it, run `sudo systemctl stop bitchat-tui.service` from tty2 or SSH, and `start` to bring it back. To return tty1 to a login console after disabling the TUI:

```sh
sudo systemctl enable --now getty@tty1.service
```

Without tmux the launcher runs the kexe directly on tty1; SSH attach is then unavailable until `sudo apt install tmux` and a restart.

The deploy runs privileged steps with `sudo -n`, so the deploy account needs a sudoers allowlist. A board that only runs the terminal UI has none (the terminal UI board had none on 2026-10-04: `/etc/sudoers.d` held only its `README`). Create it with `sudo visudo -f /etc/sudoers.d/bitchat-tui` and the device's `/usr/bin` paths. On a board that already has the Compose entries, keep those and leave out the `daemon-reload` it already has:

```sudoers
sterling ALL=(root) NOPASSWD: /usr/bin/systemctl daemon-reload, /usr/bin/systemctl start bitchat-tui.service, /usr/bin/systemctl stop bitchat-tui.service, /usr/bin/systemctl restart bitchat-tui.service, /usr/bin/systemctl status bitchat-tui.service, /usr/bin/systemctl enable bitchat-tui.service, /usr/bin/systemctl disable bitchat-tui.service, /usr/bin/systemctl is-active bitchat-tui.service, /usr/bin/install -m 644 -o root -g root /opt/bitchat-tui/bitchat-tui.service /etc/systemd/system/bitchat-tui.service
```

The `install` entry copies a file the deploy account owns into systemd's unit directory, and a unit can run anything as root. Granting it is granting that account passwordless root on the device, the same trade the Compose board makes.

The script renders the unit with the selected account, installs it, enables and restarts only `bitchat-tui.service`, and polls the new journal invocation for its exact identity line. After the first install, verify the unit and its terminal wiring:

```sh
sudo systemd-analyze verify /etc/systemd/system/bitchat-tui.service
systemctl show bitchat-tui.service -p StandardInput -p StandardOutput -p StandardError -p TTYPath
```

Expected: `StandardInput=tty`, `StandardOutput=journal`, `StandardError=journal`, `TTYPath=/dev/tty1`.

`After=multi-user.target getty@tty1.service` is load-bearing: the explicit target ordering suppresses systemd's implicit reverse target edge. Check the loaded order:

```sh
systemctl show -p After --value bitchat-tui.service
systemctl show -p After --value multi-user.target
```

The second must not list `bitchat-tui.service`. A restart cannot prove this boot-time ordering. Reboot once and check that `bitchat-tui.service` is active, `getty@tty1.service` is inactive, tty1 shows an interactive frame, and `journalctl -b -g 'ordering cycle'` prints nothing.

## One app per board

Both embedded binaries take one lock before anything else (`SingleInstanceLock` in `:apps:embedded`, a `flock` on `~/.bitchat/instance.lock`). They share the LoRa radio, the Bluetooth adapter, the identity and `~/.bitchat`, and two at once split what is received.

- While the unit runs, `~/bitchat-tui.kexe` over SSH prints a one-line holder refusal on stderr and exits with status 75 before it changes the terminal, opens `~/.bitchat/tui.log` or touches the radio or Bluetooth. When the holder is the shared TUI (in a tmux `/dev/pts/N`), the line ends `; attach with ~/bitchat-tui-attach`. `--version` never takes the lock.
- To run it by hand, stop the unit first (`sudo systemctl stop bitchat-tui.service`) and `start` it afterwards.
- The lock is the kernel's, not the file's: it ends with its holder (exit, crash, power cut), so the leftover file never blocks a start. A lock that cannot be set up only prints a warning and the app starts without it.
- A unit started while a hand-run copy holds the board is refused too. `RestartPreventExitStatus=75` stops `Restart=always` from retrying every five seconds, so the unit goes to `failed` (`status=75/TEMPFAIL`, refusal line in the journal), tty1 keeps what was on it and reads no keys, and nothing starts the unit when the other copy exits. Run `sudo systemctl start bitchat-tui.service`.
- The lock is per home directory: a copy run as another user (`sudo`) is not caught.

## Logs, Bluetooth and rollback

With tmux, Mosaic frames render in its shared pty, shown on tty1 and over SSH; the direct fallback renders on tty1. stdout and stderr stay in the journal:

```sh
journalctl -u bitchat-tui.service -f
systemctl is-enabled bitchat-tui.service; systemctl is-active bitchat-tui.service
```

The release carries `bluetooth-bitchat-ble.conf`, the same bluetoothd drop-in as the Compose release. Install it once by hand after checking the bluetoothd path, or iPhones can get pairing prompts on reconnect. The deploy warns (never fails) if the installed drop-in or the running bluetoothd command drifts from the staged copy.

```sh
systemctl cat bluetooth.service | grep '^ExecStart='
sudo install -D -m 644 -o root -g root /opt/bitchat-tui/releases/current/bluetooth-bitchat-ble.conf \
  /etc/systemd/system/bluetooth.service.d/bitchat-ble.conf
sudo systemctl daemon-reload && sudo systemctl restart bluetooth.service && sudo systemctl restart bitchat-tui.service
```

### Attach over SSH

The links `~/bitchat-tui.kexe` and `~/bitchat-tui-attach` follow the TUI `current` release. `~/bitchat-tui-attach` over SSH shows the app running on tty1: the same screen, and keys typed on either side go to the one app.

- Every key belongs to the app, so there is no detach key. Leave by closing the terminal window or with ssh's escape (`Enter`, `~`, `.`). The app keeps running.
- `Ctrl+C` quits the app from either side, for both; the unit starts it again.
- The most recently resized screen sets the shared size; the other is clipped when smaller or padded when larger.
- An unknown `TERM` (e.g. Ghostty) makes the attach script use `xterm-256color`; the app still uses console-safe rendering.
- Migrating from a hand-installed file, the deployer keeps each link's `.prev.bak` when free, otherwise a dated `.stale-YYYY-MM-DD` name. A failure to update either link is only a warning.

`scripts/test-tui-launcher.sh` (needs Docker) runs the launcher, tmux config and attach script against the tmux the boards install, with a stand-in app: start with only stdin a terminal as under the unit, every key reaching the app, a second client with an unknown `TERM`, console re-attach, exit statuses 0 and 75, a dead tmux server, and both fallbacks to a direct start. Run it after touching any of those three files.

### Rollback

Select a prior TUI release only; the Compose release tree is untouched:

```sh
ln -sfn /opt/bitchat-tui/releases/<old> /opt/bitchat-tui/releases/current.tmp \
  && mv -T /opt/bitchat-tui/releases/current.tmp /opt/bitchat-tui/releases/current \
  && cp /opt/bitchat-tui/releases/current/bitchat-tui.service /opt/bitchat-tui/bitchat-tui.service \
  && sudo install -m 644 -o root -g root /opt/bitchat-tui/bitchat-tui.service /etc/systemd/system/bitchat-tui.service \
  && sudo systemctl daemon-reload \
  && sudo systemctl restart bitchat-tui.service
```

Reinstalling the rendered unit is required when rolling back to a pre-tmux release, because its `ExecStart` points straight at the kexe. A deploy prints the equivalent SSH rollback command when it replaced a different TUI release. Old release directories stay until the owner removes them.
