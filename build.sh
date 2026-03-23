#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

usage() {
    cat << EOF
Usage: $(basename "$0") [OPTIONS]

Build and optionally run PassForge Android app.

Options:
    -h, --help          Show this help message
    -c, --clean         Clean before building
    -i, --install       Install APK to connected device/emulator
    -e, --emulator      Start Android emulator and install app
    --emulator-name     Specify emulator name (default: auto-detect)
    -l, --list-avds     List available Android Virtual Devices

Examples:
    $(basename "$0")                    # Build debug APK
    $(basename "$0") -c                 # Clean and build
    $(basename "$0") -e                 # Start emulator and install
    $(basename "$0") -e --emulator-name Pixel_7_API_35

EOF
}

CLEAN=false
INSTALL=false
START_EMULATOR=false
LIST_AVDS=false
EMULATOR_NAME=""

while [[ $# -gt 0 ]]; do
    case $1 in
        -h|--help)
            usage
            exit 0
            ;;
        -c|--clean)
            CLEAN=true
            shift
            ;;
        -i|--install)
            INSTALL=true
            shift
            ;;
        -e|--emulator)
            START_EMULATOR=true
            INSTALL=true
            shift
            ;;
        -l|--list-avds)
            LIST_AVDS=true
            shift
            ;;
        --emulator-name)
            EMULATOR_NAME="$2"
            shift 2
            ;;
        *)
            echo "Unknown option: $1"
            usage
            exit 1
            ;;
    esac
done

check_android_sdk() {
    if [[ -z "${ANDROID_HOME:-}" ]]; then
        if [[ -d "$HOME/Library/Android/sdk" ]]; then
            export ANDROID_HOME="$HOME/Library/Android/sdk"
        elif [[ -d "$HOME/Android/Sdk" ]]; then
            export ANDROID_HOME="$HOME/Android/Sdk"
        else
            echo "Error: ANDROID_HOME not set and SDK not found in default locations"
            exit 1
        fi
    fi
    
    export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
}

list_avds() {
    check_android_sdk
    
    echo "Available Android Virtual Devices:"
    echo ""
    local avds=$("$ANDROID_HOME/emulator/emulator" -list-avds 2>/dev/null)
    if [[ -z "$avds" ]]; then
        echo "  (none found)"
        echo ""
        echo "Create an AVD with Android Studio or:"
        echo "  avdmanager create avd -n MyAVD -k 'system-images;android-35;google_apis;arm64-v8a'"
    else
        echo "$avds" | while read -r avd; do
            echo "  $avd"
        done
    fi
}

get_gradle() {
    if [[ -x "./gradlew" ]]; then
        echo "./gradlew"
    elif command -v gradle &> /dev/null; then
        echo "gradle"
    else
        echo "Error: No gradle wrapper found. Run 'gradle wrapper' first."
        exit 1
    fi
}

download_gradle_wrapper() {
    if [[ ! -f "./gradlew" ]]; then
        echo "Downloading Gradle wrapper..."
        if command -v gradle &> /dev/null; then
            gradle wrapper --gradle-version 8.9
        else
            curl -L -o gradle-wrapper.jar "https://github.com/gradle/gradle/raw/v8.9.0/gradle/wrapper/gradle-wrapper.jar"
            mkdir -p gradle/wrapper
            mv gradle-wrapper.jar gradle/wrapper/
            cat > gradlew << 'GRADLEW'
#!/bin/sh
exec java -jar "$0/../gradle/wrapper/gradle-wrapper.jar" "$@"
GRADLEW
            chmod +x gradlew
        fi
    fi
}

start_emulator() {
    check_android_sdk
    
    if [[ -z "$EMULATOR_NAME" ]]; then
        EMULATOR_NAME=$("$ANDROID_HOME/emulator/emulator" -list-avds 2>/dev/null | head -1)
        if [[ -z "$EMULATOR_NAME" ]]; then
            echo "Error: No AVDs found. Create one with Android Studio or avdmanager."
            exit 1
        fi
    fi
    
    if adb devices | grep -q "emulator"; then
        echo "Emulator already running"
    else
        echo "Starting emulator: $EMULATOR_NAME"
        "$ANDROID_HOME/emulator/emulator" -avd "$EMULATOR_NAME" -no-snapshot-load &
        EMULATOR_PID=$!
        
        echo "Waiting for emulator to boot..."
        adb wait-for-device
        
        while [[ "$(adb shell getprop sys.boot_completed 2>/dev/null)" != "1" ]]; do
            sleep 2
        done
        echo "Emulator ready"
    fi
}

build_apk() {
    local gradle=$(get_gradle)
    local version=$(cat "$SCRIPT_DIR/version.md" | tr -d '[:space:]')
    
    if $CLEAN; then
        echo "Cleaning..."
        $gradle clean
    fi
    
    echo "Building debug APK (v$version)..."
    $gradle assembleDebug
    APK_PATH="app/build/outputs/apk/debug/passforge-debug-${version}.apk"
    
    if [[ -f "$APK_PATH" ]]; then
        FINAL_APK="passforge-debug-${version}.apk"
        cp "$APK_PATH" "$SCRIPT_DIR/$FINAL_APK"
        APK_PATH="$SCRIPT_DIR/$FINAL_APK"
        echo ""
        echo "APK built successfully: $APK_PATH"
        ls -lh "$APK_PATH"
    else
        echo "Error: APK not found at expected path: $APK_PATH"
        exit 1
    fi
}

install_apk() {
    check_android_sdk
    
    if ! adb devices | grep -q "device$"; then
        echo "Error: No device connected"
        exit 1
    fi
    
    echo "Installing APK..."
    adb install -r "$APK_PATH"
    
    echo "Starting app..."
    adb shell am start -n com.passforge/.ui.MainActivity
}

main() {
    echo "PassForge Build Script"
    echo "======================"
    
    if $LIST_AVDS; then
        list_avds
        exit 0
    fi
    
    download_gradle_wrapper
    
    if $START_EMULATOR; then
        start_emulator
    fi
    
    build_apk
    
    if $INSTALL; then
        install_apk
    fi
    
    echo ""
    echo "Done!"
}

main
