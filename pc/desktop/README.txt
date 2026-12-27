OscannerSUPER 1.0.0 / Windows x64
安装 Chrome、JDK 17 或更高版本，设置 JAVA_HOME，使用支持 Vulkan 的显卡。
解压到可写目录。首次运行 Setup.cmd 下载并校验三个模型，之后可直接运行 Oscanner.exe。
可复用已有两个 GGUF 文件（与 Oscanner.exe 同目录）和 app/private/rebuild/layout.onnx。
模型从 Hugging Face 获取，地址、版本及 SHA-256 见 Setup.ps1。
浏览器打开 http://127.0.0.1:17861 ，只与可信手机分享配对码。
开源声明见 NOTICE.md、LICENSE 与 licenses。源码和构建说明见发布页。
