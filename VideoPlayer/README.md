# 视频播放器（Android）

一款轻量、纯粹的本地视频播放器。使用 Kotlin + AndroidX Media3（ExoPlayer）实现，界面为原生 XML 布局。

## 直接安装

Download 目录已附带编译好的调试版安装包：

- `视频播放器-v1.19.2.apk`（约 9.5 MB，minSdk 21 / targetSdk 34）

点击安装即可（系统会提示「未知来源应用」，允许即可）。

## 界面（Material 3 / 系统规范）

- 状态栏沉浸：三个页面全部 edge-to-edge（`enableEdgeToEdge`），状态栏 / 导航栏透明，内容延伸至屏幕边缘，并按 systemBars + displayCutout + IME insets 自动避让；状态栏图标深浅随系统深浅色自动切换
- Material 3 主题 + Android 12+ 动态取色（Material You `DynamicColors`）；颜色统一取 M3 颜色角色
- 允许内容进入刘海区域（shortEdges）；播放页沉浸式全屏，控制栏按刘海 / 系统栏 insets 自动内缩
- 外链页：顶栏背景延伸到状态栏后方；手势导航（小白条）时网页内容延伸到导航条后面保持沉浸，三键导航时自动让出底部空间

## 功能

**启动动画**
- 打开应用：白色背景上应用图标按比例放大铺满屏幕（四周保留白边），停留 1 秒（同时用于后台扫描/加载数据）
- 随后图标缩小并飞向标题「视频播放器」左侧（与标题文字同大小），主界面淡入；标题左侧常驻小图标（26dp）
- 旋转/重建（非首次启动）不再重播
- 白帧成为开场的一部分：点击后先纯白停留 400ms（`whiteHold`）→ 图标从 **1 像素、全透明** 缓慢「从无到有」长到 44dp 种子（320ms，Standard）→ 再放大铺满（520ms，Emphasized Decelerate）→ 停留 1.2s → 沿轻微上拱的弧线飞向标题左侧（560ms，Standard）；`setKeepOnScreenCondition` 保证系统白帧与自绘白帧无缝
- 动画时序与缓动统一在 `AnimTiming`（Material 3 motion tokens + PathInterpolator 曲线：进入/常规/离场三套），要整体调速改一处即可
- 白色启动画面铺满整屏（包含状态栏 / 导航栏后方）：系统栏 insets 只作用在主内容容器上，动画期间手势屏蔽
- 标题揭示动画：图标落位后，其右侧的竖线从点拉出 → 平移至文字右侧一点点 → 折返向左，同时「视频播放器」从右到左逐字显现 → 竖线缩回成点并渐变消失

**桌面快捷方式（长按图标）**
- 静态快捷方式 3 个：`导入视频` / `添加目录` / `打开链接`（res/xml/shortcuts.xml，各自带圆形品牌图标）
- 从快捷方式启动会跳过长动画，直接弹出对应界面（文件选择器 / 目录管理 / 链接输入框）；`MainActivity` 加了 `singleTop` + `onNewIntent` 支持热启动

**纯分组模型（没有「全部」）**
- 顶部标签栏只有自建分组 + 「＋ 新建分组」；默认选中第一个分组，没有分组时提示先创建或导入
- 左右滑动屏幕在各分组之间**循环**切换页面（切页带滑入动画、列表回到顶部；标签栏 / 搜索框 / 多选模式下不响应）
- 长按分组标签可重命名 / 删除分组（只删分组不删文件）

**目录绑定分组**
- 右上角「添加目录」用系统文件夹选择器（SAF）选文件夹后，会**询问把这个目录放入哪个自定义分组**（可选已有分组或新建分组）
- 目录里扫描到的视频只在该分组显示；目录管理里显示「目录名 · 分组名」，可移除目录（仅撤销授权）
- 旧版本添加过、没有绑定分组的目录会自动归到第一个分组

**导入**
- 顶部「导入视频」多选 SAF 文件后，**必须选择一个自定义分组**（已有分组或新建分组）导入
- 导入的外部文件持久保留读取权限；条目异步探测封面、时长、分辨率（内存 + 磁盘缓存，失败不缓存可重试）
- 首次封面加载加速：`.ts/.m2ts` 只拷贝文件开头 4MB 到临时文件截帧（几百毫秒出图），时长/分辨率后台用完整文件补全后自动刷新；并发截帧上限 6、列表前几条并行预热

**从当前分组移出**
- 分组视图多选 → ⋮ →「从当前分组移出」：只影响当前分组（手动导入的删条目；目录扫描来的记入该分组的移出列表），其他分组不受影响
- 重新「添加到分组」可恢复该分组里的显示

**刷新**
- 标签行最右侧的刷新按钮：重新读取目录/分组配置、重新扫描目录、清空内存封面缓存并重新加载（导入后视频/封面没刷出来时点一下即可）

