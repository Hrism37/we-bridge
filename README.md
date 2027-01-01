# WE Bridge

自己从 Steam 创意工坊下载 Wallpaper Engine 桌面壁纸，并在平板上直接打开看——不依赖官方 Android 版 Wallpaper Engine。

## 它能做什么

- **粘贴工坊链接并下载**：把 Steam 创意工坊壁纸链接粘到首页，登录后下载自己有权访问的壁纸（不提供站内搜索）
- **Steam 扫码登录**：设置页点“扫码登录”，用 Steam 手机 App 扫码确认
- **直接播放视频壁纸**：下载完点「播放」，全屏、循环播放原版 mp4/webm
- **导出**：把作品原始文件复制到下载目录，视频自动通知相册/下载
- **首次启动引导**：申请「所有文件访问」权限

## 目前支持范围

- ✅ 视频壁纸：下载 + App 内全屏循环播放 + 导出
- ✅ 网页壁纸：下载 + App 内 WebView 本地加载（index.html，不联网）+ 导出
- ⚠️ 场景壁纸：能下载和导出原始文件，但 App 内暂不渲染（需要桌面版渲染引擎）
- ❌ 应用程序壁纸：需要 Windows 环境，暂不支持

## 为什么不用官方 Android 版

官方 Android 版不能直接下载工坊，只能靠电脑局域网传输；这里直接实现了 Steam 工坊下载协议，自己下载、自己播放。

## 目录

```
/sdcard/DSH/WEBridge/source/     工坊原始文件（每张壁纸一个 id 目录）
/sdcard/Download/DSH-Go/WE-Bridge/export/<id>/   导出的文件
```

> 首次启动会要求「所有文件访问」权限（Android 11+）。系统设置里找不到入口时，
> 打开 设置 → 应用 → WE Bridge → 权限 → 所有文件访问。

## 构建

不本地打包，走 GitHub Actions：

```
Actions → build → Run workflow
```

产物在 run 的 Artifacts 里（`apk`）。

要出签名包，配这几个 Secret：`WBR_KEYSTORE_B64`、`WBR_KEYSTORE_PASSWORD`、
`WBR_KEY_ALIAS`、`WBR_KEY_PASSWORD`。不配就只出 debug 包。

## 技术要点

- 工坊下载走 Steam CM + CDN：`getDepotDecryptionKey` → `getManifestRequestCode`
  → `downloadManifest` → 分块拉密文 → AES-CBC 解密 + LZMA/Zstd 解压
- 下载到 `source/<id>/` 后按文件判断类型：`scene.pkg` → 场景，`index.html` → 网页，其余有视频 → 视频
- 视频播放用 Android 原生 VideoView（全屏横屏、循环播放），网页壁纸用本地 WebView 加载

## 边界

只处理你自己 Steam 账号能访问的作品。不含任何壁纸内容，不提供公开下载源。

Wallpaper Engine 是 Kristjan Skutta 的作品，本项目与官方无关。
