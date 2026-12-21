# Run by the manager with a fresh nonce. Only the two known directories are queried.
[ "$(id -u)" = 0 ] && [ -r /data/adb/modules ] || exit 10
base=/data/adb
boot=$(cat /proc/sys/kernel/random/boot_id) || exit 11
query() {
    dir=$1
    slot=$2
    prop="$dir/module.prop"
    [ -f "$prop" ] || return 0
    [ ! -L "$dir" ] && [ ! -L "$prop" ] || return 1
    [ "$(sed -n 's/^id=//p' "$prop")" = "$id" ] || return 1
    ver=$(sed -n 's/^version=//p' "$prop")
    code=$(sed -n 's/^versionCode=//p' "$prop")
    state=installed
    via=metadata
    if [ -f "$dir/module-info.sh" ]; then
        answer=$(/system/bin/sh "$dir/module-info.sh" "$nonce") || return 1
        expected=$(printf 'protocol=mi-module-info/1\nchallenge=%s\nboot=%s\nid=%s\nversion=%s\nversionCode=%s' "$nonce" "$boot" "$id" "$ver" "$code")
        [ "$answer" = "$expected" ] || return 1
        via=reply
    fi
    if [ "$slot" = pending ]; then
        state=reboot
    elif [ -e "$dir/remove" ]; then
        state=removing
    elif [ -e "$dir/disable" ]; then
        state=disabled
    elif [ "$id" = mi_screen_hdr_enhanced ] && [ -f "$dir/control.sh" ] &&
         [ "$(cat "$dir/communication.protocol" 2>/dev/null)" = mi-screen-hdr-enhanced/2 ]; then
        answer=$(/system/bin/sh "$dir/control.sh" status "$nonce") || return 1
        field() { printf '%s\n' "$answer" | sed -n "s/^$1=//p"; }
        [ "$(field protocol)" = mi-screen-hdr-enhanced/2 ] && [ "$(field challenge)" = "$nonce" ] &&
            [ "$(field boot)" = "$boot" ] && [ "$(field installation)" = "$(cat "$dir/installation.id")" ] || return 1
        state=$(field stage)
        [ "$via" = reply ] || via=legacy
    elif [ "$id" = mi_recorder_submix ] && [ -f "$dir/status" ]; then
        state=$(head -n1 "$dir/status")
        case "$state" in
            hal_loaded)
                pid=$(dumpsys --pid android.hardware.audio.core.IModule/r_submix)
                ino=$(stat -c %i "$dir/lib-submix.so")
                if [ -f "$dir/loaded" ] && [ "$(cat "$dir/loaded")" != "$boot $pid $(pidof audioserver)" ]; then
                    state=stale
                fi
                case "$pid:$ino" in *[!0-9:]*|:*|*:) state=stale;; *)
                    awk -v i="$ino" '$5==i && $2~/x/{seen=1}END{exit !seen}' "/proc/$pid/maps" || state=stale;;
                esac;;
            waiting_for_reboot) state=reboot;;
            mounted) state=waiting;;
            *) state=failed;;
        esac
    fi
    printf '%s|%s|%s|%s|%s|%s|%s\n' "$nonce" "$id" "$slot" "$ver" "$code" "$state" "$via"
}
for id in mi_screen_hdr_enhanced mi_recorder_submix; do
    live="$base/modules/$id"
    next="$base/modules_update/$id"
    # KernelSU creates an update marker and a copy of module.prop before first boot.
    if [ -f "$live/module.prop" ] && { [ ! -f "$live/update" ] || [ -f "$live/control.sh" ] || [ -f "$live/service.sh" ]; }; then
        query "$live" current || printf '%s|%s|error\n' "$nonce" "$id"
    fi
    if [ -f "$next/module.prop" ]; then
        query "$next" pending || printf '%s|%s|error\n' "$nonce" "$id"
    elif [ -f "$live/update" ]; then
        printf '%s|%s|error\n' "$nonce" "$id"
    fi
    printf '%s|%s|end\n' "$nonce" "$id"
done
