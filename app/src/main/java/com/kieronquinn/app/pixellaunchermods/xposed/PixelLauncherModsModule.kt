package com.kieronquinn.app.pixellaunchermods.xposed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import android.util.LruCache
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.io.File
import java.lang.reflect.Method
import java.util.function.Supplier

/**
 * Runs inside Pixel Launcher and SystemUI.
 *
 * Pixel Launcher draws a full-resolution icon from the app package during open and close
 * animations. When this app has stored a replacement, the FloatingIconView animation uses the
 * home-screen drawable as well, so close animations and warm launches keep the replaced icon.
 *
 * SystemUI draws the system splash starting window used by cold launches. It replaces the
 * splash icon with the published replacement PNG, so the original splash-screen animation plays
 * unchanged while showing the custom icon instead of the app's original one.
 */
class PixelLauncherModsModule : XposedModule() {

    private val splashIconCache = LruCache<String, Bitmap>(8 * 1024 * 1024)

    @Volatile
    private var systemUiHooked = false

    override fun onPackageReady(param: PackageReadyParam) {
        when (param.packageName) {
            LAUNCHER_PACKAGE -> runCatching {
                installLauncher(param.classLoader)
            }.onFailure {
                log(Log.WARN, TAG, "Failed to install animation icon hook", it)
            }
            SYSTEMUI_PACKAGE -> runCatching {
                installSystemUi(param.classLoader)
            }.onFailure {
                log(Log.WARN, TAG, "Failed to install splash icon hook", it)
            }
        }
    }

