#!/bin/sh
# A synthetic launchable APK for policy and recovery tests on disposable emulators.
set -eu
if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then echo "Usage: make-test-app.sh OUTPUT.apk [restricted|allowed]" >&2; exit 2; fi
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
: "${JAVA_HOME:?Set JAVA_HOME to JDK 17}"
case ${2:-restricted} in
    restricted) fixture=com.window.distraction ;;
    allowed) fixture=com.window.approvedfixture ;;
    *) echo "Unknown fixture type." >&2; exit 2 ;;
esac
dest=$1
if [ -e "$dest" ]; then echo "Choose a new output path." >&2; exit 1; fi
tools="$ANDROID_HOME/build-tools/${BUILD_TOOLS_VERSION:-35.0.0}"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT HUP INT TERM
cat > "$work/AndroidManifest.xml" <<XML
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$fixture"
    android:versionCode="1" android:versionName="1">
    <uses-sdk android:minSdkVersion="24" android:targetSdkVersion="35"/>
    <application android:label="Policy test app" android:hasCode="false" android:allowBackup="false">
        <activity android:name="android.app.Activity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>
    </application>
</manifest>
XML
"$tools/aapt2" link -I "$ANDROID_HOME/platforms/android-36/android.jar" --manifest "$work/AndroidManifest.xml" -o "$work/app.apk"
"$JAVA_HOME/bin/keytool" -genkeypair -keystore "$work/test.p12" -storepass disposable -alias test \
    -keyalg RSA -keysize 2048 -validity 7 -dname "CN=Disposable emulator fixture" >/dev/null 2>&1
"$tools/apksigner" sign --ks "$work/test.p12" --ks-pass pass:disposable --out "$dest" "$work/app.apk"
"$tools/apksigner" verify "$dest"
