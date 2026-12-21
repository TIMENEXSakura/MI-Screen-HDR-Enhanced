#!/system/bin/sh
set -eu
umask 077
cd "${0%/*}"
. ./common.sh
[ -s pending ] && [ ! -e disable ] && [ ! -e remove ] || exit 0
[ "$(cat pending)" = "$(cat /proc/sys/kernel/random/boot_id)" ] || exit 0
read_plan || { echo invalid_plan > status; : > disable; exit 1; }
owned || rollback overlay_not_visible
inode=$("$bb" stat -c %i "$image")
# Never kill or restart a shared audio process. Fail closed on a crash or
# startup timeout, and do not clear the boot marker until both services settle.
hal=""
server=""
stable=0
for i in $("$bb" seq 1 100); do
    "$bb" sleep 2
    h=$(/system/bin/pidof "$hal_name" || :)
    a=$(/system/bin/pidof audioserver || :)
    [ -z "$hal" ] || [ "$h" = "$hal" ] || rollback hal_restarted
    [ -z "$server" ] || [ "$a" = "$server" ] || rollback audioserver_restarted
    hal=$h
    server=$a
    [ -n "$h" ] && [ -n "$a" ] || continue
    stable=$((stable+1))
    [ "$stable" -ge 5 ] || continue
    "$bb" awk -v i="$inode" '$5==i && $2~/x/ {seen=1} END {exit !seen}' "/proc/$h/maps" || rollback image_not_loaded
    [ "$(/system/bin/getprop sys.boot_completed)" = 1 ] || continue
    pid=$("$bb" timeout 5 /system/bin/dumpsys --pid "$module_service" || :)
    [ "$pid" = "$hal" ] || rollback audio_registration_missing
    # Tie the running module report to this boot and the verified services.
    # Consumers must re-query mixer periods for each recording.
    printf '%s %s %s\n' "$(cat /proc/sys/kernel/random/boot_id)" "$hal" "$server" > loaded.tmp
    "$bb" mv loaded.tmp loaded
    echo hal_loaded > status
    "$bb" rm pending
    exit 0
done
rollback audio_startup_timeout
