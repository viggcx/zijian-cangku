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

## 2026-12-23 分享菜单（源码已改，未打包）
- Android：Manifest 加 SEND/SEND_MULTIPLE（*/*），相册/微信/文件分享选「互传」；MainActivity handleShareIntent/onNewIntent 收文件+文字，AndroidShare JS 桥分片读取（只允许 eee/源站/workers.dev 域名），网页打开进发送前预览，默认发常用联系人。
- iOS：加 CFBundleDocumentTypes（public.data/image/movie/text），「文件」App 打开文件选互传，onOpenURL 复制进 App 的 SharedInbox，hooShare 消息桥分片读取。未加分享扩展：需 App Group entitlement，自签可能失效/装不上；相册照片分享菜单 iPhone 暂不支持，用网页媒体多选。
- 网页设置最下面有安卓 APK/苹果 IPA/电脑 EXE 下载按钮（releases/latest/download），朋友打开网址到设置底就能下。

## 2026-12-23 安卓软件互传（源码已改，未打包）
- 像快牙传 App：安卓版发送页点「软件互传」，列出手机全部已装 App（图标/名字/版本/大小），勾选一键把 APK 发给绿点选中的设备；分包 App 主包+分包一起发。网页版看不到已装 App，点软件互传提示下载安卓版。
- 实现：Manifest 加 QUERY_ALL_PACKAGES；MainActivity AppsBridge（listInstalledApps/readAppChunkBase64，只允许 eee/源站/workers.dev 三入口域名）。打包新 APK 装上才生效。

## 2026-12-27 安卓标识+版本号（源码已改，未打包）
- versionCode 4 / versionName 1.3；UA 加 HooTransferAndroid/1.3，网页靠它认 App 内打开，旧版无桥不再误报网页版、会提示卸载旧版装新版。
- 注意：CI debug 签名每版不同，覆盖安装会失败，必须先卸载旧版再装新版。

## 2026-12-27 安卓 1.4（versionCode 5）
- 修 listInstalledApps 后台线程读 WebView.getUrl() 永远返回空列表：主线程记录 currentHost，桥只读该变量；单个 App 读取失败跳过，系统应用不带图标、图标 64px。
- UA HooTransferAndroid/1.4。CI debug 签名每版不同，装新版须先卸载旧版。

<!-- build-5 重触发：build-4 iOS 排队取消、发布跳过，安卓 1.4 已打包成功待发布 -->
