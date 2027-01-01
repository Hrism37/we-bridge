# WE Bridge

把 Steam 创意工坊的 Wallpaper Engine 壁纸，拉到手机上直接用。

## 它能做什么

- **搜索并下载**工坊作品（登录拥有 Wallpaper Engine 的 Steam 账号后下载）
- **Steam 扫码登录**：设置页点“扫码登录”，用 Steam 手机 App 扫码确认即可，无需手动填 token
- **打包**成 Wallpaper Engine 安卓端认的 MPKG
- **一键导入**：直接调起 Wallpaper Engine 的导入界面
- **导出**：把 MPKG 解回文件夹，视频/贴图都是普通文件

## 为什么不直接装 PC 版

Wallpaper Engine 手机端不给下载工坊，只能靠电脑无线传输。在安卓上跑 PC 版
（Wine / DroidDeck 那一路）要 3GB 运行时 + 1GB 桌面，还要转译 x86，装得下也跑不动。

这个思路是绕开引擎：拿到工坊原始文件后，按手机端的格式重新打包，交给官方客户端渲染。

## 目录

产物默认落在 `/sdcard/DSH/WEBridge/`

```
WEBridge/
  source/   工坊原始文件
  mpkg/     打好的包
  export/   解包导出
  inbox/    已交给 WE 的副本
```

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
- MPKG 是自定义容器：`PKGM0014`（视频）/ `PKGM0020`（场景），索引 + payload
- 场景壁纸的 `.tex` 贴图按 DXT1/3/5、RGBA8888 解成 PNG 再重新打包
- 导入靠 `ACTION_VIEW` + `application/vnd.mpkg` 打到
  `io.wallpaperengine.weclient/.BrowseActivity`

## 边界

只处理你自己 Steam 账号能访问的作品。不含任何壁纸内容，不提供公开下载源。

Wallpaper Engine 是 Kristjan Skutta 的作品，本项目与官方无关。
