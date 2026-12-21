#!/system/bin/sh
# Read-only version handshake, shared by the two independently installed modules.
dir=${0%/*}
case "${1:-}" in ""|*[!a-f0-9-]*) exit 1;; esac
[ "${#1}" = 36 ] || exit 1
prop="$dir/module.prop"
printf 'protocol=mi-module-info/1\nchallenge=%s\nboot=%s\n' "$1" "$(cat /proc/sys/kernel/random/boot_id)"
sed -n '/^id=/p; /^version=/p; /^versionCode=/p' "$prop"
