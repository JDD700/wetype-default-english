# WeType Default English (LSPosed Module)

An LSPosed module that makes **微信输入法 / WeType (`com.tencent.wetype`)** default to **English (`EnglishQwerty`)** instead of Chinese, while keeping:
- Numeric / phone input fields on the number pad (`Number` / `PureNumber`)
- Manual **中/英** switching intact whenever you want to type Chinese

## Supported WeType Version
Tested and verified on **微信输入法 `4.0.2` (`versionCode 60201`)** on Android 16/17 (Samsung Galaxy Z Fold 8).

> **Note:** WeType uses R8/ProGuard obfuscation (`model.N`, `M0`, `O2`, `S2`, `model.W`, `keyboard.t`). Future WeType updates may rename these symbols and require updating the constants in `MainHook.kt`.

## How It Works
- **Post-Tinker ClassLoader hooking:** WeType loads hotfix DEXes via Tencent Tinker (`DelegateLastClassLoader`) during `Application.attachBaseContext()`. This module hooks `Application.attach(Context)` and `Application.onCreate()` to attach onto the active `DelegateLastClassLoader` (as well as the initial `PathClassLoader` if no Tinker patch is active).
- **Initial keyboard override (`N.M0(Integer)`):** Replaces Chinese main keyboard IDs (`1..8`) with `EnglishQwerty` (`100`) while leaving number pads (`101`/`105`) untouched.
- **Post-hide reset override (`N.O2(boolean, W)`):** Intercepts `W.OnWindowHidden` resets and redirects them to `EnglishQwerty`, while leaving `W.Other` untouched so tapping **中/英** switches to Chinese normally.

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
3. Enable the module and verify **微信输入法 (`com.tencent.wetype`)** is checked in **Scope**.
4. Force-stop **微信输入法** and re-select it as your active keyboard (or reboot).
5. Check **LSPosed Manager → Logs** for `[WeTypeDefaultEnglish]` to confirm hooks loaded on `DelegateLastClassLoader`.

## License
MIT
