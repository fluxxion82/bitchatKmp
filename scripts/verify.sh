#!/usr/bin/env bash
# Verification gates for bitchatKmp.
#
#   scripts/verify.sh            # quick: domain tests + desktop compile
#   scripts/verify.sh desktop    # quick + packageDmg + macOS arm64 BLE dylib link (on macOS arm64)
#   scripts/verify.sh android    # :apps:droid:assembleDebug
#   scripts/verify.sh ios        # :iosdi debug frameworks for iosSimulatorArm64 and iosArm64 (the only iOS targets)
#                                # + the release iosArm64 framework, the one an Xcode archive ships
#                                # + the Darwin SOCKS capture harness (rest client macosArm64Test, iosSimulatorArm64Test;
#                                #   the simulator run needs CoreSimulatorService, so run it outside a sandbox; the DNS
#                                #   leak cases skip loudly without /etc/resolver/bitchat-leak.test)
#                                # + the iOS screens' simulator tests (:presentation:screens:iosSimulatorArm64Test)
#   scripts/verify.sh embedded   # -Pembedded.enabled=true linuxArm64 debug and release links + compose resources;
#                                #   on-device startup check after a deploy: scripts/embedded-smoke.py
#   scripts/verify.sh tui        # -Pembedded.enabled=true :presentation:tui JVM tests + linuxArm64 compile + TUI debug
#                                # and release links
#                                # (embedded and tui also run :data:local:statedir:macosArm64Test and
#                                #  :apps:embedded:macosArm64Test on macOS arm64: the state directory check the
#                                #  Linux data layer makes, and the gate and single-instance lock both apps take)
#   scripts/verify.sh desktop-tui # JVM desktop TUI tests and installDist
#   scripts/verify.sh full       # all of the above (desktop packaging included)
#
# Env: WARN=1 adds --warning-mode all; GRADLE_ARGS adds arbitrary flags.
# GRADLE_ARGS is word-split; values containing spaces are not supported.
#
# Packaging on a Homebrew JDK: Compose's packageDmg refuses Homebrew JDKs
# (compose-multiplatform#3107) because the bundle may depend on Homebrew libraries
# absent on other Macs. Prefer a Corretto/Temurin JDK 21 (JAVA_HOME). To build a
# local-only dmg anyway, opt out explicitly:
#   GRADLE_ARGS='-Pcompose.desktop.packaging.checkJdkVendor=false' scripts/verify.sh desktop
set -euo pipefail
SELF="$(cd "$(dirname "$0")" && pwd)/$(basename "$0")"
cd "$(dirname "$0")/.."

MODE="${1:-quick}"
# Non-embedded modes pin the embedded and tui flags off so a ~/.gradle/gradle.properties override
# cannot silently change what is being verified; embedded modes pin tui off (the two exclude each other).
BASE=(--console=plain ${GRADLE_ARGS:-})
[[ "${WARN:-0}" == "1" ]] && BASE+=(--warning-mode all)

gradle()          { echo "== ./gradlew ${BASE[*]} -Pembedded.enabled=false -Ptui.enabled=false $*"; ./gradlew "${BASE[@]}" -Pembedded.enabled=false -Ptui.enabled=false "$@"; }
gradle_embedded() { echo "== ./gradlew ${BASE[*]} -Pembedded.enabled=true -Ptui.enabled=false $*";  ./gradlew "${BASE[@]}" -Pembedded.enabled=true -Ptui.enabled=false "$@"; }
gradle_tui()      { echo "== ./gradlew ${BASE[*]} -Pembedded.enabled=false -Ptui.enabled=true $*"; ./gradlew "${BASE[@]}" -Pembedded.enabled=false -Ptui.enabled=true "$@"; }

# The state directory check (:data:local:statedir) and the gate and lock both embedded apps take first
# (:apps:embedded) are plain POSIX with a host test target, so both embedded gates run their tests where the
# host can.
embedded_host_tests=()
if [[ "$(uname -s)" == "Darwin" && "$(uname -m)" == "arm64" ]]; then
  embedded_host_tests+=(:data:local:statedir:macosArm64Test :apps:embedded:macosArm64Test)
