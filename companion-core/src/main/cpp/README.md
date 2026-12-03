# Companion native code: hev-socks5-tunnel

`libhevtunnel.so` is the full tunnel's packet engine. It reads the VPN's tun fd and turns each TCP flow and each UDP
source endpoint into a SOCKS5 connection to the companion's loopback SOCKS server. Kotlin side:
`capture/tunnel/HevTunnel.kt` (start, stop, running, stats) and `capture/tunnel/FlowTuple.kt` (the username parser).

## What is here

| Path | What |
|---|---|
| `hev-socks5-tunnel/` | Vendored [hev-socks5-tunnel](https://github.com/heiher/hev-socks5-tunnel), with the patch below applied |
| `patches/` | Our changes to the vendored copy, one file per patch |
| `tunnel_jni.c` | JNI glue for `HevTunnel`. It replaces hev's `src/hev-jni.c`, which is left out of the build |
| `Android.mk`, `Application.mk` | The ndk-build files. `companion/build.gradle.kts` runs them through `externalNativeBuild { ndkBuild }` |

## Pinned versions

| Component | Upstream | Version | Commit | License |
|---|---|---|---|---|
| hev-socks5-tunnel | https://github.com/heiher/hev-socks5-tunnel | tag `2.20.0` | `75dbc1e9` | MIT (`hev-socks5-tunnel/LICENSE`) |
| hev-socks5-core (`src/core`) | https://github.com/heiher/hev-socks5-core | submodule pin | `b43fa857` | MIT (`src/core/LICENSE`) |
| hev-task-system | https://github.com/heiher/hev-task-system | `5.12.0` | `ded55c41` | MIT (`third-part/hev-task-system/LICENSE`) |
| lwIP (hev's branch) | https://github.com/heiher/lwip | `2.2.1.12` | `8115cd61` | BSD 3-Clause (`third-part/lwip/LICENSE`) |
| LibYAML (hev's branch) | https://github.com/heiher/yaml | `0.2.5.4` | `0c82efd1` | MIT (`third-part/yaml/LICENSE`) |

Left out of the vendored copy: `.git*` files, `tests/`, `docker/`, `Dockerfile`, `third-part/wintun` (Windows only),
and hev-task-system's `apps/`, `benches/` and `tests/`. Nothing else was removed. The licenses are listed in the
desktop app (`composeApp/config/libraries/*.json`, shown in Settings › Help › Open-source licenses), in the
companion's About card, and in the top-level README's Acknowledgements.

## Patches

1. `0001-src-dst-username.patch`: sends each flow's tuple as the SOCKS5 username, so the companion can look up the app's
   uid. The format is `"<proto>|<srcIp>|<srcPort>|<dstIp>|<dstPort>"`, for example
   `tcp|198.18.0.1|43996|93.184.215.14|443` or `tcp|FD00:5C::1|42092|2606:4700::6810:84E5|443`. `proto` is `tcp` or
   `udp`. The addresses are lwIP's text form, so IPv6 is upper case and has no brackets. A UDP session belongs to one
   app source endpoint, so its destination is always `0.0.0.0|0` (or `::|0`). The datagram destinations come from the
   UDP-in-TCP frames. Changes 4 files, +48 lines.

## Build

- NDK `29.0.13113456` (`ndkVersion` in `companion/build.gradle.kts`). ABIs `arm64-v8a` and `x86_64` only. The filter
  applies to the native build, not to the APK, so 32-bit devices still install the companion; there
  `HevTunnel.available` is false.
- Flags as in hev's own `Android.mk`: `-DENABLE_LIBRARY -DFD_SET_DEFINED -DSOCKLEN_T_DEFINED
  -fno-stack-clash-protection`, `-O3`, 16 KB page alignment (`-Wl,-z,max-page-size=16384`), and
  `ENABLE_MEMALLOC_SLICE := 0` for hev-task-system. The static libraries use the vendored `third-part/*/Android.mk`
  unchanged.
- On Windows, AGP runs `ndk-build.cmd`; `Application.mk` turns on `APP_SHORT_COMMANDS` there, so the compile and
  archive commands pass their long object lists in list files (Windows caps a command line at 8,191 characters).
  CI installs the NDK on every runner (`.github/actions/setup-android-sdk`).
- The `.so` files are stored uncompressed and page aligned in the APK (minSdk 29). Release sizes: `arm64-v8a`
  356,800 B and `x86_64` 356,032 B. The release APK grows by 722,907 B (1,910,754 B to 2,633,661 B).

## Updating hev

1. Clone the new tag with its submodules into a scratch directory:
   `git clone --depth 1 --branch <tag> --recurse-submodules --shallow-submodules https://github.com/heiher/hev-socks5-tunnel`.
   Note the commits from `git submodule status`.
2. Replace `hev-socks5-tunnel/` with the clone, leaving out the paths listed above. Commit that unmodified first, so
   the patch stays reviewable on its own.
3. Apply each patch from `hev-socks5-tunnel/`: `patch -p1 < ../patches/0001-src-dst-username.patch`. If it no longer
   applies, redo the change by hand and regenerate the patch with `git diff --relative=companion/src/main/cpp/hev-socks5-tunnel/`,
   keeping its header.
4. Check that `Android.mk` still matches hev's own `Android.mk` (sources, includes, flags, the static libraries).
5. Update the tables above, `REV_ID` in `Android.mk`, `artifactVersion` and the `scm` URLs in
   `composeApp/config/libraries/{hev-socks5-tunnel,hev-task-system,lwip,libyaml}.json`, and the version in
   `LicensesDataTest`.
6. Run `./gradlew :companion:assembleRelease :companion:testDebugUnitTest`, then check on a device that the companion
   SOCKS server receives the tuple usernames.
