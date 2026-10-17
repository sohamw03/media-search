#!/usr/bin/env bash
# Installs the Android SDK pieces this project needs to compile an APK.
# Idempotent: re-running it is a no-op once everything is in place.
set -euo pipefail

export DEBIAN_FRONTEND=noninteractive
export ANDROID_HOME="${ANDROID_HOME:-/home/vscode/android-sdk}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"

# Matches the Edge Gallery CI setup: JDK 21 + SDK platform 37 (Android 17).
CMDLINE_TOOLS_VERSION="13114758"   # Android cmdline-tools 19.0
SDKMANAGER="${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager"

sudo apt-get update -qq
sudo apt-get install -y -qq --no-install-recommends unzip zip curl ca-certificates

mkdir -p "${ANDROID_HOME}/cmdline-tools"

if [ ! -x "${SDKMANAGER}" ]; then
  echo "==> Installing Android command-line tools (${CMDLINE_TOOLS_VERSION})"
  tmp="$(mktemp -d)"
  curl -fsSL -o "${tmp}/cmdline-tools.zip" \
    "https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS_VERSION}_latest.zip"
  unzip -q "${tmp}/cmdline-tools.zip" -d "${tmp}/unzipped"
  rm -rf "${ANDROID_HOME}/cmdline-tools/latest"
  mv "${tmp}/unzipped/cmdline-tools" "${ANDROID_HOME}/cmdline-tools/latest"
  rm -rf "${tmp}"
else
  echo "==> Android command-line tools already present"
fi

echo "==> Accepting SDK licenses"
yes 2>/dev/null | "${SDKMANAGER}" --licenses >/dev/null || true

echo "==> Installing SDK packages"
"${SDKMANAGER}" --install "platform-tools" >/dev/null

# Platform 37 uses the minor-versioned package name (37.0) per the Edge
# Gallery CI workflow. Fall back to the plain name if only that exists.
"${SDKMANAGER}" --install "platforms;android-37.0" \
  || "${SDKMANAGER}" --install "platforms;android-37"

# Build tools: try the matching major version, else let AGP auto-download.
"${SDKMANAGER}" --install "build-tools;37.0.0" \
  || "${SDKMANAGER}" --install "build-tools;36.0.0" \
  || echo "==> No explicit build-tools installed; AGP will auto-download if needed"

echo "==> Installed SDK packages"
"${SDKMANAGER}" --list_installed

echo "==> setup-android.sh complete"
