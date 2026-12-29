#!/bin/bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="$ROOT_DIR/dist"
STAGE_DIR="$SCRIPT_DIR/.build/stage"
APP_NAME="SubPulse"
DISPLAY_NAME="BenSub"

# 从根目录 VERSION 读取统一版本号
source "$ROOT_DIR/VERSION"
VERSION_NAME="${VERSION_NAME:-1.7.0}"
VERSION_CODE="${VERSION_CODE:-11}"

MODE="${1:-all}" # native | arm64 | universal | all

mkdir -p "$DIST_DIR" "$STAGE_DIR"
# 彻底清理历史旧名 SubPulse* 产物，防止新旧包并存
rm -rf "$DIST_DIR"/SubPulse* "$DIST_DIR/${DISPLAY_NAME}-Universal.app"

cd "$SCRIPT_DIR"

build_arch() {
    local arch="$1"
    echo "==> 编译 macOS Release ($arch)..."
    swift build ${SWIFTPM_FLAGS:-} -c release --arch "$arch"
    local bin_dir
    bin_dir="$(swift build ${SWIFTPM_FLAGS:-} -c release --arch "$arch" --show-bin-path)"
    cp "$bin_dir/$APP_NAME" "$STAGE_DIR/${APP_NAME}-${arch}"
}

package_bundle() {
    local binary_path="$1"
    local app_bundle="$2"

    echo "==> 组装 $(basename "$app_bundle") -> $app_bundle ..."
    rm -rf "$app_bundle"
    mkdir -p "$app_bundle/Contents/MacOS" "$app_bundle/Contents/Resources"

    cp "$binary_path" "$app_bundle/Contents/MacOS/$APP_NAME"
    chmod +x "$app_bundle/Contents/MacOS/$APP_NAME"

    if [ -f "$SCRIPT_DIR/Resources/AppIcon.icns" ]; then
        cp "$SCRIPT_DIR/Resources/AppIcon.icns" "$app_bundle/Contents/Resources/AppIcon.icns"
    fi

    cat > "$app_bundle/Contents/Info.plist" << EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>zh_CN</string>
    <key>CFBundleExecutable</key>
    <string>${APP_NAME}</string>
    <key>CFBundleIconFile</key>
    <string>AppIcon</string>
    <key>CFBundleIdentifier</key>
    <string>com.subpulse.macos</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>${DISPLAY_NAME}</string>
    <key>CFBundleDisplayName</key>
    <string>${DISPLAY_NAME}</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>${VERSION_NAME}</string>
    <key>CFBundleVersion</key>
    <string>${VERSION_CODE}</string>
    <key>LSMinimumSystemVersion</key>
    <string>13.0</string>
    <key>LSUIElement</key>
    <true/>
    <key>NSHighResolutionCapable</key>
    <true/>
</dict>
</plist>
EOF

    if [ -x "$HOME/.config/codesigning/sign-local.sh" ]; then
        echo "==> 固定本地证书签名 $(basename "$app_bundle")..."
        "$HOME/.config/codesigning/sign-local.sh" "$app_bundle"
    else
        echo "==> ad-hoc 签名 $(basename "$app_bundle")..."
        codesign --force --deep --sign - "$app_bundle" >/dev/null 2>&1 || true
    fi

    echo "==> 打包完成：$app_bundle"
}

package_zip() {
    local app_bundle="$1"
    local zip_path="$2"
    echo "==> 使用 ditto 打包分发压缩包 $(basename "$zip_path")..."
    rm -f "$zip_path"
    ditto -c -k --sequesterRsrc --keepParent "$app_bundle" "$zip_path"
    echo "==> 完成：$zip_path"
}

case "$MODE" in
    native)
        HOST_ARCH="$(uname -m)"
        build_arch "$HOST_ARCH"
        package_bundle "$STAGE_DIR/${APP_NAME}-${HOST_ARCH}" "$DIST_DIR/${DISPLAY_NAME}.app"
        ;;
    arm64)
        build_arch arm64
        package_bundle "$STAGE_DIR/${APP_NAME}-arm64" "$DIST_DIR/${DISPLAY_NAME}.app"
        package_zip "$DIST_DIR/${DISPLAY_NAME}.app" "$DIST_DIR/${DISPLAY_NAME}-arm64.app.zip"
        ;;
    universal)
        build_arch arm64
        build_arch x86_64
        echo "==> 合并通用二进制 (arm64 + x86_64)..."
        lipo -create \
            "$STAGE_DIR/${APP_NAME}-arm64" \
            "$STAGE_DIR/${APP_NAME}-x86_64" \
            -output "$STAGE_DIR/${APP_NAME}-universal"
        mkdir -p "$STAGE_DIR/universal"
        package_bundle "$STAGE_DIR/${APP_NAME}-universal" "$STAGE_DIR/universal/${DISPLAY_NAME}.app"
        package_zip "$STAGE_DIR/universal/${DISPLAY_NAME}.app" "$DIST_DIR/${DISPLAY_NAME}-Universal.app.zip"
        ;;
    all)
        build_arch arm64
        build_arch x86_64
        package_bundle "$STAGE_DIR/${APP_NAME}-arm64" "$DIST_DIR/${DISPLAY_NAME}.app"
        package_zip "$DIST_DIR/${DISPLAY_NAME}.app" "$DIST_DIR/${DISPLAY_NAME}-arm64.app.zip"
        echo "==> 合并通用二进制 (arm64 + x86_64)..."
        lipo -create \
            "$STAGE_DIR/${APP_NAME}-arm64" \
            "$STAGE_DIR/${APP_NAME}-x86_64" \
            -output "$STAGE_DIR/${APP_NAME}-universal"
        mkdir -p "$STAGE_DIR/universal"
        package_bundle "$STAGE_DIR/${APP_NAME}-universal" "$STAGE_DIR/universal/${DISPLAY_NAME}.app"
        package_zip "$STAGE_DIR/universal/${DISPLAY_NAME}.app" "$DIST_DIR/${DISPLAY_NAME}-Universal.app.zip"
        ;;
    *)
        echo "用法: $0 [native|arm64|universal|all]" >&2
        exit 1
        ;;
esac
