#!/bin/bash
# Builds the small apps the parental controls check uses, signed with the runner's throwaway debug key.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
out=$1; mkdir -p "$out"
tools=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
jar=$ANDROID_HOME/platforms/android-36/android.jar
tmp=$(mktemp -d)
javac -nowarn -source 8 -target 8 -cp "$jar" -d "$tmp/classes" "$here/Main.java"
"$tools/d8" --min-api 30 --lib "$jar" --output "$tmp" $(find "$tmp/classes" -name '*.class')
dex=$tmp/classes.dex
mkdir "$tmp/agent"
javac -nowarn -source 8 -target 8 -cp "$jar" -d "$tmp/agent" "$here/Agent.java"
"$tools/d8" --min-api 30 --lib "$jar" --output "$out/agent.jar" $(find "$tmp/agent" -name '*.class')
app() { # package label version code
  tmp=$(mktemp -d)
  cp "$dex" "$tmp/"
  # The Store hands its parental state only to apps that ask for this and carry its key, as Car does.
  state=; [ "$1" != com.shomer.aare ] || state='<uses-permission android:name="com.shomer.store.permission.READ_PARENTAL_STATE"/>'
  cat > "$tmp/AndroidManifest.xml" <<X
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$1">
  <uses-permission android:name="android.permission.QUERY_ALL_PACKAGES"/>
  <uses-permission android:name="android.permission.INTERNET"/>
  $state
  <application android:label="$2" android:icon="@android:drawable/sym_def_app_icon">
    <activity android:name="com.shomer.test.Main" android:exported="true" android:launchMode="singleTop">
      <intent-filter><action android:name="android.intent.action.MAIN"/><category android:name="android.intent.category.LAUNCHER"/></intent-filter>
    </activity>
  </application>
</manifest>
X
  "$tools/aapt2" link -o "$tmp/a.apk" -I "$jar" --manifest "$tmp/AndroidManifest.xml" \
    --min-sdk-version 30 --target-sdk-version 30 --version-code "$4" --version-name "$3"
  (cd "$tmp" && zip -q a.apk classes.dex)
  "$tools/zipalign" -f -p 4 "$tmp/a.apk" "$tmp/b.apk"
  "$tools/apksigner" sign --v4-signing-enabled false --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out "$out/$1-$3.apk" "$tmp/b.apk"
}
app com.shomer.test.games Games 1.0 1
app com.shomer.test.games Games 2.0 2
app com.shomer.test.games Games 3.0 3
app com.shomer.test.radio Radio 1.0 1
app com.shomer.test.radio Radio 2.0 2
app com.shomer.test.maps Maps 1.0 1
app com.shomer.test.notes Notes 1.0 1
app com.shomer.test.progress ProgressFixture 1.0 1
app com.shomer.test.progress ProgressFixture 2.0 2
app com.shomer.aare Car 9.9 99
ls -l "$out"
