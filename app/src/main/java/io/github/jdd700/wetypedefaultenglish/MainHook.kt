package io.github.jdd700.wetypedefaultenglish

import android.app.Application
import android.content.Context
import android.view.MotionEvent
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * LSPosed module that makes 微信输入法 (com.tencent.wetype) default to English input.
 *
 * Verified against WeType v4.0.2 (versionCode 60201):
 * - WeType uses Tencent Tinker/RFix, which installs a DelegateLastClassLoader
 *   (tinker_classN.apk) during Application.attachBaseContext(). We therefore hook
 *   Application.attach(Context) and Application.onCreate() so we always install hooks
 *   into the active post-Tinker ClassLoader as well as the initial ClassLoader.
 *
 * - KeyboardType enum: com.tencent.wetype.plugin.hld.keyboard.t
 *     Chinese main keyboards: 1..8 (ChineseT9=1, ChineseQwerty=2, HandWrite=3,
 *       WuBiQwerty=4, Stroke=5, DoublePinT9=6, DoublePinQwerty=7, HandWriteFullScreen=8)
 *     EnglishQwerty: value = 100
 *     Number / PureNumber: 101 / 105
 * - Keyboard manager singleton: com.tencent.wetype.plugin.hld.model.N
 *     M0(Integer inputType): Int  -> resolves initial keyboard for onStartInputView / EditorInfo
 *     O2(boolean, W source): Unit -> resets keyboard to default; called with W.OnWindowHidden
 *       after keyboard closes, and with W.Other when user taps 中/英 to switch to Chinese
 *     S2(boolean, int kbType, W source): Unit -> applies keyboard switch/reset
 * - English spacebar voice-hold guard:
 *     When status == 2 (R2_ASSOCIATE, e.g. ✨ 文字整理 next to punctuation),
 *     selfdraw.o.G1(...) and voice.k.R3(t) both block long-press space voice via N.s0() != 2.
 *     We temporarily mask status 2 -> 0 inside those two methods for EnglishQwerty only.
 */
class MainHook : IXposedHookLoadPackage {

    companion object {
        private const val TAG = "[WeTypeDefaultEnglish]"
        private const val TARGET_PACKAGE = "com.tencent.wetype"

        private const val CLASS_KEYBOARD_TYPE = "com.tencent.wetype.plugin.hld.keyboard.t"
        private const val CLASS_KEYBOARD_MANAGER = "com.tencent.wetype.plugin.hld.model.N"
        private const val CLASS_RESET_SOURCE = "com.tencent.wetype.plugin.hld.model.W"
        private const val CLASS_SELF_DRAW_KEYBOARD = "com.tencent.wetype.plugin.hld.keyboard.selfdraw.o"
        private const val CLASS_SELF_DRAW_KEY_BUTTON = "com.tencent.wetype.plugin.hld.keyboard.selfdraw.j"
        private const val CLASS_SELF_DRAW_TOUCH_INFO = "com.tencent.wetype.plugin.hld.keyboard.selfdraw.q"
        private const val CLASS_VOICE_INPUT_MGR = "com.tencent.wetype.plugin.hld.voice.k"

        private const val METHOD_GET_INIT_KEYBOARD = "M0"
        private const val METHOD_RESET_DEFAULT_KEYBOARD = "O2"
        private const val METHOD_APPLY_RESET_KEYBOARD = "S2"
        private const val METHOD_GET_KEYBOARD_STATUS = "s0"
        private const val METHOD_GET_KEYBOARD_TYPE = "getKeyboardType"
        private const val METHOD_HANDLE_SPACE_BUTTON = "G1"
        private const val METHOD_CAN_LONG_PRESS_SPACE_VOICE = "R3"
        private const val METHOD_KEY_TYPE = "e0"

        private const val ENGLISH_QWERTY_ENUM_NAME = "EnglishQwerty"
        private const val FALLBACK_ENGLISH_QWERTY_VALUE = 100
        private const val KEY_TYPE_SPACE = 6
        private const val KEYBOARD_STATUS_NORMAL = 0
        private const val KEYBOARD_STATUS_ASSOCIATE = 2
        private const val EXTRA_STATUS_BYPASS_ENTERED = "wde_bypass_entered"

        private val lifecycleHooked = AtomicBoolean(false)
        private val hookedManagerClasses: MutableSet<Class<*>> =
            Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
        private val statusTwoBypassDepth: ThreadLocal<Int> = ThreadLocal.withInitial { 0 }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET_PACKAGE) return

