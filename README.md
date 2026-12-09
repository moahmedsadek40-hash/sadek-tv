# Sadek Tv

Sadek Tv (سعدك تي في) is a small Android app that turns the phone into a remote control for a TV on the same Wi-Fi: LG (webOS) and Samsung (Tizen), with an on-screen keyboard that types into the TV. No accounts, no ads, no cloud: the phone talks to the TV directly over the local network.

This repository is the complete source of that single app: package `com.mohamedsadek.tvremote`, version 1.2 (version code 12), MIT licensed. The APK is attached to the [Releases](../../releases) page.

## What makes it different from the other LG remotes

Three things had to be right before an LG TV would actually obey it, and all three are documented here because they are not obvious:

1. **The pointer socket speaks lines, not JSON.** Keys go to a second socket, from `ssap://com.webos.service.networkinput/getPointerInputSocket`, in `key:value` form terminated by a blank line:

       type:button
       name:ENTER
       (blank line)

   A JSON frame (`{"type":"button","name":"ENTER"}`) is accepted by the socket and then ignored without any reply, so the app looks connected and every key press disappears. `LgTv.buttonFrame()` builds the correct frame.

2. **Errors are at the top level.** webOS reports failures as `{"type":"error","id":"…","error":"403 No Permission"}`. The text is in `error`, not in `payload.errorText`; reading the wrong field turns every real failure into "unknown error".

3. **2025/2026 firmware blacklists the old "LG Remote App" identity.** Firmware 43.00.92+ still shows the pairing prompt and still issues a client-key for the classic signed manifest (`appId com.lge.test`), but then denies the elevated permissions, so the pointer socket comes back `401`/`403`. This app registers with the signature-free manifest and asks for `CONTROL_INPUT_TEXT` and `CONTROL_MOUSE_AND_KEYBOARD` explicitly, which the same on-screen prompt grants; it falls back to the signed manifest if a TV refuses that, and it keeps the client-key per manifest so a key issued to the old identity is never reused.

Sources for (1) and (3): [PyWebOSTV](https://github.com/supersaiyanmode/PyWebOSTV) `controls.py`, [lgtv2](https://github.com/hobbyquaker/lgtv2) `index.js` and its 2.0.2 changelog, and the [lgtv-companion troubleshooting notes](https://github.com/moyoseph/lgtv-companion-linux/blob/main/docs/troubleshooting.md).

## Install

1. Download `SadekTv-1.2.apk` from the Releases page and install it (Android 5.0 or newer). You will need to allow installing from your browser or file manager.
2. Open the app. It scans the network for TVs; if it finds none, type the TV's IP address (the TV shows it under Settings → Network).
3. The TV asks whether to allow the remote. Accept it once with the TV's own remote.
4. The buttons and the keyboard work from then on. The pairing is remembered.

If something does not work, the app shows the TV's own error text on the screen, and the «ابعت السجل» (send log) button shares the protocol log so a problem can be reported instead of described.

## What it does and does not do

Works: D-pad and OK, back, home, menu, info, volume, mute, channels, play/pause/stop/rewind/fast-forward, power off, and a keyboard that types into the TV field by field (each keystroke, plus backspace and enter).

Does not: turn the TV on (Wake-on-LAN needs the TV's MAC address), mouse/touchpad mode, app shortcuts. The Samsung path is implemented to the Tizen remote protocol but has only been exercised against a simulator, not on a Samsung set.

## Build

No Gradle. `sadektv/build.sh` builds and signs the APK with the Android SDK command-line tools and JDK 17: aapt2, javac, d8, zipalign, apksigner. See [BUILD.md](BUILD.md) for the exact versions, the commands, how to create a signing key, and how to run the tests.

The signing keystore is **not** part of this repository and never should be. `sadektv/keys/sadek-tv-release-cert.pem` is only the public certificate of the key the released APK is signed with (SHA-256 `54:59:E2:0D:16:D5:22:CF:57:DE:07:95:41:04:00:54:98:A3:AD:4B:0B:B3:CA:BA:71:FC:AA:07:28:F0:51:EB`), so a build from source can be checked against it.

## Layout

    sadektv/source/        the app: AndroidManifest.xml, src/ (Java, no libraries), res/
    sadektv/test/          a desktop harness with simulated LG and Samsung TVs
    sadektv/build.sh       aapt2 -> javac -> d8 -> zipalign -> apksigner
    sadektv/keys/          the public certificate only
    BUILD.md               toolchain, build steps, signing, tests

## Licence

MIT, see [LICENSE](LICENSE). The app contains no third-party code: the WebSocket client, the JSON parser and the Base64 encoder are written in the source tree so the app needs no AndroidX or external dependency.