    private fun installLauncher(classLoader: ClassLoader) {
        val floatingIconView = classLoader.loadClass(FLOATING_ICON_VIEW)
        val setIcon = floatingIconView.declaredMethods.first { method ->
            method.name == "setIcon" &&
                method.parameterTypes.size == 5 &&
                Drawable::class.java.isAssignableFrom(method.parameterTypes[0])
        }
        setIcon.isAccessible = true
        hook(setIcon)
            .setId("plm-animation-icon")
            .intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val incoming = (chain.args.getOrNull(0) as? Drawable)?.javaClass?.name ?: "null"
                    val decision = runCatching { replacementArgs(chain) }.getOrElse {
                        log(Log.WARN, TAG, "Animation icon replacement failed", it)
                        Decision(null, "exception", log = true)
                    }
                    val result = if (decision.args != null) {
                        chain.proceed(decision.args)
                    } else {
                        chain.proceed()
                    }
                    if (decision.log) {
                        val opening = field(chain.thisObject, "mIsOpening") as? Boolean
                        val clip = field(chain.thisObject, "mClipIconView") as? View
                        val underlay = field(chain.thisObject, "mBtvDrawable") as? View
                        log(
                            Log.INFO,
                            TAG,
                            "anim opening=$opening incoming=$incoming result=${decision.reason} " +
                                "bitmap=${decision.bitmap} windowTypes=${windowTypes(chain.thisObject)} " +
                                "clipBg=${clip?.background?.javaClass?.name} " +
                                "btvBg=${underlay?.background?.javaClass?.name ?: "null"} " +
                                "adaptive=${field(clip, "mIsAdaptiveIcon")}"
                        )
                    }
                    return result
                }
            })
        deoptimizeCallers(classLoader, floatingIconView)
    }

    private fun installSystemUi(classLoader: ClassLoader) {
        if (systemUiHooked) return
        val builder = classLoader.loadClass(SPLASH_VIEW_BUILDER)
        val createIconDrawable = builder.declaredMethods.firstOrNull { method ->
            method.name == "createIconDrawable" &&
                method.parameterTypes.size == 3 &&
                Drawable::class.java.isAssignableFrom(method.parameterTypes[0]) &&
                method.parameterTypes[1] == Boolean::class.javaPrimitiveType
        } ?: run {
            log(Log.WARN, TAG, "Splash createIconDrawable not found")
            return
        }
        createIconDrawable.isAccessible = true
        hook(createIconDrawable)
            .setId("plm-splash-icon")
            .intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val args = chain.args.toTypedArray()
                    val replaced = runCatching {
                        replaceSplashIcon(chain.thisObject, args)
                    }.getOrElse {
                        log(Log.WARN, TAG, "Splash icon replacement failed", it)
                        false
                    }
                    return if (replaced) chain.proceed(args) else chain.proceed()
                }
            })
        systemUiHooked = true
    }

    private fun replaceSplashIcon(builder: Any?, args: Array<Any?>): Boolean {
        val activityInfo = field(builder, "mActivityInfo") as? ActivityInfo ?: return false
        val component = componentOfActivityInfo(activityInfo) ?: return false
        val iconFile = AnimationIconSnapshot.fileFor(component)
        if (!iconFile.isFile) return false
        val context = field(builder, "mContext") as? Context ?: return false
        val bitmap = loadSplashBitmap(iconFile) ?: return false
        args[0] = BitmapDrawable(context.resources, bitmap)
        // The PNG already contains the shaped icon. Draw it directly instead of applying
        // an adaptive foreground mask that would shrink or reshape it.
        args[1] = true
        if (component == CLOCK_COMPONENT) {
            log(
                Log.INFO,
                TAG,
                "Splash icon replaced component=$component size=${bitmap.width}x${bitmap.height}"
            )
        }
        return true
    }

    private fun loadSplashBitmap(iconFile: File): Bitmap? {
        val key = "${iconFile.absolutePath}:${iconFile.lastModified()}:${iconFile.length()}"
        splashIconCache.get(key)?.let { return it }
        val bitmap = BitmapFactory.decodeFile(iconFile.absolutePath) ?: return null
        splashIconCache.put(key, bitmap)
        return bitmap
    }

    private fun componentOfActivityInfo(activityInfo: ActivityInfo): String? {
        val packageName = activityInfo.packageName ?: return null
        val name = activityInfo.name ?: return null
        val className = if (name.startsWith(".")) "$packageName$name" else name
        return "$packageName/$className"
    }

    private fun deoptimizeCallers(classLoader: ClassLoader, floatingIconView: Class<*>) {
        val names = listOf(
            FLOATING_ICON_VIEW,
            "com.android.quickstep.util.FloatingIconViewHelper",
            "com.android.launcher3.views.FloatingIconView\$\$ExternalSyntheticLambda2",
            "com.android.launcher3.views.FloatingIconView\$\$ExternalSyntheticLambda5",
            "com.android.launcher3.views.FloatingIconView\$\$ExternalSyntheticLambda9"
        )
        names.forEach { name ->
            val type = if (name == FLOATING_ICON_VIEW) {
                floatingIconView
            } else {
                runCatching { classLoader.loadClass(name) }.getOrNull() ?: return@forEach
            }
            type.declaredMethods.forEach { method ->
                runCatching { deoptimize(method) }
            }
        }
    }

    private fun replacementArgs(chain: XposedInterface.Chain): Decision {
        val view = chain.thisObject ?: return Decision(null, "no-view", log = true)
        val originalIcon = field(view, "mOriginalIcon") as? View
            ?: return Decision(null, "no-original-icon", log = true)
        val context = originalIcon.context
            ?: return Decision(null, "no-context", log = true)
        val tag = originalIcon.tag
        val component = componentOf(tag)
        val clock = isClock(component)
        if (component == null) {
            return Decision(null, "no-component tag=${tag?.javaClass?.name ?: "null"}", log = true)
        }
        if (!AnimationIconConfig.matches(context, component)) {
            return Decision(null, "config-off-or-not-listed", log = clock)
        }
        val bitmapInfo = field(tag, "bitmap")
            ?: return Decision(null, "no-bitmap-field", log = clock)
        if (invoke(bitmapInfo, "isLowRes") as? Boolean == true) {
            return Decision(null, "low-res", log = clock)
        }
        val source = field(bitmapInfo, "icon") as? Bitmap
            ?: return Decision(null, "no-icon-bitmap", log = clock)
        val bitmap = "config=${source.config} ${source.width}x${source.height} recycled=${source.isRecycled}"
        if (source.isRecycled || source.width <= 1 || source.height <= 1) {
            return Decision(null, "icon-unusable", log = clock, bitmap = bitmap)
        }
        val homeDrawable = homeDrawable(chain, context)
            ?: return Decision(null, "no-home-drawable", log = clock, bitmap = bitmap)
        val args = chain.args.toTypedArray()
        args[0] = homeDrawable
        // Close animations already put a home FastBitmapDrawable on mBtvDrawable. Keeping both
        // stacks two soft shadows and makes the outer ring jump when the floating view is removed.
        args[2] = null
        return Decision(
            args,
            "replaced drawable=${homeDrawable.javaClass.name}",
            log = clock,
            bitmap = bitmap
        )
    }

    private fun homeDrawable(chain: XposedInterface.Chain, context: Context): Drawable? {
        val supplier = chain.args.getOrNull(2) as? Supplier<*> ?: return null
        val supplied = supplier.get() as? Drawable ?: return null
        val copy = supplied.constantState?.newDrawable(context.resources)?.mutate() ?: supplied.mutate()
        copy.alpha = 255
        return copy
    }

    private fun windowTypes(view: Any?): String {
        val launcher = field(view, "mLauncher") ?: return "no-launcher"
        val manager = field(launcher, "mAppTransitionManager") ?: return "no-manager"
        val map = field(manager, "mTaskStartParams") as? Map<*, *> ?: run {
            val listener = field(manager, "mStartingWindowListener") ?: return "no-listener"
            field(listener, "taskStartParams") as? Map<*, *> ?: return "no-map"
        }
        val types = map.values.mapNotNull { entry ->
            field(entry, "windowType")?.toString()
                ?: (entry as? android.util.Pair<*, *>)?.first?.toString()
        }
        return if (types.isEmpty()) "empty" else types.joinToString(",")
    }

    private data class Decision(
        val args: Array<Any?>?,
        val reason: String,
        val log: Boolean,
        val bitmap: String = "-"
    )

    private fun isClock(component: ComponentName?): Boolean {
        return component?.flattenToString() == CLOCK_COMPONENT ||
            component?.flattenToShortString() == CLOCK_COMPONENT
    }

    private fun componentOf(tag: Any?): ComponentName? {
        if (tag == null) return null
        val target = invoke(tag, "getTargetComponent") as? ComponentName
        if (target != null) return target
        val intent = invoke(tag, "getIntent") as? Intent
        return intent?.component
    }

    private fun field(target: Any?, name: String): Any? {
        if (target == null) return null
        var type: Class<*>? = target.javaClass
        while (type != null) {
            val field = runCatching { type.getDeclaredField(name) }.getOrNull()
            if (field != null) {
                field.isAccessible = true
                return field.get(target)
            }
            type = type.superclass
        }
        return null
    }

    private fun invoke(target: Any, name: String): Any? {
        val method: Method = target.javaClass.methods.firstOrNull { candidate ->
            candidate.name == name && candidate.parameterTypes.isEmpty()
        } ?: return null
        method.isAccessible = true
        return method.invoke(target)
    }

    private companion object {
        private const val TAG = "PixelLauncherMods"
        private const val LAUNCHER_PACKAGE = "com.google.android.apps.nexuslauncher"
        private const val SYSTEMUI_PACKAGE = "com.android.systemui"
        private const val FLOATING_ICON_VIEW = "com.android.launcher3.views.FloatingIconView"
        private const val SPLASH_VIEW_BUILDER =
            "com.android.wm.shell.startingsurface.SplashscreenContentDrawer\$SplashViewBuilder"
        private const val CLOCK_COMPONENT =
            "com.google.android.deskclock/com.android.deskclock.DeskClock"
    }
}
