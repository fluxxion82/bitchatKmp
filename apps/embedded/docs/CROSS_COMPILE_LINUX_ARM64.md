# Cross-Compiling Native Libraries for linuxArm64

Cross-compiles the native C libraries (libsodium, secp256k1, noise-c, GattLib) for the linuxArm64 target of the embedded apps (`apps/embedded/compose` and `apps/embedded/tui`). The libraries are built on macOS inside Docker.

## Prerequisites

- Docker Desktop installed and running.
- On Apple Silicon Macs, Docker uses QEMU emulation for x86_64 containers.

## Quick Start

```bash
./scripts/build-native-linux-arm64.sh
./gradlew -Pembedded.enabled=true :apps:embedded:compose:linkDebugExecutableLinuxArm64
```

App output: `apps/embedded/compose/build/bin/linuxArm64/debugExecutable/bitchat-embedded.kexe`.

The master script builds the Docker image, then libsodium, secp256k1, noise-c and GattLib. `scripts/build-all-linux.sh` wraps the same build.

## Docker Image

### Why linux/amd64
The cross-compiler (`gcc-aarch64-linux-gnu`) is an x86_64 binary, so on Apple Silicon the container runs as `linux/amd64` under QEMU. Every docker command needs `--platform linux/amd64`. Without it: `qemu-x86_64: Could not open '/lib64/ld-linux-x86-64.so.2'`.

### Build and Rebuild
```bash
docker build --platform linux/amd64 \
    -t bitchat-linux-arm64-cross \
    -f docker/Dockerfile.linux-arm64-cross .

# After editing the Dockerfile: remove the cached image (the build script recreates it) ...
docker rmi bitchat-linux-arm64-cross
./scripts/build-native-linux-arm64.sh

# ... or force a rebuild
docker build --platform linux/amd64 --no-cache \
    -t bitchat-linux-arm64-cross \
    -f docker/Dockerfile.linux-arm64-cross .
```

