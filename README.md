# Osmecho

基于 **克拉申（Stephen Krashen）可理解性输入** 与 **史蒂夫·考夫曼（Steve Kaufmann）海量沉浸精听** 理念打造的 Android 离线优先英语习得 App。

> **Osm + Echo**：让声音在耳边反复回响（Echo），让英语自然渗透（Osmosis）进大脑。

## 核心功能

1. **纯手机端导入 B站 / X / YouTube / 本地音视频**
   - 内置 `yt-dlp` + `ffmpeg`（支持 App 内一键更新内核防改版）
   - 支持粘贴链接，或在 B站 / X / YouTube 直接点 **「分享 → Osmecho」**
   - 可选保存 **轻量视频（≤720p）** 或 **纯音频（极省空间）**
   - 无英文字幕时自动调用 **Gemini 原生音频转写 / OpenAI Whisper / Groq Whisper** 生成带时间轴字幕
2. **LingQ 式学前扫词 & 自定义分组词单**
   - 自动词形还原、过滤停用词、按视频出现频次排序
   - 全局维护 `生词 / 学习中 / 已掌握` 状态，新视频自动计算可理解度进度并过滤已掌握词
   - 支持勾选词批量加入自定义分组，采用轻量化刷词卡片（无繁琐间隔重复）
3. **Vocabulary.com 风格英英深度词解 + 真人感离线朗读**
   - 支持 **Gemini / OpenAI (GPT) / xAI (Grok) / DeepSeek / 自定义 OpenAI 兼容接口**
   - 生成的英英详解 + 中文释义永久缓存在手机本地，支持一键跳转 **Vocabulary.com 原站**
   - 接入 **Edge-TTS** 微软神经语音，单词发音与**整段英英解释**均可听并自动本地离线缓存
4. **100% 离线精听播放器**
   - 基于 Media3 ExoPlayer，支持**锁屏后台续播与通知栏控制**
   - 盲听 / 仅英文 / 中英双语字幕自由切换
   - 字幕内 LingQ 彩色高亮，**点任意词即刻弹窗查词、听发音、一键加入分组**
   - 支持点句跳转、**单句循环 / A-B 区间复读**、0.75x ~ 1.5x 倍速

## 手机安装方法

离线考纲索引随包提供基础版。运行 `python tools/generate_vocab_tags.py` 可从 [ECDICT](https://github.com/skywind3000/ECDICT) 和 [Qwerty Learner TEM8](https://github.com/RealKai42/qwerty-learner) 更新；CI 在打包前自动执行，下载失败保留原索引。

先在 GitHub Actions Secrets 配置固定正式密钥的 OSMECHO_KEYSTORE_BASE64、OSMECHO_STORE_PASSWORD、OSMECHO_KEY_ALIAS、OSMECHO_KEY_PASSWORD。可在仓库变量 OSMECHO_CERT_SHA256 固定证书指纹。旧版若使用不同证书，需先导出词单备份，卸载会移除本地媒体和数据。配置完成并推送到 main 后，GitHub Actions 会自动在云端免费编译安装包并发布到本仓库的 **Releases** 页面，直接下载 `Osmecho-v1.1.1.apk` 或在 Actions 构建摘要中扫码即可安装。
