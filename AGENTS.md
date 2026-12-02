# InkAsk Android 仓库分工与发布

本仓只发布公开版。分屏入口保留为升级提示，分屏实现和私有产物留在私有仓。

- 交付 Android 更新时同步维护 `versionName`、`versionCode` 与 npm 包版本。推送前运行 `npm run release:android -- --verify-source` 核对本次提交的归属。源码推送到本仓 `main` 后，运行 `npm run release:android -- --notes-file <中文说明文件路径>`。
- 每个 Release 用中文列出从本仓上一版本以来的新功能、改进和修复，只写该 APK 包含的变化。
- 每个版本使用 `v<versionName>` 标签和 `InkAsk-<versionName>-release.apk` 附件。标签必须指向该版本对应的源码提交。确认 GitHub 已发布、下载的 APK SHA-256 一致后再汇报完成。
- 历史补档指定对应源码提交和已签名 APK。当前版本保留为 Latest，已发布且 SHA-256 不同的文件不得被静默覆盖。
- APK、签名私钥与凭证留在 Git 跟踪范围之外。文档独立变更沿用现有版本。
