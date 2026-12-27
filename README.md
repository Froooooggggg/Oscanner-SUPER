# OscannerSUPER

![戴像素墨镜的纸页雪人](docs/logo.svg)

**1.0.0 · Android 扫描与试卷整理工具**

拍摄书页、试卷或普通文档，先保存扫描件，再按需裁题、重建或导出。基于 [Dragjon/Oscanner](https://github.com/Dragjon/Oscanner) 开发。

## 使用流程

1. **扫描**　文档模式校正纸张透视。书籍模式支持跨页拆分、书脊补偿和手动修正。原图保留，方便重新裁剪。
2. **整理**　在图集处理中拖动排序，选择页面后可保存图片、分组合成长图或导出 PDF。自动选题支持双栏和跨页续题，保存前可调整选框。
3. **重建**　在设置中导入兼容的本机模型，或配对局域网电脑。涂抹忽略区域后启动 AI 重建，结果另存为「重建-原名」。模型任务串行执行。
4. **编辑**　在重建图集点击「保存 Word」。重建尝试保留原始分栏、配图和表格。表格以图片保留，常见公式可转为 Word 公式。请对照原件复核题号、公式、分栏及图文对应关系。

本机模式可在所需模型就绪后离线使用。选择电脑模式会将待处理页面发送给配对的电脑，请仅连接可信设备。仓库不包含个人扫描件、配对凭据或可选的 GGUF 模型包。

## 构建

使用 Android Studio 或 JDK 17 和 Android SDK 36。在项目根目录运行以下命令，Windows 用户可使用 gradlew.bat。

~~~sh
./gradlew assembleDebug
./gradlew testDebugUnitTest
~~~

安装包位于 app/build/outputs/apk/debug/。调试版仅用于开发和测试。正式分发请使用自己的签名密钥。

如需本机 PaddleOCR-VL 推理，请先设置 ANDROID_HOME，安装 NDK 29.0.14206865 和 CMake 3.22.1，在 Windows PowerShell 中运行 [tools/build-vl.ps1](tools/build-vl.ps1)，再构建应用。另需准备匹配的语言模型和视觉投影器。电脑端参考 [服务部署](pc/README.md) 和 [文档重建](pc/REBUILD.md)。

## 开发与许可

- 项目维护与测试　[Froooooggggg](https://github.com/Froooooggggg)
- AI 开发协作　ChatGPT
- 上游项目　Dragjon/Oscanner 及其贡献者

本项目沿用 [GNU GPL 第 3 版](LICENSE)。保留上游作者署名和许可声明。第三方库、字体及模型请参阅 [第三方声明](licenses/THIRD_PARTY.md) 和各自的许可证。