fi

case "$MODE" in
  quick)    gradle :domain:jvmTest :apps:desktop:compose:compileKotlin :apps:desktop:test ;;
  desktop)
    desktop_tasks=(:domain:jvmTest :apps:desktop:compose:compileKotlin :apps:desktop:test :apps:desktop:compose:packageDmg)
    if [[ "$(uname -s)" == "Darwin" && "$(uname -m)" == "arm64" ]]; then
      desktop_tasks+=(:data:remote:transport:bluetooth:linkDebugSharedMacosArm64)
    fi
    gradle "${desktop_tasks[@]}"
    ;;
  android)
    gradle :apps:droid:assembleDebug
    # The Arti library is a prebuilt the app has to carry: without it Tor is unavailable on Android and
    # nothing fails, so an assemble alone does not notice (it went missing from the APK on 2026-09-09).
    apk=apps/droid/build/outputs/apk/debug/droid-debug.apk
    apk_entries="$(unzip -Z1 "$apk")"
    arti_checked=0
    for prebuilt in data/remote/tor/jniLibs/*/libarti_android.so; do
      [[ -f "$prebuilt" ]] || continue
      entry="lib/$(basename "$(dirname "$prebuilt")")/libarti_android.so"
      grep -qxF "$entry" <<<"$apk_entries" || { echo "$apk does not carry $entry although $prebuilt exists" >&2; exit 1; }
      arti_checked=$((arti_checked + 1))
    done
    if (( arti_checked == 0 )); then
      echo "verify.sh android: no prebuilt libarti_android.so under data/remote/tor/jniLibs, so the APK was not checked for it"
    fi
    ;;
  ios)
    gradle :iosdi:linkDebugFrameworkIosSimulatorArm64 :iosdi:linkDebugFrameworkIosArm64 :iosdi:linkReleaseFrameworkIosArm64 \
      :data:crypto:macosArm64Test :data:crypto:iosSimulatorArm64Test :data:remote:rest:client:macosArm64Test :data:remote:rest:client:iosSimulatorArm64Test \
      :presentation:screens:iosSimulatorArm64Test
    ;;
  # Release links too: the deployed binaries are release builds, and only an optimized link runs the
  # whole-program passes, so a debug-only gate would not see a release-only failure.
  embedded) gradle_embedded ${embedded_host_tests[@]+"${embedded_host_tests[@]}"} :apps:embedded:compose:linkDebugExecutableLinuxArm64 :apps:embedded:compose:linkReleaseExecutableLinuxArm64 ;;
  tui)      gradle_embedded ${embedded_host_tests[@]+"${embedded_host_tests[@]}"} :presentation:tui:jvmTest :presentation:tui:compileKotlinLinuxArm64 :apps:embedded:tui:linkDebugExecutableLinuxArm64 :apps:embedded:tui:linkReleaseExecutableLinuxArm64 ;;
  desktop-tui)
    gradle_tui :presentation:tui:jvmTest :presentation:tui:binding:jvmTest :apps:desktop:test :apps:desktop:tui:test :apps:desktop:tui:verifyRuntimeJarNames :apps:desktop:tui:installDist
    version_line="$(apps/desktop/tui/build/install/bitchat-tui/bin/bitchat-tui --version)"
    [[ "$version_line" == bitchat-tui\ * ]] || { echo "desktop-tui --version did not start with bitchat-tui: $version_line" >&2; exit 1; }
    ;;
  full)     for m in desktop android ios embedded tui desktop-tui; do "$SELF" "$m"; done ;;
  *) echo "usage: $0 [quick|desktop|android|ios|embedded|tui|desktop-tui|full] (desktop links the macOS arm64 BLE dylib on macOS arm64)" >&2; exit 2 ;;
esac
echo "verify.sh $MODE: OK"
