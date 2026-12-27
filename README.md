# OscannerSUPER

![戴像素墨镜的纸页雪人](docs/logo.svg)

**1.1.0 · Android 扫描与试卷整理工具**

拍摄书页、试卷或普通文档，先保存扫描件，再按需裁题、重建或导出。基于 [Dragjon/Oscanner](https://github.com/Dragjon/Oscanner) 开发。

## 本机 AI 修复

在「图集处理」中选择页面，点击「AI 修复」。不选择时处理全部。内置 PaddlePaddle UVDoc 进行几何展平，无需下载 OCR 模型或连接电脑。结果另存到「修复-原名」，可切换处理前后的图片。不会补写被遮挡的文字。

自动拆分的书籍双页同时选中时，先修复整张原始照片，再检测书脊并分割。单独选页和手动裁剪按原图选区处理。涉及遮挡和清除的页面使用已处理图。AI 重建可关闭原图修复，涂抹页直接沿用遮挡图。对比功能不适用于涂抹页。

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

## 1.0.0 发布与对应源码

见 [Release](https://github.com/Froooooggggg/Oscanner-SUPER/releases/tag/v1.0.0)、[修改及版权声明](NOTICE.md) 和 [上游 0.9.3](https://github.com/Dragjon/Oscanner/tree/1f21a7144d7a749020c7d5446f526c1b8e24dc1c)。本版保留上游项目的许可证及声明，按 GPL v3 分发，不提供担保。

安卓正式版使用上述原生构建脚本，执行 gradlew.bat :app:assembleRelease -x lintVitalRelease 后用 Android SDK apksigner 和自己的密钥签名。源码包附带脚本所需的 llama.cpp 源码压缩包，解压源码包到项目根目录后可直接使用对应缓存。安装自签名版本时请先备份已有数据。

Windows 服务端使用 pc/desktop/package.ps1 -PublicBundle -Destination 新目录。除 pc 文档中的依赖外，脚本从 private/python/cpython-3.12-windows-x86_64-none 复制独立 CPython 3.12，从 private/layout-env 复制 requirements.txt 所列库，从 private/rebuild 复制 playwright-core 及版面配置。另需 .NET Framework 4、Node.js 24 和 Windows 版 Python。使用发布包请先解压，在已安装 Chrome、JDK 17 和 Vulkan 驱动的电脑上运行 Setup.cmd。完整模型不会被提交到 Git。