**多选与分组操作**
- 长按任意视频进入多选模式：添加到分组 / 从当前分组移出 / 全选 / 取消选择
- 选中单个视频后 ⋮ 里多出「查看属性」：弹窗显示时长、分辨率、大小、类型、位置、上次播放进度，可一键复制

**外链查看（系统 WebView）**
- 顶部「打开链接」按钮：输入 / 粘贴 http(s) 网址，用系统 WebView 打开网页（不内置浏览器内核）
- 页内：标题、进度条、返回、刷新、在浏览器中打开

**媒体会话（系统与各厂商「灵动岛」）**
- 播放器跑在 Media3 `MediaSessionService`（`PlaybackService`）中，页面通过 `MediaController` 连接
- 退出播放页 / 切到后台 / 退出软件时**自动暂停**；媒体会话与通知保留，可从通知或锁屏继续播放
- Media3 自动发出 MediaStyle 媒体通知（播放控制 / 锁屏 / 通知栏媒体控件）；系统「正在播放」与小米灵动岛、ColorOS 流体云、OriginOS 原子岛、HarmonyOS 实况窗等厂商实时胶囊都读取该媒体会话
- 通知 / 灵动岛封面：`ArtworkProvider` 按需截帧生成 512px JPEG 缓存提供
- 音频焦点自动处理、WakeLock 息屏继续播放（被通知控制时）；点通知回到应用；Android 13+ 首次播放请求通知权限

**浏览器「外置视频播放器」**
- 浏览器/其他应用可用本应用打开视频：`VIEW` + http/https 视频链接（`video/*`）与 HLS（`application/x-mpegURL` / `application/vnd.apple.mpegurl`），已注册 `BROWSABLE`
- 新增 `media3-exoplayer-hls` 依赖支持 m3u8 流；网络链接直接由 ExoPlayer 播放（已声明 INTERNET、允许明文 http），不再给网络链接挂本地封面 ContentProvider

**播放器**
- ExoPlayer 硬解播放；播放/暂停、±10 秒、进度条、分组内上一个/下一个
- 顶部「选集」按钮：列出当前分组（播放列表）的全部视频，单选跳转；「跳过此视频」：直接切到分组下一个视频
- 倍速 0.5x–2.0x、画面比例（适应/裁剪/拉伸）、横竖屏切换、沉浸式全屏
- 手势：左半屏调亮度、右半屏调音量；单击显示/隐藏控制栏
- 记住每个视频的播放进度，自动续播

## 工程结构

```
app/src/main/java/com/videoplayer/local/
├── MainActivity.kt        视频库（分组标签、目录/导入、多选、刷新）
├── PlayerActivity.kt      播放页（MediaController、自定义控制层、手势）
├── WebActivity.kt         外链查看页（系统 WebView）
├── PlaybackService.kt     MediaSessionService（ExoPlayer + 媒体会话 / 媒体通知）
├── ArtworkProvider.kt     为媒体通知/灵动岛提供视频封面（截帧 + 缓存）的 ContentProvider
├── SwipeInterceptLayout.kt 全屏左右滑切分组的手势容器
├── DirectoryStore.kt      已授权目录列表（含所属分组）
├── DirectoryScanner.kt    按 SAF 目录递归扫描视频（按分组归类）
├── GroupStore.kt          自定义分组存储（条目 + 组内移出列表）
├── GroupContent.kt        分组内容合并（目录扫描结果 + 分组条目，去重/过滤移出）
├── VideoAdapter.kt        视频列表适配器（多选状态、异步缩略图/元数据）
├── ThumbnailLoader.kt     缩略图/时长/分辨率加载（内存 + 磁盘缓存、限流截帧）
├── VideoItem.kt           视频数据模型
└── Formats.kt             时长 / 文件大小格式化
app/src/main/res/
├── layout/                activity_main / activity_player / activity_web / item_video
├── drawable/              矢量图标与背景
└── values/, values-night/ 颜色、主题（支持深色模式）、字符串
```

## 环境要求

- Android 5.0（API 21）及以上（AndroidX/Media3/Material3 的硬性下限：再往下需整换技术栈，Android 2.2 无法用当前 ExoPlayer 方案支持）
- 编译：JDK 17、Android SDK Platform 34、Build-Tools 34.0.0
- Gradle 8.7（AGP 8.5.2）、Kotlin 1.9.24

## 构建

用 Android Studio 打开 `VideoPlayer` 目录直接运行；或命令行：

```bash
./gradlew :app:assembleDebug
```

生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。

依赖仓库在 `settings.gradle.kts` 中配置了阿里云镜像 + Google/MavenCentral。

## 权限说明

- `INTERNET`：外链页系统 WebView 加载网页
- `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_MEDIA_PLAYBACK`：媒体会话前台服务
- `POST_NOTIFICATIONS`：Android 13+ 的媒体通知 / 灵动岛胶囊（首次播放时请求）
- `WAKE_LOCK`：被通知控制继续播放时保持唤醒
- 目录访问、文件导入全部通过系统 SAF 授权，不申请任何媒体 / 存储权限
