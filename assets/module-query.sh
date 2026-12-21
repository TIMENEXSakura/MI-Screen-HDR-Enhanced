# Run by the manager with a fresh nonce. Only the two known directories are queried.
[ "$(id -u)" = 0 ] && [ -r /data/adb/modules ] || exit 10
base=/data/adb
boot=$(cat /proc/sys/kernel/random/boot_id) || exit 11
# A whitelist edit can restart either service. The boot marker records the
# original PIDs for diagnostics only. Check the registered HAL's live mapping.
audio_loaded() {
    pid=$(dumpsys --pid android.hardware.audio.core.IModule/r_submix) || return 1
    server=$(pidof audioserver) || return 1
    case "$pid" in ''|0|*[!0-9]*) return 1;; esac
    case "$server" in ''|0|*[!0-9]*) return 1;; esac
    image=$(stat -c '%d:%i' "$dir/lib-submix.so") || return 1
    dev=${image%:*}
    ino=${image#*:}
    # /proc maps uses hexadecimal major:minor, stat returns Linux dev_t.
    device=$(printf '%02x:%02x' "$(((dev >> 8) & 0xfff))" "$(((dev & 0xff) | ((dev >> 12) & 0xfff00)))")
    awk -v d="$device" -v i="$ino" '
        $2~/x/ && $4==d && ($5 "")==(i "") && $NF!="(deleted)" {seen=1}
        END {exit !seen}' "/proc/$pid/maps"
}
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
                if [ -f "$dir/loaded" ] && [ "$(cut -d' ' -f1 "$dir/loaded")" != "$boot" ]; then
                    state=stale
                elif ! audio_loaded; then
                    # Package startup may overlap a service restart.
                    sleep 1
                    audio_loaded || state=stale
                fi;;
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
