#!/usr/bin/env bash
set -euo pipefail

apk="${1:-app/build/outputs/apk/debug/app-debug.apk}"
if [[ ! -s "$apk" ]]; then
  echo "APK packaging audit: APK not found or empty: $apk" >&2
  exit 1
fi

# AGP checks duplicate class definitions across the resolved runtime artifacts.
gradle --no-daemon :app:checkDebugDuplicateClasses

# A ZIP may technically contain repeated entry names; fail rather than silently
# shipping ambiguous copies of the same path.
mapfile -t duplicate_entries < <(unzip -Z1 "$apk" | LC_ALL=C sort | uniq -d)
if (( ${#duplicate_entries[@]} > 0 )); then
  printf 'Duplicate APK entries detected:\n' >&2
  printf '  %s\n' "${duplicate_entries[@]}" >&2
  exit 1
fi

# Sherpa JNI libraries must be present once per packaged ABI path.
mapfile -t native_entries < <(unzip -Z1 "$apk" | grep -E '^lib/[^/]+/[^/]+\\.so$' || true)
if (( ${#native_entries[@]} == 0 )); then
  echo "APK packaging audit: no packaged JNI shared libraries found" >&2
  exit 1
fi
mapfile -t duplicate_native_names < <(
  printf '%s\n' "${native_entries[@]}" |
    awk -F/ '{print $NF}' |
    LC_ALL=C sort |
    uniq -d
)
if (( ${#duplicate_native_names[@]} > 0 )); then
  printf 'Duplicate native library basenames detected:\n' >&2
  printf '  %s\n' "${duplicate_native_names[@]}" >&2
  exit 1
fi

# Model weights are downloaded on-device; only checksum manifests belong in the APK.
mapfile -t packaged_models < <(unzip -Z1 "$apk" | grep -Ei '\\.(onnx|tflite|pt|pth)$' || true)
if (( ${#packaged_models[@]} > 0 )); then
  printf 'Unexpected model weights packaged in APK:\n' >&2
  printf '  %s\n' "${packaged_models[@]}" >&2
  exit 1
fi

printf 'APK packaging audit passed: %s\n' "$apk"
printf 'JNI shared libraries: %s\n' "${#native_entries[@]}"
printf 'Duplicate ZIP entries: 0\nDuplicate native library basenames: 0\nPackaged model weights: 0\n'