### Contents
| Item | Detail |
|------|--------|
| Base | Ubuntu 20.04 |
| CMake | 3.28.3 (required for GattLib, the Ubuntu 20.04 default is too old) |
| Cross-compiler | `gcc-aarch64-linux-gnu`, with the `aarch64-linux-gnu-` prefix (`aarch64-linux-gnu-gcc`, `aarch64-linux-gnu-ar`, `aarch64-linux-gnu-ranlib`, ...) |
| Build tools | autoconf, automake, libtool, make, pkg-config |
| Parser generators | bison, flex (required by noise-c's `tools/protoc`) |
| ARM64 libraries (multiarch) | focal's `libglib2.0-dev:arm64`, `libdbus-1-dev:arm64`, `libbluetooth-dev:arm64` (headers and libraries, for linking) |

### Multiarch
Ubuntu multiarch supplies real ARM64 libraries beside the x86_64 ones:

```dockerfile
# Enable ARM64 architecture
dpkg --add-architecture arm64

# Add ARM64 package repository (ports.ubuntu.com)
# Install ARM64 libraries alongside x86_64
apt-get install libglib2.0-dev:arm64 libdbus-1-dev:arm64 libbluetooth-dev:arm64
```

ARM64 `.a` and `.so` files are in `/usr/lib/aarch64-linux-gnu/`; headers are extracted into `/opt/arm64-sysroot/usr/include/`.

## Building Individual Libraries

Each script runs inside the image. Run from the repository root.

| Library | Script | Output |
|---------|--------|--------|
| libsodium | `data/crypto/native/build-libsodium-linux-arm64.sh` | `data/crypto/native/libsodium/build/linux-arm64/lib/libsodium.a` |
| secp256k1 | `data/crypto/native/build-secp256k1-linux-arm64.sh` | `data/crypto/native/secp256k1/build/linux-arm64/lib/libsecp256k1.a` |
| noise-c | `data/noise/native/build-linux-arm64.sh` | `data/noise/native/noise-c/build/linux-arm64/lib/libnoiseprotocol.a`, `libnoisekeys.a`, `libnoiseprotobufs.a` (same directory) |
| GattLib | `data/remote/transport/bluetooth/native/build-gattlib-linux-arm64.sh` | `data/remote/transport/bluetooth/native/gattlib/build/linux-arm64/install/lib/libgattlib.a` |

```bash
# libsodium
docker run --platform linux/amd64 --rm \
    -v "$(pwd)/data/crypto/native:/build" \
    bitchat-linux-arm64-cross \
    bash /build/build-libsodium-linux-arm64.sh

# secp256k1
docker run --platform linux/amd64 --rm \
    -v "$(pwd)/data/crypto/native:/build" \
    bitchat-linux-arm64-cross \
    bash /build/build-secp256k1-linux-arm64.sh

# noise-c (mounts /crypto too: noise-c is configured to use libsodium)
docker run --platform linux/amd64 --rm \
    -v "$(pwd)/data/noise/native:/build" \
    -v "$(pwd)/data/crypto/native:/crypto" \
    bitchat-linux-arm64-cross \
    bash /build/build-linux-arm64.sh

# GattLib (git submodule: git submodule update --init data/remote/transport/bluetooth/native/gattlib)
docker run --platform linux/amd64 --rm \
    -v "$(pwd)/data/remote/transport/bluetooth/native:/build" \
    bitchat-linux-arm64-cross \
    bash /build/build-gattlib-linux-arm64.sh
```

- libsodium: builds the submodule at `data/crypto/native/libsodium`, configures with `--host=aarch64-linux-gnu`, builds static only (`--disable-shared --enable-static`).
- secp256k1 modules: `--enable-module-recovery` (ECDSA recovery), `--enable-module-ecdh` (Diffie-Hellman), `--enable-module-schnorrsig` (Schnorr signatures for Nostr), `--enable-module-extrakeys` (x-only pubkeys).
- GattLib: BLE GATT client over BlueZ's D-Bus backend (scanning, service/characteristic discovery, read/write, notifications). It needs the ARM64 GLib, D-Bus and BlueZ libraries from the multiarch setup.

## Why noise-c Uses libsodium

Linking the embedded app failed with a duplicate symbol:

```
ld.lld: error: duplicate symbol: poly1305_init
>>> defined at libcrypto-lib-poly1305-armv8.o in libcrypto.a
>>> defined at poly1305-donna.c in libnoiseprotocol.a
```

- Kotlin/Native includes OpenSSL's `libcrypto.a`, which has its own Poly1305.
- noise-c's default build includes its own Poly1305 (`poly1305-donna.c`).
- Fix: build noise-c with the libsodium backend.

```bash
./configure --with-libsodium --without-openssl \
    libsodium_CFLAGS="-I/crypto/libsodium/build/linux-arm64/include" \
    libsodium_LIBS="-L/crypto/libsodium/build/linux-arm64/lib -lsodium"
```

noise-c then uses libsodium for Poly1305, ChaCha20 and the rest, skips its internal crypto and defines `USE_LIBSODIUM=1`.

Result: no collisions, `libnoiseprotocol.a` shrinks from ~359KB to ~243KB, and the crypto and noise modules share one library.

## Gradle Configuration

The `.def` files give the paths for linuxArm64.

```
# libsodium.def
linkerOpts.linux_arm64 = -L/path/to/libsodium/build/linux-arm64/lib -lsodium
compilerOpts.linux_arm64 = -I/path/to/libsodium/build/linux-arm64/include

# noise.def
linkerOpts.linux_arm64 = -L/path/to/noise-c/build/linux-arm64/lib -lnoiseprotocol -lnoisekeys -lnoiseprotobufs
```

`data/crypto/build.gradle.kts` and `data/noise/build.gradle.kts` configure cinterop:

```kotlin
linuxArm64 {
    compilations.get("main").cinterops {
        create("noise") {
            defFile(project.file("src/nativeInterop/cinterop/noise.def"))
            includeDirs("native/noise-c/include")
            extraOpts("-libraryPath", libDir)
        }
    }
    binaries.all {
        linkerOpts("-L$libDir", "-lnoiseprotocol", "-lnoisekeys", "-lnoiseprotobufs")
    }
}
```

### crypto_pwhash String Parameter
The libsodium cinterop binding maps `const char *` to a Kotlin `String?`, so `crypto_pwhash` takes the password as a `String`, not a `CPointer<ByteVar>`:

```kotlin
crypto_pwhash(
    out, outlen,
    password,           // String, not CPointer
    password.length.toULong(),
    salt, opslimit, memlimit, alg
)
```

## Troubleshooting

- noise-c `ylwrap: line 174: yacc: command not found`: the image must include `bison` and `flex`.
- Gradle cinterop `error: cannot find -lnoiseprotocol`: run `./scripts/build-native-linux-arm64.sh` first.

## Deploying

`scripts/deploy-pi.sh` (see [the embedded README](../README.md)) stages a release with `compose-resources/` beside the kexe and restarts `bitchat.service`. A kexe copied on its own fails to start with `MissingResourceException`; for a hand run use `~/bitchat-embedded.kexe` from the current release, with the unit stopped.

## References

- Docker pattern based on: `skiko/docker/linux-amd64/Dockerfile` in
  [JetBrains/skiko](https://github.com/JetBrains/skiko) (originally read from the local
  `forks/jake/skiko` clone, which this project no longer maintains; Skiko is not
  forked, see [Forks](../../../README.md#forks) in the root README)
- Ubuntu Multiarch: https://wiki.ubuntu.com/MultiarchSpec
- libsodium: https://github.com/jedisct1/libsodium
- secp256k1: https://github.com/bitcoin-core/secp256k1
- noise-c: https://github.com/rweather/noise-c
- GattLib: https://github.com/labapart/gattlib
