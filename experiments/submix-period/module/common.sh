#!/system/bin/sh
bb=""
for bin in /data/adb/ksu/bin/busybox /data/adb/ap/bin/busybox /data/adb/magisk/busybox; do
    if [ -x "$bin" ]; then bb=$bin; break; fi
done
[ -n "$bb" ] || exit 1
image="$PWD/lib-submix.so"
module_service=android.hardware.audio.core.IModule/r_submix
safe_path() {
    case "$1" in *..*|*[!a-zA-Z0-9_./+-]*) return 1;; esac
    case "$1" in /vendor/lib64/*.so|/odm/lib64/*.so|/system/lib64/*.so|/system_ext/lib64/*.so|/product/lib64/*.so) return 0;; esac
    return 1
}
hash_file() {
    checksum=$("$bb" sha256sum "$1") || return 1
    echo "${checksum%% *}"
}
verify() { [ "${#2}" = 64 ] && [ "$(hash_file "$1")" = "$2" ]; }
read_plan() {
    [ -s plan ] && read -r target original changed hal_name old offset < plan &&
    safe_path "$target" && [ -n "$hal_name" ] && [ "$original" != "$changed" ]
}
owned() {
    [ -f "$image" ] && [ -f "$target" ] &&
    [ "$("$bb" stat -c '%d:%i' "$image")" = "$("$bb" stat -c '%d:%i' "$target")" ] &&
    verify "$target" "$changed"
}
rollback() {
    : > disable
    echo "$1" > status
    if owned; then "$bb" umount "$target" || echo unmount_pending_reboot >> status; fi
    "$bb" sync
    exit 1
}
