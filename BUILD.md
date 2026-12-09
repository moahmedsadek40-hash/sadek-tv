# Building Sadek Tv

No Gradle, no AndroidX, no Kotlin, no Maven dependencies. The app is plain Java compiled against
`android.jar` and packed by hand.

## What you need

    JDK 17            https://api.adoptium.net/v3/binary/latest/17/ga/linux/x64/jdk/hotspot/normal/eclipse
    build-tools 34    https://dl.google.com/android/repository/build-tools_r34-linux.zip
                      (unpacks to build-tools/android-14: aapt2, d8, zipalign, apksigner)
    platform 35       https://dl.google.com/android/repository/platform-35_r01.zip
                      (android-35/android.jar is the compile bootclasspath)

## Signing key

There is none in this repository, on purpose. Make your own once and keep it out of the tree:

    keytool -genkeypair -keystore sadektv-release.jks -alias tvremote -keyalg RSA -keysize 2048 \
        -validity 10950 -storepass 'YOUR-PASSWORD' -keypass 'YOUR-PASSWORD' \
        -dname "CN=Your Name, OU=Apps, O=Your Name, L=Cairo, ST=Cairo, C=EG"

Android only installs an update over an app signed by the same key, so use this key for every
release. `.gitignore` refuses `*.jks`, `*.keystore` and `*.p12`, and no password belongs in a
commit, an issue or a release asset.

The released APK is signed with a key whose public certificate is
`sadektv/keys/sadek-tv-release-cert.pem`, SHA-256
`54:59:E2:0D:16:D5:22:CF:57:DE:07:95:41:04:00:54:98:A3:AD:4B:0B:B3:CA:BA:71:FC:AA:07:28:F0:51:EB`.

## Build

    cd sadektv
    SDK=$HOME/sdk BUILD_TOOLS=$SDK/android-14 ANDROID_JAR=$SDK/android-35/android.jar \
    KEYSTORE=/path/sadektv-release.jks KS_PASS='YOUR-PASSWORD' \
    VERSION_CODE=12 VERSION_NAME=1.2 ./build.sh

The script runs, in this order:

    aapt2 compile --dir source/res -o build/res.zip
    aapt2 link -o build/base.apk -I android.jar --manifest source/AndroidManifest.xml \
        -R build/res.zip --java build/gen \
        --min-sdk-version 21 --target-sdk-version 34 \
        --version-code 12 --version-name 1.2 --auto-add-overlay
    javac -encoding UTF-8 -source 8 -target 8 -bootclasspath android.jar \
        -d build/classes $(find source/src build/gen -name '*.java')
    d8 --min-api 21 --lib android.jar --output build/dex $(find build/classes -name '*.class')
    cp build/base.apk build/app.apk && (cd build/dex && zip -q ../app.apk classes.dex)
    zipalign -f -p 4 build/app.apk build/app-aligned.apk
    apksigner sign --ks KEYSTORE --ks-key-alias tvremote --ks-pass env:KS_PASS \
        --key-pass env:KS_PASS --v1-signing-enabled true --v2-signing-enabled true \
        --out out/SadekTv-VERSION.apk build/app-aligned.apk

Order matters: `zipalign` before `apksigner`, or the v2 signature breaks.

## Tests

    cd sadektv && ./test/run_tests.sh

This compiles the protocol classes (everything except the two activities, which need Android) and
runs them against simulated TVs:

- an LG set that parses the pointer socket the way webOS does (key:value lines, blank-line
  terminated), so a JSON frame fails the test instead of passing silently;
- an LG set that answers the first registration with `403 blacklisted certificate detected`, to
  prove the manifest fallback works;
- a Samsung set that checks the `KEY_*` names and the base64 text path;
- a discovery smoke test that must return instead of hanging.

It must print `ALL OK`. The harness asserts the exact frames, not just that the app "connected".

## What the tests do not cover

The app on real hardware, and the UI on a real screen (there is no emulator in the build
environment; the layout is plain programmatic Java so it does not need one to be read).
