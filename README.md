# Osmecho

把喜欢的视频变成听得懂的英语课。Osmecho 是一款**免费开源的 Android 离线英语习得 App**，结合克拉申的「可理解性输入」和史蒂夫·考夫曼的「海量精听」理念，陪你先看懂生词，再反复听熟原声。

**核心亮点**

- **用喜欢的内容学**：导入网络或本地视频，没字幕也能生成英文字幕。
- **先扫清生词**：按考纲筛词，点词看中英解释，锁屏也能听词。
- **随时离线精听**：单句循环、调速、盲听，通勤路上没网也能学。

## 📱 普通用户安装指南（只需 2 步，无需懂代码）

### 第 1 步：直接下载最新版 APK

**[⬇️ 手机点这里下载 最新版 Osmecho（APK）](https://github.com/boolzzz/osmecho/releases/download/latest/Osmecho-latest.apk)** · [打不开？去 Releases 发布页下载](https://github.com/boolzzz/osmecho/releases/latest)

在电脑上看？用安卓手机扫码，直接下载安装包：

![扫码下载 最新版 Osmecho 安卓安装包](https://api.qrserver.com/v1/create-qr-code/?size=200x200&data=https://github.com/boolzzz/osmecho/releases/download/latest/Osmecho-latest.apk)

### 第 2 步：安装到 Android 手机

下载完成后，点开 `Osmecho-latest.apk`，按提示允许当前浏览器或文件管理器「安装未知来源应用」，返回点**「安装」**，装好后点**「打开」**。

> **国产手机（vivo / 华为 / 小米等）常见拦截，试试这 10 秒操作：** 如果提示「未备案」「缺乏开发者证书」或「安全检测拦截」，先确认安装包来自上方项目发布页。开启**飞行模式并断开 Wi-Fi**，打开手机自带的**「文件管理 → 下载」**，点 APK 安装，装完关闭飞行模式即可。若明确提示病毒或恶意软件，请停止安装。

**以后更新不用卸载。** 上方链接和二维码始终指向最新版 `Osmecho-latest.apk`。重新下载并覆盖安装即可，视频和词库都会保留。若提示签名冲突，请勿卸载，避免丢失本地数据。

## 🚀 首次打开 3 分钟上手配置（0 元免费可用）

**为什么要自己填 API Key（密钥）？** Osmecho 完全免费，不设收费中转服务器，学习记录和密钥保存在手机本地；使用 AI 时，手机用你的密钥把需要处理的文字或音频直接发给相应服务商，在免费额度内不用付费。

**推荐免费组合：Gemini 查词翻译 + Groq 生成字幕。** 已有英文字幕？先配 Gemini 就能开始。连接时尽量避开香港节点，服务可用性和免费额度以各家账号页面为准。

1. **词解与翻译｜Gemini**：打开 [Google AI Studio](https://aistudio.google.com/apikey)，登录并创建免费 API Key，复制到 **「设置 → AI 服务 → Gemini」**。优先试 `gemini-3.5-flash-lite`，也可选 `gemini-3.6-flash`，点**「保存并启用」**。也支持 OpenAI（GPT）、Grok 和国内可直连的 DeepSeek，费用以各家为准。
2. **无字幕语音转文字｜强烈推荐 Groq Whisper**：打开 [Groq 控制台](https://console.groq.com/keys)，登录并创建免费 API Key。在 **「设置 → AI 服务 → 音频转写」** 中选择 **「Groq Whisper」**，粘贴密钥，点**「保存转写密钥」**。网络顺畅时，10 分钟视频转写可快至约 15 秒，实际时间取决于上传速度和服务负载。

### 日常学习，跟着这 4 步走

1. **选视频**：在 B站、YouTube 或 X 点「分享 → Osmecho」，也可以导入手机里的视频。
2. **预习词表**：按考纲筛选、过滤基础词，再一键下载离线学习包。
3. **刷词听词**：用卡片过一遍生词，放下手机后锁屏连续听词。
4. **离线精听**：点字幕里的词查解释，长按句子循环播放，拖动倍速滑条调速，听熟后关掉字幕盲听。

**不用一直开梯子。** 下载好的视频、字幕、已查过的词解和已缓存的朗读音频都存在手机里，出门断网照常学。下载新内容、生成字幕或查询未缓存的 AI 词解时需要联网。

---

<details><summary>👨‍💻 开发者指南：自行编译、签名与词库构建（普通用户无需查看）</summary>

### 自行编译与发布

1. Fork 本仓库，在自己的仓库启用 GitHub Actions。工作流见 [build-apk.yml](.github/workflows/build-apk.yml)，使用 JDK 17 和 Gradle 8.10.2。
2. 创建并备份正式签名 Keystore。在仓库「Settings → Secrets and variables → Actions」中添加以下 Repository secrets：

   | Secret | 内容 |
   | --- | --- |
   | `OSMECHO_KEYSTORE_BASE64` | Keystore 文件的 Base64 编码 |
   | `OSMECHO_STORE_PASSWORD` | Keystore 密码 |
   | `OSMECHO_KEY_ALIAS` | 签名密钥别名 |
   | `OSMECHO_KEY_PASSWORD` | 签名密钥密码 |

3. 可在 Variables 中设置 `OSMECHO_CERT_SHA256` 固定签名证书指纹。推送到 `main` 或手动运行工作流，Actions 会执行检查、构建并验证签名，随后发布到 Fork 仓库的 Releases。

本地构建时，配置好 Android SDK，将 `OSMECHO_KEYSTORE_PATH` 指向 Keystore 文件，并设置上述两个密码和密钥别名环境变量，运行 `gradle assembleRelease`。不要把密钥或密码提交到仓库。

后续版本必须沿用同一签名才能覆盖安装。若旧版签名不同，先导出词单并另行备份媒体；卸载会清除应用本地数据。

### Room 迁移测试与离线词库构建

在仓库根目录依次运行 Room v1 迁移和 DAO SQL 检查、词库生成测试、考纲索引构建：

```bash
python tools/check_room_migration.py -v
python tools/test_generate_vocab_tags.py -v
python tools/generate_vocab_tags.py
```

应用随包提供基础考纲索引。构建脚本从 [ECDICT](https://github.com/skywind3000/ECDICT) 和 [Qwerty Learner TEM8](https://github.com/RealKai42/qwerty-learner) 更新索引；CI 在打包前自动执行，下载失败时保留原索引。

</details>
