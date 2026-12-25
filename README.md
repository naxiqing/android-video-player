# Android 视频播放器（双版本同仓）

一个纯本地视频播放器项目，同一仓库内包含两个可独立构建的版本：

| 版本 | 目录 | 最低系统 | 技术栈 | APK |
|---|---|---|---|---|
| **标准版**（推荐） | [`VideoPlayer/`](VideoPlayer/) | Android 5.0（API 21+） | Kotlin · AndroidX · Media3 ExoPlayer · Material 3 | `视频播放器-v1.19.2.apk` |
| **经典安卓版本兼容** | [`经典安卓版本兼容/`](经典安卓版本兼容/) | Android 1.0 ~ 4.4（API 1 ~ 19） | 纯 Java · 仅系统框架 API（VideoView/MediaPlayer） | `LegacyCompat-Android1-4.4-v1.6.0.apk`（发布页显示名“经典安卓版本兼容-v1.6.0.apk”） |

两个版本包名不同（`com.videoplayer.local` / `com.videoplayer.legacy`），可同时安装。

---

## 标准版 · VideoPlayer（Android 5.0+）

Kotlin + AndroidX Media3（ExoPlayer）实现，原生 XML 布局，支持动态取色（Material You）、edge-to-edge。

**主要功能**
- 纯分组模型（没有「全部」）：顶部标签栏为自建分组 + 新建分组；左右滑动屏幕在分组间循环切换
- 目录绑定分组：SAF 选择文件夹并绑定到分组，仅扫描这些目录；添加/移除目录
- 多选导入：SAF 文件选择器多选视频 → 选择自定义分组导入（持久授权）
- 从当前分组移出（仅本组隐藏，不影响其他分组/文件）；重新添加恢复
- 播放器：ExoPlayer 硬解；中央 快退 / 播放暂停 / 快进，左下 上一个 / 播放 / 下一个，右下 倍速(0.5x/1x/2x/3x) / 画面比例 / 选集 / 旋转；双击播放暂停；手势亮度/音量；记住进度、自动续播；外挂字幕（srt/vtt/ass/ttml）；选集（分组内）；播完自动下一集
- 性能：封面缩略图内存 + 磁盘缓存、TS 两段式快速截帧（秒出封面）、并发限流 + 逐条预加载、整段读入内存 + 下一条预加载（LRU 预算 + 大文件回退）
- 后台与系统集成：Media3 `MediaSessionService` 媒体通知（锁屏/通知/各厂商「灵动岛」胶囊自动读取）、通知封面（截帧 ContentProvider）、退出自动暂停；Android 13+ 通知权限
- 启动动画「一镜到底」：白帧 → 1px 种子长出 → 放大铺满 → 弧线飞向标题左侧 → 竖线揭示标题；单时间轴逐帧渲染 + 高刷新率锁定
- 外链查看：系统 WebView 页（不内置浏览器内核）；浏览器「外置视频播放器」支持 http(s) 视频链接与 HLS
- 桌面长按快捷方式：导入视频 / 添加目录 / 打开链接

**详情与权限说明见 [VideoPlayer/README.md](VideoPlayer/README.md)。**

## 经典安卓版本兼容 · 经典安卓版本兼容/（Android 1.0 ~ 4.4）

独立老系统构建，只用 API 1 就存在的框架接口（Activity / ListView / Spinner / AlertDialog / OptionsMenu / VideoView / MediaPlayer / MediaController / SharedPreferences / org.json），无 AndroidX、无 Kotlin、无原生库，单 dex 约 25 KB；`minSdk = 1`，`targetSdk = 19`。

**已实现**
- 分组（Spinner 切换；菜单新建/重命名/删除）
- 目录绑定分组（输入路径，递归扫描视频后缀）、搜索、刷新
- 长按多选 → 移出所选（仅本组隐藏）、恢复隐藏
- 播放页：VideoView + MediaController、上一个/下一个、选集、播完自动下一个、记住进度、退出自动暂停

**受系统能力限制的差异**：无 SAF 导入（改填路径）、无 HLS/字幕/倍速、无媒体通知/灵动岛、无缩略图、无启动动画与手势等 API 21+ 能力。
详见 [经典安卓版本兼容/README.md](经典安卓版本兼容/README.md)。

---

## 构建

两个目录各自独立构建（JDK 17 + Android SDK Platform 34 + Build-Tools 34.0.0，Gradle 8.7 / AGP 8.5.2）：

```bash
cd VideoPlayer   && ./gradlew :app:assembleDebug   # 标准版
cd 经典安卓版本兼容 && ./gradlew :app:assembleDebug   # 经典安卓版本兼容
```

APK 输出于各自 `app/build/outputs/apk/debug/app-debug.apk`。

## 仓库结构

```
.
├── README.md
├── VideoPlayer/     # 标准版工程（Kotlin + Media3，详见其 README）
└── 经典安卓版本兼容/    # 经典安卓版本兼容（纯 Java，API 1+；应用名“视频播放器-安卓经典版本兼容”，桌面名“视频播放器”）
```

## 致谢与声明

- 标准版基于 [AndroidX Media3](https://github.com/androidx/media)（Apache-2.0）
- 仅用于本地视频播放与学习交流；请自行确保对播放内容的合法使用权
