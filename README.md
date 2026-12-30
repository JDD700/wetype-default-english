# 微信输入法默认英文（LSPosed 模块）

一个用于让 **微信输入法（`com.tencent.wetype`）** 默认以 **英文键盘（`EnglishQwerty`）** 启动的 LSPosed 模块，同时保留并修复：
- 数字 / 电话等输入框自动弹出数字键盘（`Number` / `PureNumber`）
- 点击键盘上的 **中/英** 按键正常切换回中文输入
- 英文键盘下光标紧邻标点出现 `✨ 文字整理` 时，长按空格键仍可正常触发语音输入

## 支持版本
已在 **微信输入法 `4.0.2`（`versionCode 60201`）** 上测试通过（Android 16/17，Samsung Galaxy Z Fold 8）。

> **注意：** 微信输入法经过了 R8/ProGuard 混淆（`model.N`、`M0`、`O2`、`S2`、`s0`、`model.W`、`keyboard.t`、`selfdraw.o.G1`、`voice.k.R3`）。后续微信输入法更新后这些混淆名可能会变化，届时需更新 `MainHook.kt` 中的对应常量。

## 实现原理
- **适配 Tinker 热更新 ClassLoader：** 微信输入法会在 `Application.attachBaseContext()` 阶段通过腾讯 Tinker 加载 `tinker_classN.apk` 并切换为 `DelegateLastClassLoader`。本模块通过 Hook `Application.attach(Context)` 和 `Application.onCreate()`，确保 Hook 注入到生效中的 `DelegateLastClassLoader`（若未启用 Tinker 补丁也会同时 Hook 初始 `PathClassLoader`）。
- **拦截初始键盘选择（`N.M0(Integer)`）：** 将默认返回的中文主键盘 ID（`1..8`）替换为 `EnglishQwerty`（`100`），数字键盘（`101`/`105`）保持不变。
- **拦截收起键盘后的状态重置（`N.O2(boolean, W)`）：** 仅当来源为 `W.OnWindowHidden`（收起键盘后自动重置）时重定向为 `EnglishQwerty`；当来源为 `W.Other`（例如用户手动点击 **中/英** 键）时不做拦截，保证手动切回中文正常生效。
- **解除英文键盘联想状态对长按空格语音的限制（`o.G1`、`k.R3`、`N.s0`）：** 英文键盘下光标紧邻标点符号时，候选栏显示 `✨ 文字整理` 并将键盘状态置为 `2`（`R2_ASSOCIATE`），导致 `selfdraw.o.G1(...)` 与 `voice.k.R3(t)` 因 `N.s0() != 2` 检查而阻止长按空格发起语音。本模块仅在 `EnglishQwerty` 下进入 `o.G1`（`ACTION_DOWN` 空格键）与 `k.R3` 的线程局部窗口内将状态 `2` 临时映射为 `0`，不影响 `✨ 文字整理` 展示与中文键盘行为。

## 编译方法

### GitHub Actions
在仓库的 **Actions** 页面运行 **Build LSPosed Module APK** 工作流，即可直接下载编译好的 APK。

### 本地命令行（需 JDK 17 + Android SDK + Gradle 8.10.2）
```bash
gradle assembleDebug
```
输出路径：`app/build/outputs/apk/debug/app-debug.apk`

## 安装与启用
1. 在已 Root 的设备上安装编译好的 APK。
2. 打开 **LSPosed 管理器 → 模块 → WeType Default English**。
3. 启用模块，并在作用域（Scope）中勾选 **微信输入法（`com.tencent.wetype`）**。
4. 强行停止 **微信输入法** 并重新将其设为当前输入法（或直接重启手机）。
5. 可在 **LSPosed 管理器 → 日志** 中搜索 `[WeTypeDefaultEnglish]` 确认已在 `DelegateLastClassLoader` 上成功 Hook。

## 开源协议
MIT

---

# WeType Default English (LSPosed Module)

An LSPosed module that makes **微信输入法 / WeType (`com.tencent.wetype`)** default to **English (`EnglishQwerty`)** instead of Chinese, while keeping:
- Numeric / phone input fields on the number pad (`Number` / `PureNumber`)
- Manual **中/英** switching intact whenever you want to type Chinese
- Long-press spacebar voice input working on `EnglishQwerty` even when `✨ 文字整理` appears next to punctuation

## Supported WeType Version
Tested and verified on **WeType `4.0.2` (`versionCode 60201`)** on Android 16/17 (Samsung Galaxy Z Fold 8).

> **Note:** WeType uses R8/ProGuard obfuscation (`model.N`, `M0`, `O2`, `S2`, `s0`, `model.W`, `keyboard.t`, `selfdraw.o.G1`, `voice.k.R3`). Future WeType updates may rename these symbols and require updating the constants in `MainHook.kt`.

## How It Works
- **Post-Tinker ClassLoader hooking:** WeType loads hotfix DEXes via Tencent Tinker (`DelegateLastClassLoader`) during `Application.attachBaseContext()`. This module hooks `Application.attach(Context)` and `Application.onCreate()` to attach onto the active `DelegateLastClassLoader` (as well as the initial `PathClassLoader` if no Tinker patch is active).
- **Initial keyboard override (`N.M0(Integer)`):** Replaces Chinese main keyboard IDs (`1..8`) with `EnglishQwerty` (`100`) while leaving number pads (`101`/`105`) untouched.
- **Post-hide reset override (`N.O2(boolean, W)`):** Intercepts `W.OnWindowHidden` resets and redirects them to `EnglishQwerty`, while leaving `W.Other` untouched so tapping **中/英** switches to Chinese normally.
- **Spacebar voice-hold fix under `✨ 文字整理` (`o.G1`, `k.R3`, `N.s0`):** When the cursor sits next to punctuation on `EnglishQwerty`, `✨ 文字整理` forces keyboard status `2` (`R2_ASSOCIATE`), causing `selfdraw.o.G1(...)` and `voice.k.R3(t)` to reject long-press spacebar voice input via `N.s0() != 2`. For `EnglishQwerty` only, a `ThreadLocal` bypass temporarily maps status `2` to `0` during `o.G1` (`ACTION_DOWN` on space) and `k.R3` without altering `✨ 文字整理` UI or Chinese keyboards.

## Build

### GitHub Actions
Run the **Build LSPosed Module APK** workflow under the **Actions** tab to download the built APK artifact.

### Local CLI (JDK 17 + Android SDK + Gradle 8.10.2)
```bash
gradle assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk`

## Install & Activate
1. Install the built APK on your rooted device.
2. Open **LSPosed Manager → Modules → WeType Default English**.
3. Enable the module and verify **WeType (`com.tencent.wetype`)** is checked in **Scope**.
4. Force-stop **WeType** and re-select it as your active keyboard (or reboot).
5. Check **LSPosed Manager → Logs** for `[WeTypeDefaultEnglish]` to confirm hooks loaded on `DelegateLastClassLoader`.

## License
MIT
