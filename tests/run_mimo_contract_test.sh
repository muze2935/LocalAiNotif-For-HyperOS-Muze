#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
sdk_dir=${ANDROID_SDK_ROOT:-${ANDROID_HOME:-"$HOME/Android/Sdk"}}
android_jar=${ANDROID_JAR:-"$sdk_dir/platforms/android-${PLATFORM_API:-36}/android.jar"}
libxposed="libs/libxposed-api-102.jar"
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT

find src -name '*.java' | LC_ALL=C sort > "$out/sources"
echo tests/MiMoWorkerContractTest.java >> "$out/sources"
classes="$out/classes"
sources="$out/sources"
sep=:
case "$(uname -s)" in
    MINGW*|MSYS*|CYGWIN*)
        android_jar=$(cygpath -am "$android_jar")
        classes=$(cygpath -am "$classes")
        sources=$(cygpath -am "$sources")
        sep=';' ;;
esac
classpath="${android_jar}${sep}${libxposed}"
javac --release 17 -proc:none -encoding UTF-8 -cp "$classpath" \
    -d "$classes" @"$sources"
java -Xverify:all -cp "${classes}${sep}${classpath}" \
    io.github.internetbugs.localainotif.MiMoWorkerContractTest
