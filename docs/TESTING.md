# Testing

The app is tested on a real camera and on an emulator. The emulator covers failure paths that
cannot be provoked safely on hardware.

## Real camera

Version 0.2.0 on a Sony a6000 (ILCE-6000), firmware 3.21, 2026-12-01. The app was installed with
Sony-PMCA-RE and operated from the camera.

| Test | Result |
| --- | --- |
| Install mods from the app | Pass |
| Mods menu rows present on Setup page 6 | Pass |
| Using the installed mods from the Setup menu | Pass |
| Remove mods from the app | Pass |

Version 0.3.0 removes PhotonBin 6MP and is so far tested on the emulator only.

## Emulator

### Environment

- An emulated ILCE-6000 (QEMU `sony-a6000` machine) running unmodified firmware 3.21.
- A copy of a NAND image and a blank SD image, so every run starts from a known state.
- No OpenMemories-Tweak package, no telnet or inetd process and no TCP socket in the guest.

### Results (0.3.0)

| Test | Result |
| --- | --- |
| Install mods from the app, launched from the camera's Application List | 16 regions written |
| PerfFix and Look rows on Setup page 6 | Present; PhotonBin 6MP row gone |
| PerfFix On and Off, Look to LogC3 and back to Off, from the Setup menu | Values applied, no errors |
| `status`, `install`, `status`, `revert`, `probe` run as root | 16 regions written and restored; all report stock |
| `revert` with nothing installed | Writes nothing |
| Second `install` in the same boot | Refused |
| An install made by 0.2.0 still live in the same boot | `status` reports it; `revert` and `install` refuse and ask for a power cycle |
| Forced short write during `install` (test-only build) at `page_cnt`, the code cave and the menu nodes | Every region rolled back; all 16 report stock |
| Payload relocation: relocated blob compared with direct links at three base sets | Identical |
| Native binary scanned for NEON instructions | None |

Carried over from 0.2.0 and not repeated: the app's install path run as its own unprivileged UID
(that code is unchanged); NAND and SD images identical before and after an install and revert
cycle; still capture with the mods installed; a power cycle returning the camera to stock.

## Not covered

- Camera bodies and firmware versions other than the ILCE-6000 on 3.21.
- More than one camera unit.
- On real hardware: the rollback after a failed write and the refusal of a second install. Both
  are tested on the emulator only.
- The refusal of `revert` while Look is not Off, on any target.

## Instrumentation test

`tests/standalone/` holds an instrumentation that starts the real activity and calls its
installer methods. Build it as a separate APK signed with the same key as the app, install both,
then run:

```sh
am instrument -w com.a6kmods.test/.StandaloneTest
```

The result is written to `standalone-test.log` in the app's files directory.

## Emulator notes

- Set **Pwr Save Start Time** to 30 Min in the camera's Setup menu. With a short setting the
  guest suspends during longer steps and the shell connection drops.
- `pm` and `am` do not return promptly on this firmware. Start them detached and poll for the
  result.
- The app's screen is only shown when it is launched from the camera's Application List.
