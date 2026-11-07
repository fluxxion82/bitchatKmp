# `:apps:desktop:compose` - JVM desktop app

Compose Multiplatform desktop app (`com.bitchat.desktop.AppKt`). macOS is the verified host. Linux builds and runs but has never been shipped. Windows is untried.

## Run

```bash
scripts/run-desktop.sh compose
```

`compose` is the default mode. `scripts/run-desktop.sh tui` launches the [terminal UI](tui/README.md) instead.

- Before starting the app, the launcher runs `data/remote/tor/native/build-desktop.sh --install` every time. It needs `rustc` with the toolchain pinned in `data/remote/tor/native/RUST_TOOLCHAIN`, the Arti submodule checked out exactly at the commit in `data/remote/tor/native/ARTI_VERSION` with no tracked changes, and a few GB free under `~/.cache/bitchat-arti` (`BITCHAT_ARTI_BUILD_ROOT` moves it). The first run compiles Arti and is slow.
- It passes no Gradle properties, so `-PbleNative=macos` and `-PlocationNative=macos` are not applied. On macOS a launcher start has the BLE stubs and IP-based location.
- Only one desktop app runs at a time. Compose and the terminal UI both take `~/.bitchat/desktop.lock` (`SingleInstanceLock` in `:apps:desktop`). The second one exits with a message.

Gradle-only launch, using already installed native libraries:

```bash
./gradlew :apps:desktop:compose:run --console=plain                            # no native prerequisites
./gradlew :apps:desktop:compose:run -PbleNative=macos -PlocationNative=macos   # macOS-only native BLE/location
```

On Apple Silicon the two `-P` flags build Kotlin/Native dylibs and bundle them as classpath resources. `NativeBleLoader` and `NativeLocationLoader` extract and load them, and no-op on other hosts. Without them, Intel Macs and non-macOS hosts use the BLE stubs and IP-based location. Linux needs no native library for BLE (BlueZ over D-Bus, see below) and also uses IP-based location.

IntelliJ can use a Gradle run configuration with task `:apps:desktop:compose:run`. Running `AppKt` directly can bypass resource staging.

## Native libraries and app resources

The Arti (Tor) JNI library is optional. `data/remote/tor/native/build-desktop.sh --install` builds `libarti_desktop.{dylib,so,dll}` and installs it into `data/remote/tor/native/libs/desktop/`.

The `stageAppResources` task copies what is there into `build/bitchatAppResources/`, split by extension into `macos/`, `linux/` and `windows/`. Compose's `prepareAppResources` flattens `common/` plus the build host's own directories (`<os>/` and `<os>-<arch>/`) and passes the result to the app as `-Dcompose.application.resources.dir`. That is `build/compose/tmp/prepareAppResources` for `run` and `$APPDIR/resources` in an installed package. So at runtime the library sits at the top level of that directory. `TorManager.jvm.kt` loads it from there, then falls back to `System.loadLibrary` (`java.library.path`).

Gradle only stages the installed library. It does not rebuild Arti. A build without `--install` leaves its result outside the repo, and the app keeps using any previously installed library. After installing a new library, fully stop and restart the app.

If the library is missing, Tor is unavailable and the rest of the app runs. In Settings:

- The **Tor Network** switch is disabled and stays off.
- The reason shows under the switch and in the Tor status card from the first frame, for example: `Tor unavailable: native library libarti_desktop.so not found in compose.application.resources.dir=... or on java.library.path=... Build it with data/remote/tor/native/build-desktop.sh, or leave Tor off.`
- Nostr relay traffic falls back to a direct connection and says so. Relay log lines claim Tor only when the socket really went through the SOCKS proxy.

## Packaging

```bash
./gradlew :apps:desktop:compose:packageDmg   # macOS host
./gradlew :apps:desktop:compose:packageDeb   # Linux host, needs fakeroot (Debian/Ubuntu)
./gradlew :apps:desktop:compose:packageRpm   # Linux host, needs rpm-build
./gradlew :apps:desktop:compose:packageMsi   # Windows host
```

jpackage only produces host-OS formats, so each package must be built on its own OS. There is no cross-packaging. `compose.desktop.currentOs` resolves the Skiko native runtime for the build host, so a macOS-built jar will not render on Linux either.

`-Pcompose.desktop.packaging.checkJdkVendor=false` is a macOS-only workaround for `packageDmg` on a Homebrew JDK. Linux never needs it.

Fedora:

```bash
sudo dnf install -y rpm-build
./gradlew :apps:desktop:compose:packageRpm --console=plain
```

## Linux runtime requirements

Skiko declares `GL`, `X11` and `fontconfig` as dynamic system libraries, so they must be present even for software rendering:

```bash
sudo dnf install -y mesa-libGL libX11 fontconfig       # required
sudo dnf install -y libsecret gnome-keyring            # secure storage
```

A missing `libGL.so.1` shows as `Skiko RenderException: Cannot create OpenGL context`.

- **X11 only.** Skiko has no Wayland backend, so a pure Wayland session needs XWayland.
- **Software rendering:** the default is OpenGL with an automatic software fallback. Force software with `-Dskiko.renderApi=SOFTWARE`.
- **An OS keyring is required.** Secure storage uses `com.microsoft:credential-secure-storage`. It needs libsecret and an unlocked default collection on the session D-Bus: a real desktop session with gnome-keyring or KWallet unlocked. Headless boxes, plain SSH sessions and containers have no session bus. The app holds the master key for identity keys, the block list and preferences there and has no unencrypted fallback, so without a keyring it refuses to start by design, with an explicit message. The same holds on macOS (login Keychain) and Windows (Credential Manager). This is true of the JVM desktop build only: the `linuxArm64` embedded build writes the same preferences as plain-text files under `~/.bitchat/prefs`.
- **LoRa** over `/dev/ttyUSB*` needs the user in the `dialout` group.
- **BLE on Linux** goes through BlueZ over D-Bus from the JVM with dbus-java (`desktopMain/.../linux/` in `data/remote/transport/bluetooth`). No native library to build, but BlueZ must be running. Advertising and the GATT server are verified on air. The central role discovers and dials, but a completed outbound link is still unproven. macOS uses the CoreBluetooth dylib from `-PbleNative=macos`. Any other host gets stub services, and the mesh transport reports itself unavailable.
