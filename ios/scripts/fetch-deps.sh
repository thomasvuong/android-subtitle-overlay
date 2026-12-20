#!/bin/bash
# Gets what is too large for git: the sherpa-onnx library and the speech models. Run it once before
# opening the project; CI runs it too. Every file is checked against a fixed hash.
set -euo pipefail

ios="$(cd "$(dirname "$0")/.." && pwd)"
cache="${CAPTION_DEPS_CACHE:-$ios/.deps-cache}"
framework="$ios/CaptionEngine/Frameworks/SherpaOnnxC.xcframework"
models="$ios/App/Models/sherpa_vi"
export DEVELOPER_DIR="${DEVELOPER_DIR:-/Applications/Xcode.app/Contents/Developer}"

sherpa="https://github.com/k2-fsa/sherpa-onnx/releases/download/xcframework"
apk="PhuDeTiengViet-v1.6-arm64.apk"
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

# fetch <url> <sha256>: prints where the checked file is
fetch() {
  local file="$cache/${1##*/}"
  mkdir -p "$cache"
  if [ ! -f "$file" ]; then
    echo "Tải ${1##*/}" >&2
    curl --fail --location --silent --show-error --retry 3 --proto '=https' -o "$file.part" "$1"
    mv "$file.part" "$file"
  fi
  if ! echo "$2  $file" | shasum -a 256 --check --status; then
    rm -f "$file"
    echo "Sai mã kiểm tra: $file. Đã xoá, hãy chạy lại." >&2
    return 1
  fi
  echo "$file"
}

ios_zip="$(fetch "$sherpa/sherpa-onnx-v2.0.1-ios-shared-onnxruntime-static.xcframework.zip" \
  fc4c665e694322ced5393aafafaae6bb3e0a7449d98d5db60bc220ac7ac4cbc9)"
mac_zip="$(fetch "$sherpa/sherpa-onnx-v2.0.1-macos-shared-onnxruntime-static.xcframework.zip" \
  b431898285d65ca9f2a4a7dcc9da412579f6dd4541c86e0bca8b5c02003c9535)"
apk_file="$(fetch "https://github.com/thomasvuong/android-subtitle-overlay/releases/download/v1.6-vi/$apk" \
  08f9cab7bf032faf5074f8b156af653607ab2532fb5cd0db8d34f38014a138bb)"

# One library for iPhone, simulator and Mac (the Mac part is for tests)
unzip -q "$ios_zip" -d "$work/ios"
unzip -q "$mac_zip" -d "$work/mac"
phone="$work/ios/SherpaOnnxC.xcframework/ios-arm64/SherpaOnnxC.framework"

# The Mac part is a bare library, so it gets the folder structure of a framework
mac="$work/SherpaOnnxC.framework"
mkdir -p "$mac/Versions/A/Resources"
cp "$work/mac/sherpa-onnx.xcframework/macos-arm64_x86_64/libsherpa-onnx-c-api.dylib" "$mac/Versions/A/SherpaOnnxC"
cp -R "$phone/Headers" "$phone/Modules" "$mac/Versions/A/"
cat > "$mac/Versions/A/Resources/Info.plist" <<'PLIST'
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
<key>CFBundleExecutable</key><string>SherpaOnnxC</string>
<key>CFBundleIdentifier</key><string>com.k2-fsa.sherpa-onnx</string>
<key>CFBundleName</key><string>SherpaOnnxC</string>
<key>CFBundlePackageType</key><string>FMWK</string>
<key>CFBundleShortVersionString</key><string>2.0.1</string>
<key>CFBundleVersion</key><string>1</string>
</dict></plist>
PLIST
ln -s A "$mac/Versions/Current"
for part in SherpaOnnxC Headers Modules Resources; do ln -s "Versions/Current/$part" "$mac/$part"; done
install_name_tool -id @rpath/SherpaOnnxC.framework/Versions/A/SherpaOnnxC "$mac/Versions/A/SherpaOnnxC" 2> /dev/null
codesign --force --sign - "$mac" 2> /dev/null

rm -rf "$framework"
mkdir -p "$(dirname "$framework")"
xcodebuild -create-xcframework -output "$framework" -framework "$phone" -framework "$mac" \
  -framework "$work/ios/SherpaOnnxC.xcframework/ios-arm64_x86_64-simulator/SherpaOnnxC.framework" > /dev/null

# The same models as in the Android app
rm -rf "$models"
mkdir -p "$models"
unzip -q -j "$apk_file" 'assets/sherpa_vi/*' -d "$models"
for name in encoder.int8.onnx decoder.onnx joiner.int8.onnx tokens.txt silero_vad.onnx speaker.onnx speaker_mean.txt; do
  [ -s "$models/$name" ] || { echo "Thiếu mô hình $name" >&2; exit 1; }
done
echo "Xong: $framework"
echo "Xong: $models"
