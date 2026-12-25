#!/bin/bash
# The phone's own Messages, Camera, Contacts and Phone as they were released, signed again with this runner's key,
# so that they carry the Store's key as they do on the phone.
set -euo pipefail
out=$1; mkdir -p "$out"
sign=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)/apksigner
tmp=$(mktemp -d)
get() { # package version file sha256
  curl -fsSL --retry 5 --retry-delay 5 -o "$tmp/$1.apk" "https://github.com/Shomer-TCL/releases/releases/download/$1-$2/$3"
  echo "$4  $tmp/$1.apk" | sha256sum --check
  "$sign" sign --v4-signing-enabled false --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out "$out/$1-$2.apk" "$tmp/$1.apk"
}
get com.shomer.messages 0.1.4 shomer-messages-0.1.4.apk f47c521e8b87e9859f796938abd608371f1284de0874938066ace2266dd15e25
get com.shomer.camera 0.1.1 aperture-shomer-0.1.1.apk 88bb5bc4d790000032858b8a2fbdf8ffa815b11f9544e9c24b549272b7191e95
get com.shomer.contacts 0.1.4 shomer-contacts-0.1.4.apk 51c9fe234a72f1eb43bc887ddf7cdad2bf38384e00d1d369714d214c4c16f038
get com.shomer.phone 0.1.7 shomer-phone-0.1.7.apk 3ff878a5415d23507d2c6e62e088668a457687b68679d1cf5db009945718587f
rm -rf "$tmp"
