# IPTV Live

一个面向 Android TV 和手机的 IPTV 直播客户端，使用 Kotlin、Jetpack Compose 和 Media3 ExoPlayer 构建。应用本身不内置任何直播源，启动后需要自行添加合法的 M3U / TXT 播放列表地址。

## 功能

- 解析 M3U / M3U8 / TXT 直播源，支持频道分组、按播放地址去重、UTF-8 / GBK 编码自动识别。
- 通过 Media3 ExoPlayer 播放直播流，支持 HLS、RTSP、RTMP 等常见协议。
- 内置 MP2（MPEG-1 Layer II）音频软解，适配大量使用 MP2 音频的国内 IPTV 频道。
- 直播源列表和当前源持久化保存；频道列表在内存中维护，切换源时重新拉取。
- 电视端整屏播放：上下键换台，右键打开选台面板，菜单键进入设置，OK 暂停 / 继续，返回键二次确认退出。
- 手机端复用全屏播放界面并锁定横屏：点击右侧区域打开选台面板，点击其他区域暂停 / 继续。
- 支持在设置页输入链接添加源，也支持电视显示二维码、手机在同 Wi-Fi 下扫码发送直播源地址。
- 提供 `local` 和 `general` 两个渠道：`local` 预置一个局域网默认源，`general` 不预置任何源。

## 环境要求

- JDK 17
- Android SDK Platform 37（项目设置 `compileSdk = 37`、`compileSdkMinor = 2`）
- Android SDK Platform 34（`targetSdk = 34`）
- `minSdk = 24`，即 Android 7.0 及以上

## 获取代码

```bash
git clone git@github.com:Wayaer/IPTVLive.git
cd IPTVLive
```

## 构建

项目使用 Gradle Wrapper。Windows 下使用 `gradlew.bat`，macOS / Linux 下使用 `./gradlew`。

```bash
# 构建通用渠道 Debug 包
./gradlew :app:assembleGeneralDebug

# 构建通用渠道 Release 包
./gradlew :app:assembleGeneralRelease

# 构建局域网渠道 Release 包
./gradlew :app:assembleLocalRelease

# 运行单元测试
./gradlew :app:test
```

Windows PowerShell 示例：

```powershell
.\gradlew.bat :app:assembleGeneralRelease
```

apk 按 ABI 分别产出 `armeabi-v7a` 和 `arm64-v8a` 包，不生成包含全部架构的通用包。产物位于 `app/build/outputs/apk/` 对应渠道和构建类型目录下。

> Release 包当前复用 debug 签名配置，主要用于电视侧载和安装验证，不适合直接作为正式发布包。

## 使用

1. 安装并打开应用。首次启动若没有直播源，会直接进入设置页。
2. 在右侧操作列选择「输入链接添加」或「手机扫码添加」。
3. 粘贴 M3U / M3U8 / TXT 地址；应用会先拉取并解析，成功后才保存到源列表。
4. 使用「设为当前源」或「刷新频道列表」载入频道，随后进入播放页。
5. 遥控器按菜单键可从播放页进入设置页，管理已保存的源。

扫码添加要求手机和电视连接同一个 Wi-Fi。电视会在局域网内启动一个临时 HTTP 服务并展示二维码，手机扫码后在网页中粘贴地址并发送到电视，再在电视上确认添加。

## 目录结构

```text
app/src/main/java/com/iptv/live/
├── data/       # 直播源模型、解析、网络拉取、持久化
├── player/     # ExoPlayer 控制器与 MP2 音频解码
└── ui/         # 设置页、播放页、主题和组件
```

## 技术栈

Kotlin、Jetpack Compose、Material 3、Media3 ExoPlayer、OkHttp、DataStore Preferences、ZXing、JLayer。
