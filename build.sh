#!/data/data/com.termux/files/usr/bin/bash
# Build web-shell.apk without Gradle: aapt2 -> javac -> d8 -> apksigner.
# Termux packages: pkg install openjdk-17 ecj aapt2 apksigner d8 zip
# (zipalign is optional and not in the Termux repo; used only if present.)
set -eu
cd "$(dirname "$0")"

# android.jar search order: explicit, project-local, Termux ecj package,
# then a downloaded SDK platform. The runtime framework.jar in
# /system/framework is not a compile stub and is not used.
ANDROID_JAR="${ANDROID_JAR:-}"
if [ -z "$ANDROID_JAR" ]; then
    for candidate in \
        ./android.jar \
        "${PREFIX:-}/share/java/android.jar" \
        "$HOME/android-sdk/platforms/android-34/android.jar" \
        "$HOME/android-sdk/platforms/android-33/android.jar"; do
        if [ -f "$candidate" ]; then
            ANDROID_JAR="$candidate"
            break
        fi
    done
fi
[ -n "$ANDROID_JAR" ] && [ -f "$ANDROID_JAR" ] || {
    echo "android.jar not found. Set ANDROID_JAR=/path/to/android.jar" >&2
    echo "or: pkg install ecj  (ships \$PREFIX/share/java/android.jar)" >&2
    exit 1
}
# Resource table for aapt2: the ecj jar has no resources.arsc, so use the
# system framework resources on device, or a full SDK android.jar.
FRAMEWORK_RES=""
for candidate in \
    "${FRAMEWORK_RES_ENV:-}" \
    "/system/framework/framework-res.apk" \
    "$HOME/android-sdk/platforms/android-34/android.jar" \
    "$HOME/android-sdk/platforms/android-33/android.jar"; do
    if [ -n "$candidate" ] && [ -f "$candidate" ]; then
        FRAMEWORK_RES="$candidate"
        break
    fi
done
if [ -z "$FRAMEWORK_RES" ]; then
    echo "framework resources not found (framework-res.apk or SDK android.jar)." >&2
    exit 1
fi

echo "android.jar: $ANDROID_JAR"
echo "framework res: $FRAMEWORK_RES"

BUILD=build
rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

aapt2 link \
    -o "$BUILD/resources.apk" \
    -I "$FRAMEWORK_RES" \
    --manifest app/src/main/AndroidManifest.xml \
    -A app/src/main/assets \
    --java "$BUILD/gen" \
    --min-sdk-version 26 \
    --target-sdk-version 34

find app/src/main/java "$BUILD/gen" -name '*.java' > "$BUILD/sources.txt"
javac --release 8 -classpath "$ANDROID_JAR" -d "$BUILD/classes" @"$BUILD/sources.txt"

find "$BUILD/classes" -name '*.class' > "$BUILD/classes.txt"
d8 --min-api 26 --lib "$ANDROID_JAR" --output "$BUILD/dex" @"$BUILD/classes.txt"

cp "$BUILD/resources.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q ../unsigned.apk classes.dex)

# zipalign only aligns entries inside the APK (an optimization, not
# signing) and has no Termux package, so it is optional: align when
# available, otherwise sign the unsigned APK directly.
TO_SIGN="$BUILD/unsigned.apk"
if command -v zipalign >/dev/null 2>&1; then
    zipalign -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"
    TO_SIGN="$BUILD/aligned.apk"
fi

KEYSTORE="${KEYSTORE:-debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
    keytool -genkeypair -keystore "$KEYSTORE" -storepass android -keypass android \
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 \
        -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi
apksigner sign --ks "$KEYSTORE" --ks-pass pass:android --key-pass pass:android \
    --out web-shell.apk "$TO_SIGN"
apksigner verify web-shell.apk
echo "Built web-shell.apk ($(wc -c < web-shell.apk) bytes)"
echo "Install: cp web-shell.apk /sdcard/Download/  then tap it in a file manager"
