# 经典安卓版本兼容（兼容 Android 1.0 ~ 4.4）

独立的老系统兼容构建，**只使用 Android 1.0（API 1）就存在的框架接口**（Activity / ListView / Spinner / AlertDialog / VideoView / MediaPlayer / SharedPreferences / org.json），无 AndroidX、无 Media3、无 Kotlin、无原生库，单 dex 约 25 KB。

- 包名：`com.videoplayer.legacy`（可与主版本共存）
- `minSdk = 1`，`targetSdk = 19`

## v1.7.0 更新

- 修复启动闪黑：系统启动预览窗口（首帧前）改为纯白帧（`LegacyTheme.windowBackground=white`），与启动动画白帧无缝；主界面自加黑底保持深色 UI；播放页单独用黑底主题（`LegacyPlayerTheme`）避免进播放页白闪

## v1.6.0 更新

- 封面/时长增加**磁盘缓存**（`cacheDir/thumbs/<md5>.jpg` + `.meta`）：第二次启动直接读图，不再每次重建缩略图；截帧失败不落盘、下次可重试

## v1.5.0 更新

- 启动时不再自动弹出输入法：主根布局 `focusableInTouchMode` 抢初始焦点 + 清单 `windowSoftInputMode="stateHidden"` + 代码 `requestFocus`
- 应用名改为「视频播放器-安卓经典版本兼容」；桌面图标只显示「视频播放器」（Activity label 单独指定）

## v1.4.0 更新

- 加上与现代版同款的「一镜到底」启动动画：白帧 → 1px 种子长出 → 放大铺满 → 停留 → 弧线飞到标题左侧 → 白底/内容淡入 → 竖线点动成线 → 滑到右端 → 折返逐字(从右到左)揭示标题 → 收点淡出
  - 由 `LegacySplash` 用 Handler 逐帧(≈16ms)驱动单时间轴，缓动曲线是自实现的三次贝塞尔求值（不依赖 API21 的 PathInterpolator）
  - 主界面顶部新增「小图标 + 视频播放器」标题行（动画落点）；应用图标换成自绘 PNG（drawable-nodpi/ic_legacy_logo.png）
  - API 11+（Android 3.0+）完整生效；API 1~10 无属性动画能力，降级为白底大图标停留 1.2 秒后淡出
  - 非首次启动（旋转/重建）不重播

## v1.3.0 更新

- 播放页改为**全屏横屏**：`FLAG_FULLSCREEN` + 横屏锁定 + VideoView 铺满整屏（不再被标题/按钮挤出黑边）
- 标题 + 上一个/下一个/选集 收进顶部半透明浮层：单击画面显隐，播放时 4 秒自动隐藏；进度条/播放仍用系统 MediaController
- 屏幕常亮（FLAG_KEEP_SCREEN_ON）

## v1.2.0 更新

- 列表项加**预览封面**（`MediaMetadataRetriever` 截帧，仅 Android 2.3.3 / API 10+；独立 `LegacyThumbs` 类按需加载）与 **时长 · 大小** 副标题
- 导入的 SAF 文件用 `_display_name` 查询真实标题（之前误把文档 ID 当标题），并记录 `_size`；旧版存错的标题打开时会自动纠正
- 缩略图后台线程池加载（2 线程）+ 内存缓存，加载完自动刷新列表

## v1.1.0 更新

- 新设备不再依赖实体菜单键：主界面加上屏幕按钮（新建分组 / 添加目录 / 导入视频 / 刷新 / 更多），带菜单键的老机仍同时保留 OptionsMenu
- 新增「导入视频」：Android 4.4（API 19）及以上用系统文件选择器多选视频（SAF，持久读取授权）加入当前分组，播放走 `VideoView.setVideoURI`；API 19 以下自动隐藏该按钮
- 列表同时显示目录扫描到的文件与导入的条目，隐藏/移出逻辑对两者通用

## 已实现（尽量与主版本对齐）

- **分组**：Spinner 切换分组；菜单：新建 / 重命名 / 删除分组（删除不影响文件）
- **目录绑定分组**：菜单「添加目录」输入路径（默认 `/sdcard`），绑定到当前分组；递归扫描常见视频后缀；刷新
- **搜索**：按文件名实时过滤
- **长按多选 → 移出所选（仅本组隐藏）**：只在该分组不显示，文件与其他分组不受影响；「恢复隐藏」清除当前分组隐藏列表；返回键取消选择
- **播放页**：`VideoView` + `MediaController`（播放/暂停/拖动为系统控件）、标题/序号、上一个、下一个、选集（列表跳转）、播完自动下一个、记住每个视频的播放进度、退出自动暂停

## 受系统能力限制的差异

- 没有 SAF → 不支持系统文件选择器「导入视频」，目录用输入路径代替
- 老系统没有 Media3：无 HLS、外挂字幕、倍速（`setPlaybackParams` 是 API23+）、后台媒体会话通知 / 灵动岛、封面缩略图
- 没有启动动画、手势调亮度/音量、双击播放暂停、属性查看、浏览器外链页、桌面快捷方式

## 构建

```bash
./gradlew :app:assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`（已复制为 `视频播放器-经典版v1.0.0.apk`）
