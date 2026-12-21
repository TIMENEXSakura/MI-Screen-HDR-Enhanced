#!/system/bin/sh
# Resolve only the AIDL RemoteSubmix getter in the running audio HAL.
symbol=_ZN4aidl7android8hardware5audio4core18ModuleRemoteSubmix19getNominalLatencyMsERKNS0_5media5audio6common15AudioPortConfigE
elf=/system/bin/readelf
locate_getter() {
    # Require a little-endian arm64 shared object.
    header=$("$bb" od -An -tx1 -N20 "$1" | "$bb" tr -d ' \n')
    case "$header" in 7f454c46020101??????????????????0300b700) ;; *) return 1;; esac
    "$elf" -Ws "$1" > symbols.tmp || return 1
    info=$("$bb" awk -v symbol="$symbol" '
        $4=="FUNC" && $7!="UND" {
            a=("0x" $2)+0; b=a+$3
            if ($8==symbol && ($5=="GLOBAL" || $5=="WEAK") && ($3==8 || $3==12)) {
                start=a; len=$3; n++
            } else {lo[NR]=a; hi[NR]=b}
        }
        END {
            if(n!=1 || start%4)exit 1
            for(j in lo)if(lo[j]<start+len && (hi[j]>start || lo[j]==start))exit 1
            printf "%.0f %d\n",start,len
        }' symbols.tmp) || return 1
    addr=${info% *}
    length=${info#* }
    # Translate virtual address via the executable, non-writable PT_LOAD.
    off=$("$elf" -Wl "$1" | "$bb" awk -v a="$addr" -v l="$length" '
        $1=="LOAD" && / R *E / && a >= ($3+0) && a+l <= ($3+0)+($5+0) {
            result=($2+0)+a-($3+0); found++
        }
        END{if(found!=1 || result<0 || result%4)exit 1;printf "%.0f",result}') || return 1
    code=$("$bb" od -An -tx1 -j "$off" -N "$length" "$1" | "$bb" tr -d ' \n')
    case "$length:$code" in
        12:5f2403d5????????c0035fd6) off=$((off+4));;
        8:????????c0035fd6) ;;
        *) return 1;;
    esac
    word=$("$bb" od -An -tu4 -j "$off" -N4 "$1" | "$bb" tr -d ' \n')
    [ -n "$word" ] && [ $((word & 0xffe0001f)) -eq $((0x52800000)) ] || return 1
    ms=$(((word >> 5) & 65535))
    if [ "$ms" = 10 ] && [ "${2:-}" = upgrade ]; then :; else
        [ "$ms" -ge 12 ] && [ "$ms" -le 60 ] || return 1
    fi
    echo "$off $ms"
}
discover() {
    [ -x "$elf" ] || return 1
    hp=$("$bb" timeout 5 /system/bin/dumpsys --pid "$module_service") || return 1
    case "$hp" in ""|*[!0-9]*) return 1;; esac
    exe=$("$bb" readlink "/proc/$hp/exe") || return 1
    hal_name=${exe##*/}
    case "$hal_name" in ""|*[!a-zA-Z0-9_.@+-]*) return 1;; esac
    [ "$(/system/bin/pidof "$hal_name")" = "$hp" ] || return 1
    "$bb" awk '$2~/x/ && $6~/\.so$/ && NF==6 {print $5,$6}' "/proc/$hp/maps" | "$bb" sort -u > libraries.tmp
    target=""
    while read -r inode path; do
        safe_path "$path" || continue
        "$bb" grep -aqF "$symbol" "$path" || continue
        [ "$("$bb" stat -c %i "$path")" = "$inode" ] || return 1
        if ! "$elf" -Ws "$path" | "$bb" awk -v s="$symbol" '$8==s&&$7!="UND"{ok=1}END{exit !ok}'; then continue; fi
        [ -z "$target" ] || return 1
        match=$(locate_getter "$path" upgrade) || return 1
        target=$path
        old=${match#* }
        offset=${match% *}
    done < libraries.tmp
    [ -n "$target" ] && [ "$(/system/bin/pidof "$hal_name")" = "$hp" ]
}
make_image() {
    discover || return 1
    # A running 1.1+ overlay already has the reduced period. Reuse only the
    # exact active image with its original firmware binding. Never patch twice.
    if [ "$old" = 10 ]; then
        live=/data/adb/modules/mi_recorder_submix
        read -r prior stock active process period location < "$live/plan" || return 1
        [ "$prior" = "$target" ] && [ "$location" = "$offset" ] && [ "$process" = "$hal_name" ] || return 1
        [ "$("$bb" stat -c '%d:%i' "$live/lib-submix.so")" = "$("$bb" stat -c '%d:%i' "$target")" ] || return 1
        [ "$(cat "$live/fingerprint")" = "$(/system/bin/getprop ro.build.fingerprint)" ] || return 1
        [ "${#stock}" = 64 ] && [ "$stock" != "$active" ] && verify "$target" "$active" || return 1
        "$bb" cp "$target" "$image" && verify "$image" "$active" || return 1
        "$bb" cp "$live/plan" plan && "$bb" cp "$live/fingerprint" fingerprint || return 1
        "$bb" rm symbols.tmp libraries.tmp
        return
    fi
    original=$(hash_file "$target") || return 1
    "$bb" cp "$target" "$image.tmp" && verify "$image.tmp" "$original" || return 1
    # Only the low bytes of MOV W0,#ms change for the accepted range.
    printf '\100\001' | "$bb" dd of="$image.tmp" bs=1 seek="$offset" conv=notrunc 2>/dev/null || return 1
    [ "$("$bb" od -An -tx1 -j "$offset" -N4 "$image.tmp" | "$bb" tr -d ' \n')" = 40018052 ] || return 1
    "$bb" cmp -n "$offset" "$target" "$image.tmp" || return 1
    "$bb" cmp "$target" "$image.tmp" $((offset+2)) $((offset+2)) || return 1
    changed=$(hash_file "$image.tmp") && verify "$target" "$original" || return 1
    [ "$changed" != "$original" ] || return 1
    "$bb" mv "$image.tmp" "$image" && "$bb" chmod 0644 "$image" || return 1
    echo "$target $original $changed $hal_name $old $offset" > plan
    /system/bin/getprop ro.build.fingerprint > fingerprint
    "$bb" rm symbols.tmp libraries.tmp
}
