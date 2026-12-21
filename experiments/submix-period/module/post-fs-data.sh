#!/system/bin/sh
set -eu
umask 077
cd "${0%/*}"
. ./common.sh
[ ! -f disable ] && [ ! -f remove ] || exit 0
read_plan || { echo invalid_plan > status; : > disable; exit 1; }
[ ! -e pending ] || rollback previous_boot_incomplete
[ -s fingerprint ] && [ "$(cat fingerprint)" = "$(/system/bin/getprop ro.build.fingerprint)" ] && verify "$target" "$original" || rollback unsupported_firmware
verify "$image" "$changed" || rollback invalid_image
[ -z "$(/system/bin/pidof "$hal_name" || :)" ] || rollback hal_already_started
"$bb" chcon --reference="$target" "$image" || rollback label_failed
cat /proc/sys/kernel/random/boot_id > pending
"$bb" sync
"$bb" mount --bind "$image" "$target" || rollback mount_failed
owned || rollback mount_mismatch
echo mounted > status
