# OscannerSUPER

![戴像素墨镜的纸页雪人](docs/logo.svg)

**1.2 · Android 扫描与试卷整理工具**

拍摄书页、试卷或普通文档，先保存扫描件，再按需裁题、重建或导出。基于 [Dragjon/Oscanner](https://github.com/Dragjon/Oscanner) 开发。

## 1.2 新功能

新增高通 Hexagon NPU 推理。在骁龙 8 Elite 的一次用户实测中，以 CPU 为基准，推理速度约为原来的 **660.4%**。不同设备、模型、页面和温度下的结果会有差异。本次提供 ARM64 安装包，内含 v79 DSP 库。其他设备可继续使用 CPU。视觉模型需单独导入。

## 本机视觉推理设备

在「设置 → 开发者」切换 CPU（默认）和优先 NPU。选择从下一页开始生效，作用于本机 PaddleOCR-VL 识别和本机 AI 重建，不改变模型文件、普通 OCR、书页展平或电脑任务。实验版针对 ARM64、Hexagon v79。建议先用同一页和同一档位各跑两次，分别比较首次加载、视觉编码、预填充、解码用时，并核对公式与表格。

日志中 requested 表示选择，HTP0 scheduled_matmul 的 vision 和 language 分别是图像编码、语言预填充阶段分配至 HTP 的矩阵乘法次数，不是硬件利用率。backend=Hexagon 表示该次请求成功返回，部分算子仍可能使用 CPU。缺库、设备初始化失败或没有检测到 HTP 矩阵计算时记录 fallback_cpu 并尝试 CPU。驱动崩溃或超时可能中止当前页，此时可关闭开关重试。

## 本机重建的直接分区模式

本机视觉识别按实际上下文（最多 8192 个 token）扣除图片、提示词和一个预留位置计算输出预算，正常结束即停止。日志记录 inputTokens 和 outputBudget。连续 512 个 token 精确循环（周期不超过 64，每 64 个 token 检查一次）判为重复输出。若重建日志中出现 output_limit 或 repeated_output 并触发 retry_regions，可在图集处理中仅勾选超限页，在本机 AI 重建确认框开启「直接分区」。本次任务跳过整页推理，直接使用原有的两块识别流程。该选项默认关闭，提交后重置。普通页可能反而更慢，需要核对分界处、分栏顺序和公式。

## 查看运行日志

在设置底部打开「开发者 → 日志抓取」。最近活动的 10 个后台识别、修复或重建任务会自动保存在本机。点击记录查看时间线，运行中约每 2.5 秒刷新。分享按钮只导出当前任务的文本快照。

- 一次批量任务共用一条记录，按 page 区分页面。queued 到 worker 包含系统排队，waiting_model_queue 到 extract_layout 包含应用内模型等待。
- 本机 VL 记录实际档位、CPU 库、线程配置、输入尺寸、权重加载或复用、视觉编码、预填充、解码速度和输出上限后的重试。processCpuMs 是本次调用中推理进程的累计 CPU 时间，多线程时可超过经过时间。
- hotThreads 按相邻采样间的 CPU 时间增量选出最活跃的线程，显示最近所在核心、增量时钟滴答及采样时频率与最高频率（MHz）。多个线程可显示相同核心。? 表示无数据。采样不能证明线程一直在某核运行。thermal 是 Android 热状态等级，powerSave 表示系统省电模式。

## 本机 AI 修复

在「图集处理」中选择页面，点击「AI 修复」。不选择时处理全部。内置 PaddlePaddle UVDoc 进行几何展平，无需下载 OCR 模型或连接电脑。结果另存到「修复-原名」，可切换处理前后的图片。不会补写被遮挡的文字。

自动拆分的书籍双页同时选中时，按同一原片和书脊位置分析两侧，再分别评估是否展平。两种强度都检查直线弯曲是否改善，依据不足时保留几何形状。裁边会另行判断，可能保留部分背景。单独选页和手动裁剪按原图选区处理。涉及遮挡和清除的页面使用已处理图。AI 重建可关闭原图修复，涂抹页直接沿用遮挡图。对比功能不适用于涂抹页。

## 使用流程

1. **扫描**　文档模式校正纸张透视。书籍模式支持跨页拆分、书脊补偿和手动修正。原图保留，方便重新裁剪。
2. **整理**　在图集处理中拖动排序，选择页面后可保存图片、分组合成长图或导出 PDF。自动选题支持双栏和跨页续题，保存前可调整选框。
3. **重建**　在设置中导入兼容的本机模型，或配对局域网电脑。涂抹忽略区域后启动 AI 重建，结果另存为「重建-原名」。模型任务串行执行。
4. **编辑**　在重建图集点击「保存 Word」。重建尝试保留原始分栏、配图和表格。表格以图片保留，常见公式可转为 Word 公式。请对照原件复核题号、公式、分栏及图文对应关系。

本机模式可在所需模型就绪后离线使用。选择电脑模式会将待处理页面发送给配对的电脑，请仅连接可信设备。仓库不包含个人扫描件、配对凭据或可选的 GGUF 模型包。

网络传输、遮挡、备份和配对撤销见[隐私说明](PRIVACY.md)。正式包沿用上游的应用 ID，签名不同可能无法覆盖安装。请保留已有应用并先导出重要文件。调试版使用独立 ID，不会自动继承正式版数据。

## 构建

使用 Android Studio 或 JDK 17 和 Android SDK 36。在项目根目录运行以下命令，Windows 用户可使用 gradlew.bat。电脑端测试需要 Node.js 24、Chrome 和 [重建部署说明](pc/REBUILD.md)中的 playwright-core。仅运行测试时可跳过模型下载。

~~~sh
./gradlew assembleDebug
./gradlew testDebugUnitTest lintDebug :app:lintVitalRelease
python tools/check-page-safety.py
npm install --prefix private/rebuild --no-audit --no-fund --ignore-scripts --save-exact playwright-core@1.56.1
node --test pc/*.test.mjs
~~~

安装包位于 app/build/outputs/apk/debug/。调试版仅用于开发和测试。正式分发请使用自己的签名密钥。

如需本机 PaddleOCR-VL 推理，请先设置 ANDROID_HOME，安装 NDK 29.0.14206865 和 CMake 3.22.1，在 Windows PowerShell 中运行 [tools/build-vl.ps1](tools/build-vl.ps1)，再构建应用。另需准备匹配的语言模型和视觉投影器。

可选 NPU 构建使用同一份 llama.cpp 源码及其 [Snapdragon 工具链](https://github.com/ggml-org/llama.cpp/tree/b65472f408350f8c84be13c597ea9ef07df9ea6e/docs/backend/snapdragon)。在 Windows 准备 Hexagon SDK 6.7.0.0、Tools 21.0.04、Python 3、CMake 3.31 和 Ninja，设置 HEXAGON_SDK_ROOT 和 HEXAGON_TOOLS_ROOT，将可执行文件所在目录加入 PATH。运行 tools/build-vl.ps1 -Hexagon，然后构建 APK。脚本额外生成独立的 ARM64 宿主库 libscanner_vl_htp.so 和 DSP 库 libggml-htp-v79.so。CPU 构建请使用干净的构建目录，避免复用旧的可选库。电脑端参考 [服务部署](pc/README.md) 和 [文档重建](pc/REBUILD.md)。

## 开发与许可

- 项目维护与测试　[Froooooggggg](https://github.com/Froooooggggg)
- AI 开发协作　ChatGPT
- 上游项目　Dragjon/Oscanner 及其贡献者

本项目沿用 [GNU GPL 第 3 版](LICENSE)。保留上游作者署名和许可声明。第三方库、字体及模型请参阅 [第三方声明](licenses/THIRD_PARTY.md) 和各自的许可证。

## 1.2 发布与对应源码

[下载 1.2](https://github.com/Froooooggggg/Oscanner-SUPER/releases/tag/v1.2) 提供 Android ARM64 正式签名包、含 llama.cpp 构建输入的源码包及 SHA256SUMS.txt。正式版可覆盖安装 1.0.0，与调试版数据独立。保留调试版直到文档备份完成。源码包解压后按上面的 NPU 构建说明生成原生库，运行 `gradlew.bat :app:assembleRelease`，使用自己的密钥签名。

## 1.0.0 发布与对应源码

以下记录只适用于旧版。请使用发布页的 source-r2 附件、许可补充和 SHA256SUMS。旧版安装包未包含开发版的遮挡保护修复，请勿依赖旧版遮挡处理敏感文件。

见 [Release](https://github.com/Froooooggggg/Oscanner-SUPER/releases/tag/v1.0.0)、[修改及版权声明](NOTICE.md) 和 [上游 0.9.3](https://github.com/Dragjon/Oscanner/tree/1f21a7144d7a749020c7d5446f526c1b8e24dc1c)。本版保留上游项目的许可证及声明，按 GPL v3 分发，不提供担保。

安卓正式版使用上述原生构建脚本，执行 gradlew.bat :app:assembleRelease -x lintVitalRelease 后用 Android SDK apksigner 和自己的密钥签名。源码包附带脚本所需的 llama.cpp 源码压缩包，解压源码包到项目根目录后可直接使用对应缓存。安装自签名版本时请先备份已有数据。

Windows 服务端使用 pc/desktop/package.ps1 -PublicBundle -Destination 新目录。除 pc 文档中的依赖外，脚本从 private/python/cpython-3.12-windows-x86_64-none 复制独立 CPython 3.12，从 private/layout-env 复制 requirements.txt 所列库，从 private/rebuild 复制 playwright-core 及版面配置。另需 .NET Framework 4、Node.js 24 和 Windows 版 Python。使用发布包请先解压，在已安装 Chrome、JDK 17 和 Vulkan 驱动的电脑上运行 Setup.cmd。完整模型不会被提交到 Git。

## 开发版发布前检查

从已提交的源码树导出，保留构建脚本固定摘要的 llama.cpp 源码包。Windows 端按照 pc/requirements.txt 的版本准备独立环境。运行下列示例时，先将参数换成当前构建的实际文件。检查脚本需要 Python 3.12。

~~~sh
git archive --format=zip --output=private/source.zip HEAD
python tools/verify-release.py private/source.zip
~~~

运行第二条命令前，用 ZIP 工具向源码包添加 tools/build-vl.ps1 使用的 .gradle/vl/对应修订号/llama.tar.gz，保持相对路径。也可给检查脚本传入 Android APK 和 Windows ZIP。检查覆盖文件名、许可文本、部分原生路径、脚本与源码输入。还需单独核对签名、对应版本的完整源码来源、分发条件、隐私说明和设备运行效果。
