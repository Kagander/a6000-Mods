# Standalone v0.2.0 validation — 2026-12-01

The app now runs the bundled installer via Sony's IPC shell API, adapted from
OpenMemories-Platform `api/shell.c`. It does not start or connect to telnet.
The APK no longer requests INTERNET permission.

Tested on the A6K Emulator with Sony a6000 3.21 firmware and cloned NAND/SD.
The cloned camera had no OpenMemories-Tweak package and no telnet process.

A separately signed instrumentation APK (same local debug signing key, target
`com.a6kmods`) started the real ModsActivity, unpacked its installer, and invoked
its `runInstaller` method. The test ran under the target app UID 10017, not root.
The test source and manifest are in `tests/standalone/`; they are not packaged
in the production APK. Register `.StandaloneTest` and run with:

```
am instrument -w com.a6kmods.test/.StandaloneTest
```

Sequence: stock status → install → installed status → revert → stock status.
All five commands returned A6KMODS-OK and the test finished PASS. Installation
checked and wrote 20 regions. Removal restored the hooks and menu and cleared
the payloads. Complete output: `standalone-test.log`.

Build validation: all six relocated-payload/direct-link comparisons passed;
native installer NEON check passed; APK built and installed successfully.

This test exercises standalone privileged execution and the installer cycle.
It does not verify physical camera behavior, every hardware button, or capturing
with each mod. The app/native installer still require real-camera validation.