        // Hook Application.attach(Context) & Application.onCreate() once per process to catch
        // the post-Tinker DelegateLastClassLoader (or in-place DexPathList patch) after
        // RFix/Tinker finishes loading tinker_classN.apk.
        if (lifecycleHooked.compareAndSet(false, true)) {
            val attachHook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Application ?: return
                    val cl = app.classLoader ?: return
                    installHooksIfNeeded(cl, lpparam.processName, "Application.attach")
                }
            }

            val onCreateHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Application ?: return
                    val cl = app.classLoader ?: return
                    installHooksIfNeeded(cl, lpparam.processName, "Application.onCreate")
                }
            }

            try {
                XposedHelpers.findAndHookMethod(
                    Application::class.java,
                    "attach",
                    Context::class.java,
                    attachHook
                )
                XposedHelpers.findAndHookMethod(
                    Application::class.java,
                    "onCreate",
                    onCreateHook
                )
            } catch (t: Throwable) {
                XposedBridge.log("$TAG Failed to hook Application lifecycle: $t")
            }
        }

        // Also hook initial ClassLoader in case Tinker patch is not active.
        installHooksIfNeeded(lpparam.classLoader, lpparam.processName, "handleLoadPackage")
    }

    private fun installHooksIfNeeded(classLoader: ClassLoader, processName: String, stage: String) {
        val managerClass = XposedHelpers.findClassIfExists(CLASS_KEYBOARD_MANAGER, classLoader)
            ?: return

        // Track the actual resolved Class<?> object rather than the ClassLoader upfront so we
        // neither miss in-place DexPathList patches nor double-hook a parent-delegated class.
        if (!hookedManagerClasses.add(managerClass)) return

        val definingLoader = managerClass.classLoader
        val englishKeyboardValue = resolveEnglishKeyboardValue(classLoader)
        XposedBridge.log(
            "$TAG Installing hooks (stage=$stage, process=$processName, cl=${classLoader.javaClass.simpleName}, defCl=${definingLoader?.javaClass?.simpleName}, englishValue=$englishKeyboardValue)"
        )

        hookInitialKeyboardSelection(managerClass, englishKeyboardValue)
        hookWindowHiddenReset(managerClass, classLoader, englishKeyboardValue)
        hookEnglishSpaceVoiceHold(managerClass, classLoader)
    }

    private fun resolveEnglishKeyboardValue(classLoader: ClassLoader): Int {
        return try {
            val enumClass = XposedHelpers.findClassIfExists(CLASS_KEYBOARD_TYPE, classLoader)
                ?: return FALLBACK_ENGLISH_QWERTY_VALUE
            val constants = enumClass.enumConstants ?: return FALLBACK_ENGLISH_QWERTY_VALUE
            val englishEnum = constants.firstOrNull { (it as? Enum<*>)?.name == "EnglishQwerty" }
                ?: return FALLBACK_ENGLISH_QWERTY_VALUE
            XposedHelpers.getIntField(englishEnum, "value")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to resolve EnglishQwerty value, using fallback $FALLBACK_ENGLISH_QWERTY_VALUE: $t")
            FALLBACK_ENGLISH_QWERTY_VALUE
        }
    }

    private fun hookInitialKeyboardSelection(managerClass: Class<*>, englishKeyboardValue: Int) {
        try {
            XposedHelpers.findAndHookMethod(
                managerClass,
                METHOD_GET_INIT_KEYBOARD,
                Int::class.javaObjectType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val original = param.result as? Int ?: return
                        if (original in 1 until englishKeyboardValue) {
                            param.result = englishKeyboardValue
                        }
                    }
                }
            )
            XposedBridge.log("$TAG Hooked ${managerClass.name}.$METHOD_GET_INIT_KEYBOARD(Integer)")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to hook $METHOD_GET_INIT_KEYBOARD: $t")
        }
    }

    private fun hookWindowHiddenReset(
        managerClass: Class<*>,
        classLoader: ClassLoader,
        englishKeyboardValue: Int
    ) {
        try {
            val sourceClass = XposedHelpers.findClassIfExists(CLASS_RESET_SOURCE, classLoader)
            if (sourceClass == null) {
                XposedBridge.log("$TAG Reset source class $CLASS_RESET_SOURCE not found; skipping O2 hook")
                return
            }

            XposedHelpers.findAndHookMethod(
                managerClass,
                METHOD_RESET_DEFAULT_KEYBOARD,
                java.lang.Boolean.TYPE,
                sourceClass,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val source = param.args[1] as? Enum<*> ?: return
                        if (source.name == "OnWindowHidden") {
                            val flag = param.args[0] as Boolean
                            XposedHelpers.callMethod(
                                param.thisObject,
                                METHOD_APPLY_RESET_KEYBOARD,
                                flag,
                                englishKeyboardValue,
                                source
                            )
                            param.result = null
                        }
                    }
                }
            )
            XposedBridge.log("$TAG Hooked ${managerClass.name}.$METHOD_RESET_DEFAULT_KEYBOARD(boolean, ${sourceClass.name})")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to hook $METHOD_RESET_DEFAULT_KEYBOARD: $t")
        }
    }

    private fun isEnglishQwertyEnum(value: Any?): Boolean =
        (value as? Enum<*>)?.name == ENGLISH_QWERTY_ENUM_NAME

    private fun createStatusTwoBypassHook(
        label: String,
        shouldBypass: (XC_MethodHook.MethodHookParam) -> Boolean
    ): XC_MethodHook {
        return object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val active = try {
                    shouldBypass(param)
                } catch (t: Throwable) {
                    XposedBridge.log("$TAG Error evaluating $label bypass predicate: $t")
                    false
                }
                if (active) {
                    val depth = statusTwoBypassDepth.get() ?: 0
                    statusTwoBypassDepth.set(depth + 1)
                    param.setObjectExtra(EXTRA_STATUS_BYPASS_ENTERED, java.lang.Boolean.TRUE)
                }
            }

            override fun afterHookedMethod(param: MethodHookParam) {
                if (param.getObjectExtra(EXTRA_STATUS_BYPASS_ENTERED) == java.lang.Boolean.TRUE) {
                    val depth = statusTwoBypassDepth.get() ?: 0
                    statusTwoBypassDepth.set(if (depth > 0) depth - 1 else 0)
                }
            }
        }
    }

    private fun hookEnglishSpaceVoiceHold(managerClass: Class<*>, classLoader: ClassLoader) {
        try {
            XposedHelpers.findAndHookMethod(
                managerClass,
                METHOD_GET_KEYBOARD_STATUS,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if ((statusTwoBypassDepth.get() ?: 0) > 0 &&
                            (param.result as? Int) == KEYBOARD_STATUS_ASSOCIATE
                        ) {
                            param.result = KEYBOARD_STATUS_NORMAL
                        }
                    }
                }
            )
            XposedBridge.log("$TAG Hooked ${managerClass.name}.$METHOD_GET_KEYBOARD_STATUS()")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to hook $METHOD_GET_KEYBOARD_STATUS: $t")
            return
        }

        try {
            val keyboardViewClass = XposedHelpers.findClassIfExists(CLASS_SELF_DRAW_KEYBOARD, classLoader)
            val keyButtonClass = XposedHelpers.findClassIfExists(CLASS_SELF_DRAW_KEY_BUTTON, classLoader)
            val touchInfoClass = XposedHelpers.findClassIfExists(CLASS_SELF_DRAW_TOUCH_INFO, classLoader)
            if (keyboardViewClass != null && keyButtonClass != null && touchInfoClass != null) {
                XposedHelpers.findAndHookMethod(
                    keyboardViewClass,
                    METHOD_HANDLE_SPACE_BUTTON,
                    keyButtonClass,
                    MotionEvent::class.java,
                    touchInfoClass,
                    createStatusTwoBypassHook("o.G1") { param ->
                        val btn = param.args[0] ?: return@createStatusTwoBypassHook false
                        val event = param.args[1] as? MotionEvent ?: return@createStatusTwoBypassHook false
                        if (event.actionMasked != MotionEvent.ACTION_DOWN) return@createStatusTwoBypassHook false
                        val keyType = XposedHelpers.callMethod(btn, METHOD_KEY_TYPE) as? Int
                            ?: return@createStatusTwoBypassHook false
                        if (keyType != KEY_TYPE_SPACE) return@createStatusTwoBypassHook false
                        isEnglishQwertyEnum(XposedHelpers.callMethod(param.thisObject, METHOD_GET_KEYBOARD_TYPE))
                    }
                )
                XposedBridge.log("$TAG Hooked ${keyboardViewClass.name}.$METHOD_HANDLE_SPACE_BUTTON(...)")
            } else {
                XposedBridge.log("$TAG Missing selfdraw classes for spacebar voice hook")
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to hook $METHOD_HANDLE_SPACE_BUTTON: $t")
        }

        try {
            val voiceMgrClass = XposedHelpers.findClassIfExists(CLASS_VOICE_INPUT_MGR, classLoader)
            val keyboardTypeClass = XposedHelpers.findClassIfExists(CLASS_KEYBOARD_TYPE, classLoader)
            if (voiceMgrClass != null && keyboardTypeClass != null) {
                XposedHelpers.findAndHookMethod(
                    voiceMgrClass,
                    METHOD_CAN_LONG_PRESS_SPACE_VOICE,
                    keyboardTypeClass,
                    createStatusTwoBypassHook("voice.k.R3") { param ->
                        isEnglishQwertyEnum(param.args[0])
                    }
                )
                XposedBridge.log("$TAG Hooked ${voiceMgrClass.name}.$METHOD_CAN_LONG_PRESS_SPACE_VOICE(${keyboardTypeClass.name})")
            } else {
                XposedBridge.log("$TAG Missing voice/keyboardType classes for R3 hook")
            }
        } catch (t: Throwable) {
            XposedBridge.log("$TAG Failed to hook $METHOD_CAN_LONG_PRESS_SPACE_VOICE: $t")
        }
    }
}
