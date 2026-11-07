# Bitchat KMP

Kotlin Multiplatform rewrite of [bitchat](https://github.com/permissionlesstech/bitchat)
([Android](https://github.com/permissionlesstech/bitchat-android)): Bluetooth LE mesh chat with Noise
encryption, geohash channels over Nostr (optionally through Tor), and LoRa. One codebase builds Android, iOS,
a JVM desktop app, two terminal UIs, and a Linux ARM64 binary for an Orange Pi Zero 3 with a touchscreen, a
CardKB keyboard and a LoRa radio.

## Screenshots

The terminal UI, the same screens on the desktop and on the board:

![World map of geohash regions](assets/tui_map.png)

| | |
|---|---|
| ![Mesh chat](assets/tui_mesh_chat.png) | ![Direct message](assets/tui_dm.png) |
| ![Locations](assets/tui_channels.png) | ![Join a channel by geohash](assets/tui_geohash.png) |
| ![Slash commands](assets/tui_commands.png) | ![Settings](assets/tui_settings.png) |

The embedded rig:

| | |
|---|---|
| ![Custom PCB](assets/custom_pcb.jpg) | ![Custom PCB soldered](assets/custom_pcb_soldered.jpg) |
| ![Embedded app chatting with the Android app](assets/embedded_droid_chat.jpg) | ![Embedded rig on the PCB](assets/embedded_using_pcb.jpg) |

## Layout

| Module | What |
|---|---|
| `domain` | models, repository interfaces, use cases, event buses; depends on no other module |
| `data/*` | repositories, crypto, Noise, Bluetooth, LoRa (bitchat, Meshtastic, MeshCore), Nostr, Tor, local storage |
| `presentation/*` | shared Compose design system, screens and view models; `presentation/tui` holds the terminal UI screens |
| `apps/*` | the apps: `droid`, `iosApp` (Xcode), `desktop/compose`, `desktop/tui`, `embedded/compose`, `embedded/tui` |
| `iosdi` | the `BitchatApp` framework the iOS app links |

Clean Architecture: `apps -> presentation -> domain` and `apps -> data -> domain`, wired with Koin.

## Build and run

JDK 17+ and the git submodules:

```bash
git clone --recurse-submodules <repo-url>     # already cloned: git submodule update --init --recursive
```

Android and the JVM desktop build from Maven alone. iOS, macOS native BLE/Tor and the embedded board need the
native libraries built first ([below](#native-libraries)).

| Target | Needs | Command |
|---|---|---|
| Android | Android SDK 37 (`ANDROID_SDK_ROOT` or `local.properties`) | `./gradlew :apps:droid:installDebug` |
| Desktop (JVM) | nothing else | `./gradlew :apps:desktop:compose:run` |
| Desktop with Tor | the Rust toolchain named in `data/remote/tor/native/RUST_TOOLCHAIN` | `scripts/run-desktop.sh compose` |
| Desktop terminal UI | same, and a real terminal | `scripts/run-desktop.sh tui` |
| iOS | Xcode with its command-line tools (`xcode-select --install`), Rust with the iOS targets, native libraries | open `apps/iosApp/iosApp.xcodeproj`; Xcode builds the `BitchatApp` framework through `:iosdi` |
| Embedded (Orange Pi) | Docker, native libraries, the fork artifacts in `~/.m2` | `./gradlew -Pembedded.enabled=true :apps:embedded:compose:linkReleaseExecutableLinuxArm64` |

Per app: [desktop](apps/desktop/README.md), [desktop terminal UI](apps/desktop/tui/README.md),
[embedded](apps/embedded/README.md), [embedded terminal UI](apps/embedded/tui/README.md).

Pass `--console=plain` to Gradle when you want to read or grep the app's own output. On Apple Silicon
`-PbleNative=macos -PlocationNative=macos` switch the desktop app to native BLE and location (needs
`scripts/build-all-desktop.sh`); Linux gets BLE from BlueZ over D-Bus with nothing to build. Only one desktop
app runs at a time (`~/.bitchat/desktop.lock`).

## Native libraries

The submodules (libsodium, secp256k1, noise-c, Arti, gattlib) are built into static libraries that are not
checked in. Use the wrapper scripts, not the per-module ones:

| Script | Builds for | Needs |
|---|---|---|
| `scripts/build-all-ios.sh` | iOS | Xcode, Rust |
| `scripts/build-all-android.sh` | Android (Arti only) | Android NDK, Rust |
| `scripts/build-all-desktop.sh` | macOS | Xcode, Rust, `brew install libsodium secp256k1` |
| `scripts/build-all-linux.sh` | Linux ARM64 | Docker |
| `scripts/build-all-platforms.sh` | all of the above | |

Every Arti build uses the Rust version in `data/remote/tor/native/RUST_TOOLCHAIN` and refuses to run unless the
Arti submodule sits on the commit in `data/remote/tor/native/ARTI_VERSION` with no tracked changes. Install that
toolchain and its targets with `rustup`:

```bash
RUST="$(cat data/remote/tor/native/RUST_TOOLCHAIN)"
rustup toolchain install "$RUST"
rustup target add --toolchain "$RUST" aarch64-apple-ios x86_64-apple-ios aarch64-apple-ios-sim   # iOS
```

Missing-header errors (`sodium.h`, `secp256k1.h`, `noise/protocol.h`) mean the submodules are not initialised
or the libraries are not built. On macOS the cinterop expects Homebrew's headers under `/opt/homebrew/opt/`.

The outputs are gitignored: `data/crypto/native/{libsodium,secp256k1}/build/<slice>/lib`,
`data/noise/native/noise-c/build/<slice>/lib` and `data/remote/tor/native/libs/<slice>/lib` (slices `ios-arm64`,
`ios-sim-arm64`, `macos-arm64`, `linux-arm64`), plus `data/remote/tor/native/libs/desktop/` and
`data/remote/tor/jniLibs/<abi>/`. Gradle does not track them as inputs: after rebuilding one, link once with
`--rerun-tasks`.

## Verify

```bash
scripts/verify.sh            # quick: :domain:jvmTest, the desktop compile, :apps:desktop:test
scripts/verify.sh full       # quick + desktop packaging, android, ios, embedded, tui, desktop-tui
```

Modes: `quick|desktop|android|ios|embedded|tui|desktop-tui|full`. On a Homebrew JDK the desktop packaging
needs `GRADLE_ARGS='-Pcompose.desktop.packaging.checkJdkVendor=false'`.

## Embedded (Orange Pi Zero 3)

Hardware: Orange Pi Zero 3 on Armbian, a 5" HDMI display with USB touch (`QDtech MPI5001`), an M5Stack CardKB
I2C keyboard, and an Adafruit RFM9x (SX1276) LoRa breakout on SPI1.1. The RangePi LoRa HAT transmits, but its
packets cannot be decoded on the other end; it is set aside.

```bash
scripts/build-all-linux.sh                 # native libraries, once
export PI_HOST=user@orangepi               # no host is checked in
scripts/deploy-pi.sh --release             # Compose board: link, upload, verify, restart bitchat.service
scripts/deploy-pi.sh --ui tui --release    # terminal UI board: bitchat-tui.service
ssh "$PI_HOST" journalctl -u bitchat.service -f
```

Guides in `apps/embedded/docs/`: [LoRa wiring](apps/embedded/docs/LORA_SETUP.md),
[PCB profile](apps/embedded/docs/ORANGEPI_ZERO3_PCB.md), [CardKB](apps/embedded/docs/CARDKB_SETUP.md),
[touch](apps/embedded/docs/TOUCH_SETUP.md), [Bluetooth](apps/embedded/docs/BLUETOOTH_LINUX_ARM64.md),
[cross-compiling](apps/embedded/docs/CROSS_COMPILE_LINUX_ARM64.md). The LoRa protocol stack (bitchat,
Meshtastic or MeshCore) is chosen in the app's Settings.

## Forks

The embedded target needs libraries upstream does not publish for `linuxArm64`. They come from these forks,
published to `~/.m2`; a build without `-Pembedded.enabled=true` never touches them.

| Library | Fork | Why |
|---|---|---|
| Compose Multiplatform core | [fluxxion82/compose-multiplatform-core](https://github.com/fluxxion82/compose-multiplatform-core) `linux-1.12.1` | Compose UI for Linux/Native, on Thomas Vos's port |
| Compose Multiplatform | [fluxxion82/compose-multiplatform](https://github.com/fluxxion82/compose-multiplatform) `linux-1.12.1` | `compose-resources` for linuxArm64 |
| Koin | [fluxxion82/koin](https://github.com/fluxxion82/koin) `sa_linux_4.2.2-kotlin-2.5` | linuxArm64 for the viewmodel and Compose modules |
| Mosaic | [fluxxion82/mosaic](https://github.com/fluxxion82/mosaic) `embedded` | Linux console keys, tty output, idle frames, wide characters |
| gattlib | [fluxxion82/gattlib](https://github.com/fluxxion82/gattlib) `bitchat-null-guards` | crash and leak fixes (a submodule) |
| MeshCore, Meshtastic | [fluxxion82/MeshCore](https://github.com/fluxxion82/MeshCore), [fluxxion82/firmware](https://github.com/fluxxion82/firmware) | Orange Pi + SX1276 companion daemons, built on the device |
