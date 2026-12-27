# template-android-termux-no-gradle

Android Java template for Termux + Neovim: builds an APK without
Gradle (`aapt2`, `javac`, `d8`, `apksigner`) and keeps Java/Android
autocomplete working in Neovim through jdtls. Starts as a Hello World.

No Gradle, no AndroidX, no Android SDK download, no resources beyond
the manifest. One Activity, plain Java, UI by code.

## Build in Termux

```bash
pkg install openjdk-17 ecj aapt2 apksigner d8 zip
./build.sh
cp shell.apk /sdcard/Download/
```

Then open `shell.apk` in a file manager to install it. It shows a
centered "Hello World".

Pipeline: `aapt2 link -> javac -> d8 -> apksigner`
(`zipalign` runs too, but only if it happens to be on your PATH; it is
an alignment optimization, not required to install).

Where each piece comes from:

- `android.jar` (compile stub): the Termux `ecj` package
  (`$PREFIX/share/java/android.jar`), a local `./android.jar`, or
  `$ANDROID_JAR`. It only has classes, no resources.
- Framework resources for `aapt2 link`: `/system/framework/framework-res.apk`
  on the device, or a full SDK `android.jar` if you have one. This is
  separate from the compile stub because the `ecj` jar has no
  `resources.arsc` for `aapt2` to read manifest attributes from.
- Signing: `apksigner` with a debug keystore generated on first build
  (`debug.keystore`, kept out of git). `jarsigner` is not enough here:
  with targetSdk 34, Android requires a v2 signature.

## Autocomplete without Gradle

Java autocomplete does not need Gradle; the language server (jdtls)
needs to know the source folders and where `android.jar` is. That is
what `.project` + `.classpath` (Eclipse format, read by jdtls in
Neovim) and `.vscode/settings.json` declare.

The `.classpath` already points at the Termux location
(`/data/data/com.termux/files/usr/share/java/android.jar`, from the
`ecj` package), so no per-project symlink is needed on the phone. On
a PC that absolute path does not resolve; point the entry at your SDK
`platforms/android-34/android.jar` instead, or drop an `android.jar`
in the project root (the relative entry is kept as fallback).

You still need jdtls itself installed and enabled for Java in your
editor; this template only tells it where things are. Keep the jdtls
version compatible with your Java runtime: newer jdtls releases
require newer Java.

## Structure

```
.
├── app/src/main/
│   ├── AndroidManifest.xml
│   └── java/com/example/shell/MainActivity.java
├── .classpath          # source folders + android.jar for jdtls
├── .project            # Eclipse project marker, read by jdtls
├── build.sh            # the whole pipeline, no Gradle
└── README.md
```

## Make it yours

- Package and app name: `package` and `android:label` in
  `app/src/main/AndroidManifest.xml`, and the folder under
  `app/src/main/java/` to match.
- UI: edit `MainActivity.java`. Views are created by code; there is
  no `res/` layout step. If you add resources later, compile them
  with `aapt2 compile` before the link step in `build.sh`.
- Output name: `shell.apk` is set at the end of `build.sh`.

## Limits

- Debug signing only. For a release build, sign with your own
  keystore and keep it out of the repo.
- No dependency management: third-party libraries mean dropping jars
  in and adding them to the `javac`/`d8` classpaths yourself.
- `minSdk` 26, `targetSdk` 34, set in the manifest and `build.sh`.
