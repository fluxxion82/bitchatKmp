# Desktop terminal UI

The JVM terminal app shares the Compose desktop app's identity, preferences and Tor state. Close Compose first: only one desktop app runs at a time (`~/.bitchat/desktop.lock`).

## Build and launch

```bash
scripts/run-desktop.sh tui
```

Run it in a real terminal. The launcher exits at once if its input is not a terminal. It builds the Tor library (every start, first run slow), runs `installDist` and starts the installed launcher. Prerequisites and limits (Rust toolchain, Arti pin, no macOS native BLE or location) are in [the desktop README](../README.md#run).

Separate steps:

```bash
./gradlew -Pembedded.enabled=false -Ptui.enabled=true :apps:desktop:tui:installDist --console=plain
apps/desktop/tui/build/install/bitchat-tui/bin/bitchat-tui
```

Mosaic opens the controlling terminal, so use the installed launcher, not a Gradle `run` task or an IntelliJ Run console. IntelliJ can build `installDist`; its Terminal tab can run the launcher.

Check the build without starting the app:

```bash
apps/desktop/tui/build/install/bitchat-tui/bin/bitchat-tui --version
```

It prints `bitchat-tui <version> (<git sha>)`. Settings does not show this identity yet.

## Tor

`installDist` bundles the JNI library from `data/remote/tor/native/libs/desktop` into `lib/native`. It does not build Arti. To build and install the pinned library:

```bash
data/remote/tor/native/build-desktop.sh --install
```

Then run `installDist` again and fully restart the app. A native build without `--install` leaves its result outside the repo and updates neither desktop app. Tor can be toggled in Settings. Logs go to `~/.bitchat/desktop-tui.log` (mode 0600, rotated at 5 MB).

## Embedded TUI

The ARM64 board app is separate: see [Embedded terminal UI deployment](../../embedded/tui/README.md).
