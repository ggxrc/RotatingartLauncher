package com.app.ralaunch.core.platform.runtime

import androidx.annotation.StringRes
import android.content.Context
import android.os.Build
import android.os.Environment
import com.app.ralaunch.R
import com.app.ralaunch.core.common.util.getAppString
import java.io.File
import kotlin.io.path.Path
import org.koin.core.context.GlobalContext

object RendererRegistry {
    private const val RUNTIME_LIBS_DIR = "runtime_libs"

    const val ID_NATIVE = "native"
    const val ID_GL4ES = "gl4es"
    const val ID_MOBILEGLUES = "mobileglues"

    private val rendererStore = LinkedHashMap<String, RendererInfo>()

    init {
        register(
            RendererInfo(
                id = ID_NATIVE,
                displayName = null,
                description = null,
                eglLibrary = null,
                glesLibrary = null,
                needsPreload = false,
                minAndroidVersion = 0
            )
        )

        register(
            RendererInfo(
                id = ID_GL4ES,
                displayName = null,
                description = null,
                eglLibrary = "libEGL_gl4es.so",
                glesLibrary = "libGL_gl4es.so",
                needsPreload = true,
                minAndroidVersion = 0
            ) { _, env ->
                env["RALCORE_RENDERER"] = "gl4es"
                env["LIBGL_ES"] = "3"
                env["LIBGL_MIPMAP"] = "3"
                env["LIBGL_NORMALIZE"] = "1"
                env["LIBGL_NOINTOVLHACK"] = "1"
                env["LIBGL_NOERROR"] = "1"
            }
        )

        register(
            RendererInfo(
                id = ID_MOBILEGLUES,
                displayName = null,
                description = null,
                eglLibrary = "libmobileglues.so",
                glesLibrary = "libmobileglues.so",
                needsPreload = true,
                minAndroidVersion = 0
            ) { _, env ->
                env["RALCORE_RENDERER"] = "mobileglues"
                env["FNA3D_OPENGL_DRIVER"] = "mobileglues"
                env["MOBILEGLUES_GLES_VERSION"] = "3.2"
                env["FNA3D_MOJOSHADER_PROFILE"] = "glsles3"
                env["MG_DIR_PATH"] =
                    Path(Environment.getExternalStorageDirectory().absolutePath).resolve("MG").toString()
            }
        )

    }

    @JvmStatic
    fun register(info: RendererInfo) {
        synchronized(rendererStore) {
            if (rendererStore.containsKey(info.id)) {
                throw IllegalStateException("Renderer already registered: ${info.id}")
            }
            rendererStore[info.id] = info
        }
    }

    @JvmStatic
    fun getRendererInfo(rendererId: String): RendererInfo? {
        return synchronized(rendererStore) { rendererStore[rendererId] }
    }

    @JvmStatic
    fun getRendererDisplayName(rendererId: String): String {
        val normalized = normalizeRendererId(rendererId)
        return when (normalized) {
            ID_NATIVE -> getSharedString(R.string.renderer_native, normalized)
            ID_GL4ES -> getSharedString(R.string.renderer_gl4es, normalized)
            ID_MOBILEGLUES -> getSharedString(R.string.renderer_mobileglues, normalized)
            else -> getRendererInfo(normalized)?.displayName ?: normalized
        }
    }

    @JvmStatic
    fun getRendererDescription(rendererId: String): String {
        val normalized = normalizeRendererId(rendererId)
        return when (normalized) {
            ID_NATIVE -> getSharedString(R.string.renderer_native_desc)
            ID_GL4ES -> getSharedString(R.string.renderer_gl4es_desc)
            ID_MOBILEGLUES -> getSharedString(R.string.renderer_mobileglues_desc)
            else -> getRendererInfo(normalized)?.description.orEmpty()
        }
    }

    @JvmStatic
    fun getCompatibleRenderers(): MutableList<RendererInfo> {
        val context = getGlobalContext()
        val compatible = mutableListOf<RendererInfo>()
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        val runtimeLibsDir = File(context.filesDir, RUNTIME_LIBS_DIR)

        val renderers = synchronized(rendererStore) { rendererStore.values.toList() }
        for (renderer in renderers) {
            if (Build.VERSION.SDK_INT < renderer.minAndroidVersion) {
                continue
            }

            var hasLibraries = true
            if (renderer.eglLibrary != null) {
                val eglLibNative = File(nativeLibDir, renderer.eglLibrary)
                val eglLibRuntime = File(runtimeLibsDir, renderer.eglLibrary)
                if (!eglLibNative.exists() && !eglLibRuntime.exists()) {
                    hasLibraries = false
                }
            }

            if (hasLibraries && renderer.glesLibrary != null && renderer.glesLibrary != renderer.eglLibrary) {
                val glesLibNative = File(nativeLibDir, renderer.glesLibrary)
                val glesLibRuntime = File(runtimeLibsDir, renderer.glesLibrary)
                if (!glesLibNative.exists() && !glesLibRuntime.exists()) {
                    hasLibraries = false
                }
            }

            if (hasLibraries) {
                compatible.add(renderer)
            }
        }

        return compatible
    }

    @JvmStatic
    fun isKnownRendererId(id: String): Boolean {
        return synchronized(rendererStore) { rendererStore.containsKey(id) }
    }

    @JvmStatic
    fun normalizeRendererId(raw: String?): String {
        val candidate = raw?.trim().orEmpty()
        return if (candidate.isNotEmpty() && isKnownRendererId(candidate)) {
            candidate
        } else {
            synchronized(rendererStore) { rendererStore.keys.firstOrNull() } ?: ID_NATIVE
        }
    }

    @JvmStatic
    fun isRendererCompatible(rendererId: String): Boolean {
        val normalized = normalizeRendererId(rendererId)
        return getCompatibleRenderers().any { it.id == normalized }
    }

    @JvmStatic
    fun getRendererLibraryPath(libraryName: String?): String? {
        if (libraryName == null) return null
        val context = getGlobalContext()
        val nativeLibDir = File(context.applicationInfo.nativeLibraryDir)
        return File(nativeLibDir, libraryName).absolutePath
    }

    @JvmStatic
    fun buildRendererEnv(rendererId: String): Map<String, String?> {
        val rendererInfo = getRendererInfo(normalizeRendererId(rendererId)) ?: return emptyMap()
        val context = getGlobalContext()
        val envMap = mutableMapOf<String, String?>()
        rendererInfo.configureEnv(context, envMap)
        return envMap
    }

    private fun getGlobalContext(): Context {
        val context: Context = GlobalContext.get().get(Context::class, null, null)
        return context.applicationContext
    }

    private fun getSharedString(@StringRes resource: Int, fallback: String = ""): String {
        return runCatching { getAppString(resource) }.getOrElse { fallback }
    }
}
