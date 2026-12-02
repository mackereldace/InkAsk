# InkAsk for Android

InkAsk 是一款面向 Android 平板的 PDF 阅读和问答应用。可以选取 PDF 或已有回答中的文字来创建问题、继续追问，并在设备上保存便签和附件。

阅读器由 Kotlin 和 Jetpack Compose 实现。构建时将 Web 端的阅读上下文、引用和 Markdown 导出逻辑打包到本地 JavaScript 运行时。共享代码快照取自 InkAsk-web 本地工作树，基准提交为 `45789abe4ef2ac1ef79fbc00348e7822974bcfe8`。

[下载 Android 公开版](https://github.com/mackereldace/InkAsk/releases/latest)。每个 Android 版本有独立标签和已签名的 APK。

## 构建与测试

需要 Node.js 22.12、24 或 26 及以上版本、JDK 17 或更高版本和 Android SDK 36。命令行构建时将 `ANDROID_HOME` 指向 SDK。

```sh
npm ci
npm test
./android/gradlew -p android testDebugUnitTest assembleDebug
```

调试包位于 `android/app/build/outputs/apk/debug/app-debug.apk`，支持 Android 12 及以上。已安装版本需要使用相同的签名才能原位更新。

长按并拖动选取文字。单指滑动翻阅，双指缩放，双击 PDF 可在适应窗口和放大之间切换。点击回答中的独立公式可放大查看和复制 LaTeX。

## 发版

提交版本源码并推送 `main` 后，用 Markdown 写好本版本的中文更新内容，再在本仓运行 `npm run release:android -- --notes-file <中文说明文件路径>`。命令会运行测试、构建并签名 APK，检查版本和分屏归属，创建对应标签与 Release，并下载资产核对 SHA-256。签名密钥保存在本机，现有安装沿用已登记的签名。

## 待回访

- OCR：扫描版 PDF 可能已经带有错误较多的文字层，当前会隐藏手动 OCR 入口。回访如何让用户按页重新识别、保留原文字层。复现页为《泛函分析讲义（第二版）上》的 PDF 第 151 页。
