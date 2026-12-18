package com.kieronquinn.app.pixellaunchermods.xposed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.View
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Method

/**
 * Runs inside Pixel Launcher. Open and close animations draw a full-resolution icon from the
 * app package. When this app has stored a replacement, that bitmap is used instead, wrapped so
 * the existing scale and clip animation still runs.
 */
class PixelLauncherModsModule : XposedModule() {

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
                    val replacement = runCatching { replacementArgs(chain) }.getOrElse {
                        log(Log.WARN, TAG, "Animation icon replacement failed", it)
                        null
                    }
                    return if (replacement != null) {
                        chain.proceed(replacement)
                    } else {
                        chain.proceed()
                    }
                }
            })
        deoptimizeCallers(classLoader, floatingIconView)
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

    private fun replacementArgs(chain: XposedInterface.Chain): Array<Any?>? {
        val view = chain.thisObject ?: return null
        val originalIcon = field(view, "mOriginalIcon") as? View ?: return null
        val context = originalIcon.context ?: return null
        val component = componentOf(originalIcon.tag) ?: return null
        if (!AnimationIconConfig.matches(context, component)) return null
        val bitmapInfo = field(originalIcon.tag, "bitmap") ?: return null
        if (invoke(bitmapInfo, "isLowRes") as? Boolean == true) return null
        val source = field(bitmapInfo, "icon") as? Bitmap ?: return null
        if (source.isRecycled || source.width <= 1 || source.height <= 1) return null
        val artwork = renderedIcon(source) ?: return null
        val adaptive = AdaptiveIconDrawable(
            BitmapDrawable(context.resources, artwork),
            ColorDrawable(Color.TRANSPARENT)
        )
        val args = chain.args.toTypedArray()
        args[0] = adaptive
        return args
    }

    private fun renderedIcon(source: Bitmap): Bitmap? {
        val copy = source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        if (copy.isRecycled || copy.width <= 1 || copy.height <= 1) return null
        return copy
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
    }
}
