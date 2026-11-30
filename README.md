# FxxkHaoce LSPosed

用于测试用途的好策 Android 客户端 LSPosed 模块。

本模块作用于 `app.haoce.com`，测试 App 版本为 `4.1.7`，用于在授权测试环境中绕过目标 App 的部分运行时检测与限制，包括无障碍检测、屏幕固定、隐藏导航栏、截图/录屏相关限制、截图上传与截图监听等行为。

> 仅供测试使用，请勿用于考试作弊，后果自负。

## 免责声明

请仅在拥有授权的环境中使用本项目。任何未经授权的运行时绕过、隐私规避、考试系统干扰或其他违规用途，均与本项目无关。

请遵守 App 使用规则与学校要求，请勿用于考试作弊等情形，后果自负。

## 功能特性

- 伪装目标无障碍服务已开启、已运行、已连接。
- 阻止 App 强制跳转到 Android 无障碍设置页。
- 绕过悬浮窗检测。
- 绕过屏幕固定/锁定任务相关限制。
- 保留系统导航栏可用，避免被强制隐藏。
- 启动时显示 Hook 生效提示。
- 拦截 App 窗口截图。
- 拦截基于 MediaProjection 的截屏与上传链路。
- 拦截录屏启动与相关兜底逻辑。
- 绕过媒体库截图监听。
- 阻止目标 App 设置 `FLAG_SECURE`，允许用户正常截图。

## 模块信息

| 项目 | 值 |
| --- | --- |
| 模块名称 | `FxxkHaoce` |
| 模块包名 | `com.ysj.fxxk.haoce` |
| 当前版本 | `1.2.1` |
| 目标 App 包名 | `app.haoce.com` |
| 最低 Android SDK | 23 |
| Xposed 最低版本 | 82 |

## 仓库

- 源码仓库：`https://github.com/YSJohnson/FxxkHaoce`
- LSPosed 模块仓库：`https://github.com/Xposed-Modules-Repo/com.ysj.fxxk.haoce`

## 目录结构

```text
FxxkHaoce/
├── build.ps1
├── LICENSE
├── README.md
├── SUMMARY
├── src/
│   └── main/
│       ├── AndroidManifest.xml
│       ├── assets/
│       ├── java/com/ysj/fxxk/haoce/HaoCeHook.java
│       └── res/values/
└── stubs/
    └── de/robv/android/xposed/
```

## 环境要求

- Windows PowerShell
- JDK，需包含 `javac`、`jar`、`keytool`
- Android SDK，需包含：
  - `aapt2`
  - `d8`
  - `zipalign`
  - `apksigner`
- 已 Root 的 Android 测试机
- 已安装并启用 LSPosed

`build.ps1` 会按以下顺序查找 Android SDK：

1. `ANDROID_HOME`
2. `ANDROID_SDK_ROOT`
3. `%LOCALAPPDATA%\Android\Sdk`

## 构建

```powershell
.\build.ps1
```

构建产物：

```text
build/FxxkHaoce.apk
```

构建脚本会自动完成 Java 编译、资源打包、生成 `classes.dex`、zipalign、APK 签名和签名验证。

## 安装

通过 ADB 安装：

```powershell
adb install -r .\build\FxxkHaoce.apk
```

或者从 GitHub Releases 下载最新版 APK 后在手机上安装。

安装后：

1. 打开 LSPosed。
2. 启用 `FxxkHaoce` 模块。
3. 作用域选择 `好策` / `app.haoce.com`。
4. 强行停止好策 App。
5. 重新打开好策 App。

如果 Hook 成功，启动时会看到：

```text
HaoCe hook 已生效
```

## 预期效果

启用模块后，目标 App 应表现为：

- 不再要求开启无障碍服务即可进入。
- 不再通过固定前台限制切屏或小窗。
- 小窗/悬浮窗环境可正常使用。
- 截屏请求不会生成可上传的图片文件。
- 录屏不会真正启动。
- 用户手动截图产生的媒体库变化不会上报给 App 截图监听器。
- 目标 App 不再阻止用户截图。

## Release

当前版本对应的 Release Tag：

```text
1-1.2.1
```

Release 附件：

```text
FxxkHaoce.apk
```

## 说明

本模块只在 LSPosed 作用域内作用于目标 App 进程，不修改目标 APK、不修改系统框架文件，也不会影响作用域之外的系统截图行为。

## 录屏：单应用捕获

新版好策（UTS 证据录制模块 `hcExamEvidenceRecorder`）在 Android 14+ 通过
`MediaProjectionConfig.createConfigForDefaultDisplay()` 申请**整屏**录制，授权对话框
因此没有“选择一个应用”选项。本模块把录屏请求改写为
`MediaProjectionConfig.createConfigForUserChoice()`，使授权框呈现全部可选项（含
“选择一个应用”），同时清除好策窗口的 `FLAG_SECURE`，并把录屏回调/状态读取
伪装成 App 期望的原生成功表现。

- 需要 Android 14（API 34）+ 且目标 App `targetSdkVersion >= 34` 才支持单应用捕获；
  低版本系统无此 API，模块保持原行为。
- **LSPosed 作用域必须同时勾选「系统界面 / com.android.systemui」**：Android 14
  单应用捕获要求被录制 App 在 manifest 声明 `PROPERTY_SUPPORTS_SINGLE_APP_CAPTURE`，
  好策未声明，SystemUI 会把该应用标记为“应用不支持”。模块在 SystemUI 进程
  hook `PackageManager.getProperty` 为目标包伪造该 property。
- 同时清除好策窗口的 `FLAG_SECURE`，否则 secure 窗口同样会被判定为不支持单应用录制。
- 调试日志：目标进程过滤 `[FxxkHaoce][Recorder]`，SystemUI 进程过滤
  `[FxxkHaoce][SysUI]`；确认 `createConfigForUserChoice ok` 与
  `swapped config -> createConfigForUserChoice`。重启 SystemUI 或手机后生效。

目标 App 后续更新后，相关检测逻辑可能变化，模块效果可能失效。
