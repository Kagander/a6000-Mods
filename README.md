# A6K Mods — camera app for the Sony a6000 (ILCE-6000, firmware 3.21)

A PlayMemories camera app that installs, checks and removes the a6000 **Mods menu**, without a
computer:

- **Look:** Off / LogC3 / S-Log2 / Black & White / Classic Chrome, in the ISP.
- **PhotonBin 6MP:** 2x2-binned 6 MP RAW.
- **PerfFix:** a test row.

No computer, no USB cable, no telnet, no OpenMemories-Tweak and no network permission: the app
asks the camera's own privileged shell to run the bundled installer. It writes RAM only, so a
power cycle always puts the camera back to stock.

The mods themselves are the work of **ivica00** and come from
[bionz-x-research `mods/a6000/`](https://github.com/ivica00/bionz-x-research/tree/main/mods/a6000)
(MIT). This app only runs their installer on the camera itself.

![The app on the emulated camera](docs/app_home.png) ![After "Install mods"](docs/app_install.png)

## How it works

- **Standalone privileged execution.** The app bundles a small JNI bridge adapted from
  OpenMemories-Platform's MIT-licensed `api/shell.c`, the same Sony IPC shell API used by
  OpenMemories-Tweak. It asks the camera's privileged shell to run the bundled installer
  directly, collecting output and its exit code in an app-owned file. No companion app,
  telnet service, Wi-Fi, or network permission is needed.
- **The installer** is a C port of `mm_install.py` and `pb_install.py`. It finds im.elf and this
  boot's library addresses in `/proc/<pid>/maps`, then checks every region against its expected
  original bytes, writes it through `/proc/<pid>/mem`, reads it back, and rolls everything back on
  any failure. It writes RAM only: a power cycle is stock.
- **Payloads without a computer.** On a computer the payloads are relinked for each boot. Here
  `tools/gen_payloads.py` links each payload once per library with that library's base moved,
  records every word (and every Thumb-2 MOVW/MOVT pair) that moves with it, and stops if anything
  else changes. `tools/check_relocs.py` proves that the relocated blobs equal direct links at several
  real and odd base sets.

## Using it

1. Install the app once:
   `sudo pmca-console.py install -f A6KMods.apk` (Sony-PMCA-RE; `sudo` on macOS in Mass Storage mode).
2. After each power-on:
   1. MENU > Application > Application List > **A6K Mods** > **Install mods** (up/down to move,
      **shutter** to choose).
   2. Quit with MENU, then **half-press the shutter**. The camera comes back from an app in Playback
      mode, and that mode's menu has no new rows.
   3. MENU > Setup (toolbox) > **page 6**: PerfFix, Look, PhotonBin 6MP.
3. Remove: set Look to Off, then A6K Mods > **Remove mods**, or switch the camera off.

The centre button is not used, because on a camera it also reaches the camera's own UI.

## Building

Uses the a6k-gba toolchain folder (NDK r16b, build-tools, android.jar; set `TC` otherwise), plus
Homebrew LLVM (`clang`, `ld.lld`, `llvm-objdump`) and a JDK.

```sh
./build.sh        # payloads -> relocation tables -> native/a6kmods -> A6KMods.apk
```

The native build refuses any NEON instruction. On this camera an Advanced SIMD instruction in user
space raised an illegal instruction, and Sony's exception monitor then halted the system. The
compiler had auto-vectorised a `memset`.

## Tested

The emulator results below describe the original telnet-based version. Standalone v0.2.0
validation is recorded in `docs/standalone-test.md`, and an independent re-validation of the
standalone build, with the safety evidence, in `docs/standalone-safety-check.md`.


- **Emulator:** A6K Emulator, `sony-a6000` 3.21, on a NAND clone, 2026-12-01.
  - The APK was installed with Sony-PMCA-RE over the virtual USB cable.
  - A root busybox `telnetd` on port 23 stood in for Tweak's service.
  - From the app: **Install mods** wrote all 20 regions, and the three rows appeared in the
    shooting-mode menu.
  - PhotonBin binned a shot: a 12,320,768 B ARW.
  - **Remove mods** restored everything; **Status** then showed everything stock.
  - With telnet stopped, the app shows "switch on Telnet in Tweak".
- **Native installer from a shell:** the probe's addresses equal the Python installer's for the same
  boot. Install, LogC3, a PhotonBin shot and revert all worked.
- **Not tested yet on a real camera.** The mods are verified on a real a6000 with the Python
  installers, but this app and its native installer are not.

## Licence

MIT, see [`LICENSE`](LICENSE). The projects this builds on are MIT too; [`NOTICE.md`](NOTICE.md)
lists them and what each one contributed.

## Credits and licences

- **OpenMemories-Tweak** by ma1co, MIT (2016), [github.com/ma1co/OpenMemories-Tweak](https://github.com/ma1co/OpenMemories-Tweak).
  Its shell API usage provided the reference for standalone execution. Tweak's licence text is kept in `LICENSE-OpenMemories-Tweak.txt`.
- **OpenMemories-Platform** by ma1co, MIT, [github.com/ma1co/OpenMemories-Platform](https://github.com/ma1co/OpenMemories-Platform). The Sony IPC shell bridge is adapted from its MIT-licensed `api/shell.c`; the full licence is in `LICENSE-OpenMemories-Platform.txt`.
- **bionz-x-research** by ivica00, MIT, [github.com/ivica00/bionz-x-research](https://github.com/ivica00/bionz-x-research): PhotonBin 6MP, the Classic Chrome curve and matrix, and the Mods menu design.
- **ISP look kit** by voxivoid, [github.com/voxivoid/a6000-qemu](https://github.com/voxivoid/a6000-qemu): LogC3, S-Log2 and Black & White ISP addresses and generators.
- **Sony-PMCA-RE** by ma1co, used to install the app.
