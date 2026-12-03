# Third-party notices

## Bundled template: GigaDevice GD32F30x firmware library

Files under `src/main/resources/templates/gd32f303cc-v1/third_party/gigadevice/` are copied
byte-for-byte from the GigaDevice GD32F30x CMSIS / standard peripheral library at the commit
recorded in `third_party/README.md`. License: see `third_party/LICENSE` in the template.

## jSerialComm (serial monitor)

- Artifact: `com.fazecast:jSerialComm:2.11.0` (bundled as `lib/jSerialComm-2.11.0.jar`).
- Copyright: Will Hedgecock and contributors.
- License: dual-licensed under **Apache License 2.0** and **GNU LGPL v3**. This plugin relies on
  the Apache-2.0 option. The JAR contains the Linux x86_64 native library used at runtime.
- Project: https://fazecast.github.io/jSerialComm/
- The library is used only for host serial-port I/O. It does not install drivers and does not
  connect to a debug probe.

## IntelliJ Platform / CLion

The plugin is compiled against the user's local CLion 2026.2 SDK and is not redistributed with
JetBrains code. JetBrains, CLion and IntelliJ are trademarks of JetBrains s.r.o. This is a
community project, not affiliated with JetBrains or GigaDevice.
