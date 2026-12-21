小米截录增强 · MI Capture Plus · 当前正式版 v1.8.2_a（186）

修复了音频服务重启后，错误提示模块未成功加载的问题。

更名说明
「小米截屏 HDR 增强」现已更名为「小米截录增强」，英文名为 MI Capture Plus。
v1.8.1 及更早版本保留发布时的应用名称和文件名，已安装的用户无需重新安装或改动文件夹。
从 v1.8.2 起，应用使用新名称，APK 文件名以 MI-Capture-Plus- 开头。

HDR 录屏目前仍不可用，日常录屏请关闭「保留 HDR」。HDR 截屏可以继续使用。
新版全自动同步仅在部分高通设备上测试过，不保证所有骁龙机型都能使用，其他平台尚未验证。

录屏音画同步
在 LSPosed 的模块作用域中同时勾选小米录屏和小米截屏，然后重新打开系统录屏。
在「录屏 → 常规」开启「音画同步」，进入「同步方式」。
移除「极限模式」，原「高级同步」改为自定义模式，界面显示「自定义模式（固定偏移）」。
新版「全自动同步（实时校正）」由 @Kudryavka03 提供，无需预先校准。
其他更新包括内录双声道、麦克风立体声、录屏增益、全局音频缓冲和固定帧率，详见 CHANGELOG.md。

正式下载
https://github.com/TIMENEXSakura/MI-Capture-Plus/releases/tag/v1.8.2_a

使用要求
Android 14 或更新版本、ARM64、小米原生截屏、Root，以及支持 API 102 的 LSPosed。
在 LSPosed 中启用本模块，进入「作用域」，同时勾选小米录屏和小米截屏。
- 小米录屏（系统中可能显示为「屏幕录制」）com.miui.screenrecorder
- 小米截屏 com.miui.screenshot

安装底层修复
在「首页 → 底层模块」按需安装「HDR 截屏」和「录屏增强」。确认生效后才会加载对应的增强功能。未生效时，系统应用保持原样，管理器的相关选项置灰并显示原因。
「设置 → 应用语言」支持跟随系统、简体中文或 English，不受模块状态影响。
应用会生成本机挂载模块，并调用现有 Magisk、KernelSU（含 SukiSU）或 APatch 安装器刷入。
沿用现有挂载方式；安装完成后手动重启设备以加载。

选择文件导出
选择“选择 SO 文件并导出”，读取对应设备的原始 SO，点击“修补并导出”。
只生成 ZIP，不与当前手机的库比较，不刷入当前设备。
导出的 ZIP 保存在 Download/MI-Capture-Plus/，在原始库对应的设备及系统版本上通过 Root 管理器安装。
安装包会在目标设备查找并验证对应运行库，再确定挂载位置。

日志与反馈
七个中文阶段显示安装进度；管理器刷入日志原样显示。
完整日志自动保存到 Download/MI-Capture-Plus/logs/。
反馈入口：https://github.com/TIMENEXSakura/MI-Capture-Plus/issues

停用
在 LSPosed 中停用模块，再重新加载系统截屏，可关闭截图增强。
底层挂载模块需在 Root 管理器中另行禁用或卸载，并重启设备。
卸载应用不会自动卸载已有挂载模块。

项目说明
功能、安装和兼容范围见 README.md；构建、实现说明见 DEVELOPMENT.md。
源码按 GPL-3.0 发布，第三方来源及各自许可见 NOTICE.txt、LICENSE、assets/licenses 和 assets/UI-SOURCE.txt。
This software is based in part on the work of the Independent JPEG Group.
