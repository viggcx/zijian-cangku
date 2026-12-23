# 互传

文件互传 App，打开统一地址 https://eee.xyz.ci/ 。

- iOS：未签名 IPA，需要用自己的自签工具签名安装。
- Android：APK，可直接安装（系统可能提示允许安装未知应用）。
- Windows：免安装 EXE，双击打开。

源码不包含网站密码。第一次打开输入网站密码后，App 会记住登录状态。

## 2026-12-20 Windows 优化（待云编译 build-2）
- 顶部「选择保存位置」选一次记住（%LocalAppData%\HooTransfer\save-folder.txt），收到自动存那里；「打开保存文件夹」一键打开；默认下载文件夹；状态栏显示保存路径。

## build-2 同步（2026-12-23）
三端均直接加载 https://eee.xyz.ci/ 网页版，网页更新即同步；已加不缓存，打开即最新版。Windows含选择保存位置。
