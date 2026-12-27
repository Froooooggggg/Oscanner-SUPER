# Oscanner PC 识别

使用 Windows、Node.js 24、JDK 17（设置 JAVA_HOME）和支持 Vulkan 的显卡。将 llama.cpp b13721 的 Windows Vulkan x64 发布包解压至仓库内 private/pc/runtime，确保该目录直接包含 llama-server.exe 和依赖库。发布包 SHA-256 为 3f70ff3e095674ff18579206c09eaf1a19f662b59fdea535fca6d7a589bdc2f5。

将 PaddleOCR-VL-1.8-GGUF.gguf 和 PaddleOCR-VL-1.8-GGUF-mmproj.gguf 放在仓库上一级目录。启动时核验两份权重。推理服务仅监听 127.0.0.1:17863，默认使用 Vulkan0。需要指定设备时可先单独执行 .\paddle.ps1 -Device Vulkan1，然后执行启动脚本。

从仓库根目录用 Python 3.12 创建 private/layout-env 虚拟环境，使用该环境的 python -m pip install -r pc/requirements.txt 安装定位依赖。服务按页启动定位进程，图片通过标准输入传递，不写入磁盘。

1. 在 pc 目录执行 .\start.ps1，可通过 -Address 参数指定电脑的局域网 IPv4。启动脚本会在后台运行服务。重启电脑后需重新启动。
2. 电脑打开 http://127.0.0.1:17861，确认 PaddleOCR-VL-1.8 就绪。
3. 在可信环境下复制配对码，粘贴至手机的文字识别 → 模型 → 局域网 PC，点击连接电脑。配对码相当于密码，请勿公开。更换电脑 IP 后重新配对。
4. 确认地址和模型后点发送本页到电脑。手机先按编辑结果渲染并缩放到长边最多 2200 像素。电脑用 PP-OCRv5 比较四个方向并定位文字行，再用 PaddleOCR-VL 识别同方向的正文。题号缺失或模糊时尝试按题干匹配。请校对后再替换，生成式模型可能漏字、补字。位置可能与正文有差异。定位进程异常时任务报错。若定位结果为空则仅返回纯文字。面板显示最近一次定位、正文耗时和题号匹配情况。
5. 在启动时使用的目录执行 .\stop.ps1 停止服务。

局域网接口仅监听指定 IPv4 的 TCP 17862，使用 TLS 证书指纹与随机凭证。仅在可信局域网使用。管理页仅监听电脑回环地址。证书、凭证和服务日志保存在 Git 忽略的 private/pc 下。不要将该目录分享给他人。服务不写入扫描图片或 OCR 正文。手机保留原件和待确认结果。
