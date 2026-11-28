#!/usr/bin/env bash
# 把 Go 后端交叉编译成 Android arm64 可执行文件，按 jniLibs 约定命名成 libchatd.so。
#
# 为什么要 cgo：Android 上没有 /etc/resolv.conf，Go 的纯 Go 解析器在 Android 上解析不了
# DNS（net/conf.go 里写明 "DNS requests don't work on Android, so prefer the cgo resolver"），
# 而 serve 要访问 api.deepseek.com。因此必须用 NDK 的 clang 编译，不能 CGO_ENABLED=0。
set -euo pipefail

root=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$root/.android-sdk}}
ndk=${ANDROID_NDK_HOME:-$(ls -d "$sdk"/ndk/* 2>/dev/null | sort -V | tail -1)}
api=26

if [[ -z "$ndk" || ! -d "$ndk" ]]; then
    echo "找不到 NDK：请设置 ANDROID_NDK_HOME，或把 NDK 装到 $sdk/ndk/" >&2
    exit 1
fi

case $(uname -s) in
    Linux) host=linux-x86_64 ;;
    Darwin) host=darwin-x86_64 ;;
    *)
        echo "不支持的构建机：$(uname -s)" >&2
        exit 1
        ;;
esac

cc="$ndk/toolchains/llvm/prebuilt/$host/bin/aarch64-linux-android${api}-clang"
if [[ ! -x "$cc" ]]; then
    echo "找不到交叉编译器：$cc" >&2
    exit 1
fi

out="$root/android/app/src/main/jniLibs/arm64-v8a/libchatd.so"
mkdir -p "$(dirname "$out")"
cd "$root"

# 版本号与 package.json 同源，跟桌面端打包脚本保持一致，避免 App 内版本与实际构建脱节。
version=$(node -p "require('./package.json').version")

# 16KB 页对齐：Android 15 起设备可能使用 16KB 内存页，未对齐的 so 会在新机型上装不上/起不来。
# NDK r28 默认开启，r27 及更早必须显式传；这里写死，避免换 NDK 版本后悄悄退化。
export CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384"

CGO_ENABLED=1 GOOS=android GOARCH=arm64 CC="$cc" \
    go build -trimpath \
    -ldflags "-s -w -X github.com/elegantgx/chat-deepseek/internal/buildinfo.Version=${version}" \
    -o "$out" ./cmd/chat-deepseek

# 对齐结果要能被检查：LOAD 段的 align 必须是 0x4000，否则 Play 与 16KB 设备会报错。
readelf -lW "$out" | awk '/LOAD/ {print "LOAD align:", $NF}' | sort -u

ls -lh "$out"
