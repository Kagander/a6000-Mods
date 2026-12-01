# Testing

All testing so far is on an emulator. The app and its native installer have not been run on a
real camera.

## Environment

- An emulated ILCE-6000 (QEMU `sony-a6000` machine) running unmodified firmware 3.21.
- A copy of a NAND image and a blank SD image, so every run starts from a known state.
- No OpenMemories-Tweak package, no telnet or inetd process and no TCP socket in the guest.

## Results

| Test | Result |
| --- | --- |
| App path: `status`, `install`, `status`, `revert`, `status` through the app's own code, as the app's unprivileged UID | All five commands succeed; 20 regions written and restored |
| Menu-driven run: Status, Install mods and Remove mods chosen from the app, launched from the camera's Application List | Pass |
| `revert` with nothing installed | Writes nothing |
| Second `install` in the same boot | Refused |
| `probe` after `revert` | All 20 regions report stock |
| Forced short write during `install` (test-only build), at `pb_hook`, `page_cnt` and the code cave | Every region rolled back; all 20 report stock |
| NAND and SD images hashed before and after an install and revert cycle | Identical |
| Still capture with the mods installed | JPEG and ARW written |
| Power cycle | Camera state is stock |
| Payload relocation: relocated blobs compared with direct links at three base sets | Identical |
| Native binary scanned for NEON instructions | None |

Library load addresses differed across boots, so payload relocation ran at several unrelated base
sets.

## Not covered

- Any real camera.
- PhotonBin 6MP switched on, and the Look modes, when installed by this app. Both need the
  camera's Setup menu during the test. They are verified with the Python installers.
- The refusal of `revert` while Look is not Off.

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
