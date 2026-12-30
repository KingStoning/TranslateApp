# 划词翻译 - FloatTranslate

一款现代化的 Android 划词翻译应用，**选中文字 → 点击悬浮球 → 秒出翻译结果**。基于百度翻译 API，使用 Jetpack Compose 构建。

![Android](https://img.shields.io/badge/Android-7.0%2B-3DDC84?logo=android)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1.0-7F52FF?logo=kotlin)
![Compose](https://img.shields.io/badge/Compose-BOM%202024.12-4285F4?logo=jetpackcompose)
![API](https://img.shields.io/badge/API-百度翻译-blue)
![License](https://img.shields.io/badge/License-Apache%202.0-green)

---

## ✨ 功能特色

- 🎯 **悬浮球翻译** — 屏幕上的蓝色悬浮球，点击即可翻译剪贴板内容
- 📋 **划词翻译** — 在任意应用中选中文本，通过系统菜单的"翻译"选项直接翻译
- 📖 **单词模式（离线词库）** — 选中英文单词 / 短语时，从内置离线词库秒出：音标、考试标签（中考/高考/四六级/考研/托福/雅思/GRE）、各词性的全部释义（熟词生义一目了然）、词形变化、英英释义；变形词（booked、tomatoes）会提示原形。不耗百度额度，没网也能查
- 🔊 **朗读** — 原文、译文一键朗读，单词可分别听英式 / 美式发音；手机没有英文语音包时自动改用有道真人发音（需联网）
- 🕘 **翻译历史** — 所有入口的翻译自动保存，支持搜索、展开释义、朗读、复制、删除，重复查询会累计次数
- ✨ **选中英文自动翻译** — 开启无障碍服务后，选中英文即自动弹出翻译，无需复制
- 🧩 **无障碍增强** — 可选开启无障碍服务，选中文本后无需复制，直接点击悬浮球翻译
- 🌐 **百度翻译 API** — 国内直连，速度快，每月 100 万字符免费额度
- 🎨 **Material Design 3** — 现代化界面，支持动态取色（Android 12+）
- 🌙 **深色模式** — 自动跟随系统深色主题
- 📱 **轻量快速** — 仅 21MB，Kotlin + Jetpack Compose 构建


## 🚀 快速开始

### 下载安装

从 [Releases 页面](https://github.com/shenzh21/TranslateApp/releases) 下载最新的 APK 安装包。

### 获取百度翻译 API 密钥

1. 访问 [百度翻译开放平台](https://fanyi-api.baidu.com/)
2. 用百度账号登录 → 开通「通用翻译 API」
3. 完成**个人实名认证** → 切换到**高级版**（每月 100 万字符免费）
4. 记录你的 **APP ID** 和 **密钥**

> **朗读**使用手机系统的「文字转语音」引擎。如果点喇叭提示缺少语音包，请到 系统设置 → 文字转语音 中下载对应语言。

### 让悬浮球一直都在（推荐设置）

1. **开启无障碍服务**：开启后悬浮球由无障碍服务显示，系统会一直保持它运行，App 被清理后也会自动恢复，且没有常驻通知。
2. **自动开启无障碍（可选，需要电脑）**：安卓不允许 App 自己打开无障碍。用电脑执行一次下面的命令后，
   App 会在开机、更新、被系统关闭后自动把无障碍开回来（卸载后需重新执行）：

   ```
   adb shell pm grant com.translate.app android.permission.WRITE_SECURE_SETTINGS
   ```
3. **关闭电池优化、允许自启动 / 后台运行**，并在最近任务里「锁定」本应用（设置页里有入口）。
4. 下拉通知栏可添加「划词翻译」快捷开关，一键显示 / 隐藏悬浮球；App 被强行停止后点它也能恢复。

### 初次使用

1. 安装 APK 后打开应用
2. 进入**设置** → 在「百度翻译 API 配置」中输入你的 APP ID 和密钥 → 点击保存
3. 开启**「显示悬浮球」**
4. 同意通知权限（用于保持悬浮球后台运行）

### 使用方式

#### 方式零：选中英文自动翻译（最省事）

在 系统设置 → 无障碍 → 划词翻译 中开启无障碍服务后：

```
① 在任意应用中选中英文 → ② 翻译卡片自动弹出
```

不用复制，也不用点悬浮球；点卡片外任意位置关闭。在输入框里选中文字、或选中的不是英文时不会弹出。
可在 设置 →「选中英文自动翻译」中关闭。

> 浏览器网页、公众号文章等不报告选中的文字：App 会在选中后的复制菜单出现约 0.8 秒时，
> 自动点「复制」取词再弹出翻译（可在设置 →「网页 / 浏览器中也自动翻译」关闭）。
> 选中位置附近是中文时不会自动复制；复制到的不是英文会立即从剪贴板清除，不占剪贴板。
> 英文默认保留在剪贴板里（可在设置中改为也清除）；部分浏览器复制后会取消选中，想扩大选区请在 0.8 秒内拖动手柄。

#### 方式一：悬浮球翻译

```
① 在任意应用中选中文字 → ② 点击「复制」
③ 点击屏幕上的蓝色悬浮球 → ④ 翻译结果弹出
```

#### 方式二：划词翻译

```
① 在任意应用中选中文字
② 在弹出的工具栏中选择「翻译」
③ 翻译结果直接显示
```

> 部分系统（如 ColorOS / OxygenOS）会把「翻译」收在工具栏的「更多 ⋮」里。

#### 方式三：分享翻译

```
① 选中文字后点「分享」，或在 App 的「更多 → 分享/发送」中
② 在分享面板里选择「翻译」
③ 翻译结果直接显示
```

#### 方式四：无障碍模式（进阶）

在系统设置 → 无障碍 → 划词翻译 中开启服务后，**无需复制**，选中文字直接点击悬浮球即可翻译。

## 🛠️ 技术栈

| 组件 | 技术 |
|------|------|
| 编程语言 | [Kotlin](https://kotlinlang.org/) 2.1.0 |
| UI 框架 | [Jetpack Compose](https://developer.android.com/jetpack/compose) + Material 3 |
| 架构 | MVVM (ViewModel + Repository) |
| 网络请求 | [Retrofit 2](https://square.github.io/retrofit/) + OkHttp 4 |
| 数据解析 | Gson |
| 异步 | Kotlin Coroutines + Flow |
| 编译 SDK | Android 35 |
| 最低支持 | Android 7.0 (API 24) |

## 📁 项目结构

```
app/src/main/java/com/translate/app/
├── App.kt                          # Application 类
├── MainActivity.kt                 # 主界面 + 权限申请
├── ProcessTextActivity.kt          # 翻译浮窗 Activity
├── SettingsActivity.kt             # 设置界面
├── data/
│   ├── CredentialManager.kt        # API 凭据管理
│   ├── api/
│   │   ├── ApiClient.kt            # Retrofit 客户端
│   │   ├── BaiduTranslateService.kt # 百度翻译 API 接口
│   │   └── SignUtil.kt             # MD5 签名工具
│   ├── model/TranslationResult.kt  # 数据模型
│   └── repository/TranslateRepository.kt  # 翻译仓库
├── service/
│   ├── FloatingBubbleService.kt    # ⭐ 悬浮球服务
│   ├── ClipboardMonitorService.kt  # 剪贴板监听服务
│   ├── TranslateAccessibilityService.kt # 无障碍服务
│   └── BootReceiver.kt             # 开机自启
└── ui/
    ├── main/
    │   ├── MainScreen.kt           # 主界面 Compose UI
    │   └── MainViewModel.kt        # 主界面 ViewModel
    ├── overlay/
    │   ├── FloatTranslationManager.kt    # 悬浮窗管理器
    │   └── FloatTranslationComposable.kt # 悬浮窗 Compose UI
    └── theme/                      # Material 3 主题
```

## 🔧 自行构建

```bash
# 克隆项目
git clone https://github.com/shenzh21/TranslateApp.git
cd TranslateApp

# 使用 Gradle 构建 Debug APK
./gradlew assembleDebug

# APK 生成在 app/build/outputs/apk/debug/app-debug.apk
```

需要安装 [Android SDK](https://developer.android.com/studio) 33+ 和 JDK 17。

## 📄 开源协议

本项目基于 [Apache License 2.0](LICENSE) 开源。

---

> **免责声明**：本应用仅调用百度翻译开放平台 API，不收集任何用户数据。翻译内容请遵守当地法律法规。

## 🙏 致谢

- 离线英汉词库来自 [ECDICT](https://github.com/skywind3000/ECDICT)（MIT License，许可证见 `app/src/main/assets/ECDICT_LICENSE.txt`）。
  词库由 `tools/build_ecdict.py` 从 ECDICT 的 `ecdict.csv` 裁剪生成（约 5.8 万单词 + 20 万短语）。
