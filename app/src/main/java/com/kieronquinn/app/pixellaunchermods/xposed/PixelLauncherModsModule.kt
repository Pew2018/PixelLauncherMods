package com.kieronquinn.app.pixellaunchermods.xposed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.function.Supplier

/**
 * Runs inside Pixel Launcher. Open and close animations draw a full-resolution icon from the
 * app package. When this app has stored a replacement, the animation uses the same home-screen
 * drawable once, so the icon keeps the home size and soft shadow without stacking a second copy.
 * Replaced apps also request a solid-color splash screen so the system starting window does not
 * draw the app's original icon during a cold-start launch.
 */
class PixelLauncherModsModule : XposedModule() {

    /** Launch options that need the solid-color splash style key injected into their bundle. */
    private val solidSplashOptions =
        Collections.synchronizedMap(WeakHashMap<Any, Boolean>())

    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName != LAUNCHER_PACKAGE) return
        runCatching { install(param.classLoader) }.onFailure {
            log(Log.WARN, TAG, "Failed to install animation icon hook", it)
        }
    }

    private fun install(classLoader: ClassLoader) {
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

        val differentHooked = installDifferentFromAppIconHook(floatingIconView)
        val openPropertiesHooked = installAnimOpenPropertiesHook(classLoader)
        val splashBundleHooked = installSplashStyleBundleHook(classLoader)
        val launchOptionsHooked = installLaunchOptionsHook(classLoader, splashBundleHooked)
        if (!differentHooked && !openPropertiesHooked && !launchOptionsHooked) {
            log(Log.WARN, TAG, "No animation icon entry point found, cold starts keep splash icons")
        }
        deoptimizeCallers(classLoader, floatingIconView)
    }

    private fun installSplashStyleBundleHook(classLoader: ClassLoader): Boolean {
        val activityOptions = runCatching {
            classLoader.loadClass(ACTIVITY_OPTIONS)
        }.getOrNull() ?: return false
        val toBundle = runCatching {
            activityOptions.getDeclaredMethod("toBundle")
        }.getOrNull() ?: return false
        toBundle.isAccessible = true
        hook(toBundle)
            .setId("plm-animation-icon-splash-bundle")
            .intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val bundle = chain.proceed() as? android.os.Bundle
                    val clock = synchronized(solidSplashOptions) {
                        solidSplashOptions.remove(chain.thisObject)
                    }
                    if (bundle != null && clock != null) {
                        // ActivityOptions.toBundle() does not write SOLID_COLOR because its
                        // value is 0. Add the key back so WindowManager skips the app icon in the
                        // system splash screen instead of drawing the original icon.
                        bundle.putInt(
                            SPLASH_SCREEN_STYLE_KEY,
                            SPLASH_SCREEN_STYLE_SOLID_COLOR
                        )
                        if (clock == true) {
                            log(Log.INFO, TAG, "anim launch bundle applied solid splash style")
                        }
                    }
                    return bundle
                }
            })
        return true
    }

    private fun installLaunchOptionsHook(
        classLoader: ClassLoader,
        splashBundleHooked: Boolean
    ): Boolean {
        val manager = runCatching {
            classLoader.loadClass(QUICKSTEP_TRANSITION_MANAGER)
        }.getOrNull() ?: return false
        val method = manager.declaredMethods.firstOrNull { method ->
            method.name == "getActivityLaunchOptions" &&
                method.parameterTypes.size == 2 &&
                View::class.java.isAssignableFrom(method.parameterTypes[0])
        } ?: return false
        method.isAccessible = true
        hook(method)
            .setId("plm-animation-icon-launch-options")
            .intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    val view = chain.args.getOrNull(0) as? View
                    if (result != null && view != null) {
                        val replaced = runCatching {
                            hasReplacementForLaunchView(view)
                        }.getOrElse {
                            log(Log.WARN, TAG, "Animation launch view check failed", it)
                            false
                        }
                        if (replaced) {
                            val options = field(result, "options")
                            val clock = isClock(componentOf(view.tag))
                            var handled = false
                            if (splashBundleHooked && options != null) {
                                handled = runCatching {
                                    val setter = options.javaClass.getMethod(
                                        "setSplashScreenStyle",
                                        Int::class.javaPrimitiveType
                                    )
                                    setter.isAccessible = true
                                    setter.invoke(options, SPLASH_SCREEN_STYLE_SOLID_COLOR)
                                    true
                                }.getOrElse {
                                    log(Log.WARN, TAG, "Failed to set solid splash style", it)
                                    false
                                }
                                if (handled) {
                                    synchronized(solidSplashOptions) {
                                        solidSplashOptions[options] = clock
                                    }
                                }
                            }
                            var fallbackDisabled: Boolean? = null
                            if (!handled && options != null) {
                                // Fallback when the bundle hook is unavailable: skip the starting
                                // window so the original splash icon is not shown.
                                fallbackDisabled = runCatching {
                                    val setter = options.javaClass.getMethod(
                                        "setDisableStartingWindow",
                                        Boolean::class.javaPrimitiveType
                                    )
                                    setter.isAccessible = true
                                    setter.invoke(options, true)
                                    true
                                }.getOrElse {
                                    log(Log.WARN, TAG, "Failed to disable starting window", it)
                                    false
                                }
                            }
                            if (clock) {
                                log(
                                    Log.INFO,
                                    TAG,
                                    "anim launch options solidSplash=$handled " +
                                        "disableStartingWindow=$fallbackDisabled"
                                )
                            }
                        }
                    }
                    return result
                }
            })
        return true
    }

    private fun installDifferentFromAppIconHook(floatingIconView: Class<*>): Boolean {
        val method = floatingIconView.declaredMethods.firstOrNull { method ->
            method.name == "isDifferentFromAppIcon" &&
                method.parameterTypes.isEmpty() &&
                (method.returnType == Boolean::class.javaPrimitiveType ||
                    method.returnType == java.lang.Boolean::class.java)
        } ?: return false
        method.isAccessible = true
        hook(method)
            .setId("plm-animation-icon-different")
            .intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val replaced = runCatching {
                        hasAnimationReplacement(chain.thisObject)
                    }.getOrElse {
                        log(Log.WARN, TAG, "Animation icon difference check failed", it)
                        false
                    }
                    return if (replaced) true else chain.proceed()
                }
            })
        return true
    }

    /**
     * Pixel Launcher inlines FloatingIconView.isDifferentFromAppIcon() into
     * QuickstepTransitionManager and builds AnimOpenProperties directly from
     * IconLoadResult.isThemed. Hook the AnimOpenProperties constructor to pass true for
     * replaced icons, so a cold start with a splash screen keeps the replaced icon visible.
     */
    private fun installAnimOpenPropertiesHook(classLoader: ClassLoader): Boolean {
        val type = runCatching {
            classLoader.loadClass(ANIM_OPEN_PROPERTIES)
        }.getOrNull() ?: return false
        val constructor = type.declaredConstructors.firstOrNull { constructor ->
            constructor.parameterTypes.size == 8 &&
                View::class.java.isAssignableFrom(constructor.parameterTypes[3]) &&
                constructor.parameterTypes[6] == Boolean::class.javaPrimitiveType &&
                constructor.parameterTypes[7] == Boolean::class.javaPrimitiveType
        } ?: return false
        constructor.isAccessible = true
        hook(constructor)
            .setId("plm-animation-icon-open-properties")
            .intercept(object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val args = chain.args.toTypedArray()
                    val hasSplashScreen = args.getOrNull(6) == true
                    val differentFromAppIcon = args.getOrNull(7) == true
                    if (hasSplashScreen && !differentFromAppIcon) {
                        val replaced = runCatching {
                            val view = args.getOrNull(3) as? View ?: return@runCatching false
                            hasReplacementForLaunchView(view)
                        }.getOrElse {
                            log(Log.WARN, TAG, "Animation launch view check failed", it)
                            false
                        }
                        if (replaced) {
                            args[7] = true
                            val component = (args.getOrNull(3) as? View)?.let { componentOf(it.tag) }
                            if (isClock(component)) {
                                log(Log.INFO, TAG, "anim open properties forcing replaced icon")
                            }
                            return chain.proceed(args)
                        }
                    }
                    return chain.proceed()
                }
            })
        return true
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
        // QuickstepTransitionManager reads isDifferentFromAppIcon() to decide whether the
        // floating icon replaces the system splash icon. Deoptimize the caller so an inlined
        // copy cannot skip the hook above.
        runCatching {
            val transitionManager = classLoader.loadClass(QUICKSTEP_TRANSITION_MANAGER)
            transitionManager.declaredMethods
                .filter { it.name.contains("getOpeningWindowAnimators") }
                .forEach { method -> runCatching { deoptimize(method) } }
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
        val source = field(bitmapInfo, "icon") as? android.graphics.Bitmap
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

    private fun hasReplacementForLaunchView(view: View): Boolean {
        val context = view.context ?: return false
        val tag = view.tag
        val component = componentOf(tag) ?: return false
        if (!AnimationIconConfig.matches(context, component)) return false
        if (field(view, "mIcon") == null) return false
        val bitmapInfo = field(tag, "bitmap") ?: return false
        if (invoke(bitmapInfo, "isLowRes") as? Boolean == true) return false
        val source = field(bitmapInfo, "icon") as? android.graphics.Bitmap ?: return false
        return !source.isRecycled && source.width > 1 && source.height > 1
    }

    private fun hasAnimationReplacement(view: Any?): Boolean {
        if (field(view, "mIsOpening") != true) return false
        val originalIcon = field(view, "mOriginalIcon") as? View ?: return false
        val context = originalIcon.context ?: return false
        val tag = originalIcon.tag
        val component = componentOf(tag) ?: return false
        if (!AnimationIconConfig.matches(context, component)) return false
        val bitmapInfo = field(tag, "bitmap") ?: return false
        if (invoke(bitmapInfo, "isLowRes") as? Boolean == true) return false
        val source = field(bitmapInfo, "icon") as? android.graphics.Bitmap ?: return false
        if (source.isRecycled || source.width <= 1 || source.height <= 1) return false
        // setIcon() can only swap in the home drawable when the load result carries a supplier.
        val loadResult = field(view, "mIconLoadResult")
        val supplier = field(loadResult, "btvDrawable") as? Supplier<*> ?: return false
        return runCatching { supplier.get() is Drawable }.getOrDefault(false)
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
        private const val FLOATING_ICON_VIEW = "com.android.launcher3.views.FloatingIconView"
        private const val QUICKSTEP_TRANSITION_MANAGER =
            "com.android.launcher3.QuickstepTransitionManager"
        private const val ANIM_OPEN_PROPERTIES =
            "com.android.launcher3.QuickstepTransitionManager\$AnimOpenProperties"
        private const val ACTIVITY_OPTIONS = "android.app.ActivityOptions"
        private const val SPLASH_SCREEN_STYLE_KEY = "android.activity.splashScreenStyle"
        private const val SPLASH_SCREEN_STYLE_SOLID_COLOR = 0
        private const val CLOCK_COMPONENT =
            "com.google.android.deskclock/com.android.deskclock.DeskClock"
    }
}
