#!/system/bin/sh
ui_print "正在识别已加载的 AIDL 内录服务"
(
    cd "$MODPATH" || exit 1
    . ./common.sh
    . ./match.sh
    make_image && read_plan && verify "$image" "$changed" || exit 1
    echo waiting_for_reboot > status
) || abort "找不到唯一可验证的 ARM64 内录周期函数，未安装"
set_perm_recursive "$MODPATH" 0 0 0755 0644
for s in post-fs-data.sh service.sh; do set_perm "$MODPATH/$s" 0 0 0755; done
ui_print "下次开机生效。若更换固件，请重新匹配。"
