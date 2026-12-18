package com.motogeek.telemetry.domain.maps

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import com.motogeek.telemetry.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.mapsforge.core.model.Tile
import org.mapsforge.map.android.graphics.AndroidGraphicFactory
import org.mapsforge.map.layer.cache.InMemoryTileCache
import org.mapsforge.map.layer.renderer.DatabaseRenderer
import org.mapsforge.map.layer.renderer.RendererJob
import org.mapsforge.map.model.FixedTileSizeDisplayModel
import org.mapsforge.map.reader.MapFile
import org.mapsforge.map.rendertheme.ExternalRenderTheme
import org.mapsforge.map.rendertheme.XmlRenderTheme
import org.mapsforge.map.rendertheme.XmlRenderThemeMenuCallback
import org.mapsforge.map.rendertheme.XmlRenderThemeStyleMenu
import org.mapsforge.map.rendertheme.internal.MapsforgeThemes
import org.mapsforge.map.rendertheme.rule.RenderThemeFuture
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.lang.ref.WeakReference
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Lightweight loopback-only HTTP tile server (127.0.0.1:<ephemeral-port>) that renders
 * offline Mapsforge binary OSM `.map` files (including OpenAndroMaps & user-imported `osm.map`)
 * into 256x256 PNG tiles for MapLibre raster sources, with full support for:
 * - Multilingual `.map` label language switching (`MapFile(file, preferredLanguage)`)
 * - Embedded language discovery (`MapFileInfo.languagesPreference`)
 * - Text scaling (`mapTextScale`)
 * - Built-in & custom `.xml` Mapsforge render themes + dynamic style/overlay menu callbacks
 */
class MapsforgeTileServer(context: Context) {

    private val appContext = context.applicationContext
    private val displayModel = FixedTileSizeDisplayModel(TILE_SIZE)
    private val internalTileCache = InMemoryTileCache(if (BuildConfig.IS_DVR_LAUNCHER) 24 else 32)
    private val pngCache = LruCache<String, ByteArray>(if (BuildConfig.IS_DVR_LAUNCHER) 96 else 256)
    private val renderLock = Any()

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = -1

    @Volatile
    private var mountedFile: File? = null

    @Volatile
    private var mountedLanguage: String = ""

    @Volatile
    private var mountedMapFile: MapFile? = null

    @Volatile
    private var mountedRenderer: DatabaseRenderer? = null

    @Volatile
    private var activeOptions: MapRenderOptions = MapRenderOptions()

    @Volatile
    private var customThemesDir: File? = null

    private val _activeStyleMenu = MutableStateFlow<MapsforgeStyleMenuSnapshot?>(null)
    val activeStyleMenu: StateFlow<MapsforgeStyleMenuSnapshot?> = _activeStyleMenu.asStateFlow()

    private val themeFutures = mutableMapOf<String, RenderThemeFuture>()
    private val workerPool = Executors.newFixedThreadPool(if (BuildConfig.IS_DVR_LAUNCHER) 4 else 8)

    init {
        instances.add(WeakReference(this))
    }

    private data class TilePackRegistration(
        val packDir: File,
        val fallbackUrlTemplate: String?
    )

    private val tilePacks = ConcurrentHashMap<String, TilePackRegistration>()
    private val styleJsons = ConcurrentHashMap<String, String>()

    private val fallbackHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    @Volatile
    private var graphicFactoryReady = false

    private val emptyTilePng: ByteArray by lazy {
        val bmp = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        bmp.recycle()
        out.toByteArray()
    }

    private fun ensureGraphicFactory() {
        if (!graphicFactoryReady) {
            synchronized(renderLock) {
                if (!graphicFactoryReady) {
                    AndroidGraphicFactory.createInstance(appContext)
                    graphicFactoryReady = true
                }
            }
        }
    }

    private fun ensureServerStarted(): Int {
        if (port > 0 && serverSocket?.isClosed == false) return port
        synchronized(this) {
            if (port > 0 && serverSocket?.isClosed == false) return port
            val ss = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
            serverSocket = ss
            port = ss.localPort
            Thread({
                while (!ss.isClosed) {
                    try {
                        val client = ss.accept()
                        workerPool.execute { handleClient(client) }
                    } catch (_: Exception) {
                        if (ss.isClosed) break
                    }
                }
            }, "KurveMapsforgeTileServer").apply {
                isDaemon = true
                start()
            }
            return port
        }
    }

    private fun ensureMounted(mapFile: File, preferredLanguage: String): Boolean {
        if (!mapFile.exists() || mapFile.length() < 32L) return false
        ensureGraphicFactory()
        val langNorm = preferredLanguage.trim().lowercase().let { if (it == "latin") "en" else it }
        synchronized(renderLock) {
            if (mountedFile?.absolutePath == mapFile.absolutePath &&
                mountedLanguage == langNorm &&
                mountedRenderer != null
            ) {
                return true
            }
            try {
                mountedMapFile?.close()
            } catch (_: Exception) {
            }
            mountedMapFile = null
            mountedRenderer = null
            mountedFile = null
            mountedLanguage = ""
            pngCache.evictAll()
            return try {
                val mf = if (langNorm.isNotBlank()) MapFile(mapFile, langNorm) else MapFile(mapFile)
                val renderer = DatabaseRenderer(
                    mf,
                    AndroidGraphicFactory.INSTANCE,
                    internalTileCache,
                    null,
                    true,
                    true,
                    null
                )
                mountedFile = mapFile
                mountedLanguage = langNorm
                mountedMapFile = mf
                mountedRenderer = renderer
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun clearThemeFutures() {
        for (future in themeFutures.values) {
            try {
                future.decrementRefCount()
            } catch (_: Exception) {
            }
        }
        themeFutures.clear()
    }

    private fun getOrCreateTheme(themeKey: String, options: MapRenderOptions): RenderThemeFuture {
        val cacheKey = "${themeKey}|${options.mapsforgeRenderTheme}|${options.mapsforgeThemeStyleId}|${options.disabledMapsforgeOverlays.sorted().joinToString(",")}"
        return themeFutures.getOrPut(cacheKey) {
            if (themeFutures.size > 8) clearThemeFutures()
            val xmlTheme: XmlRenderTheme = buildXmlRenderTheme(themeKey, options)
            RenderThemeFuture(AndroidGraphicFactory.INSTANCE, xmlTheme, displayModel).also { future ->
                future.run()
            }
        }
    }

    private fun buildXmlRenderTheme(themeKey: String, options: MapRenderOptions): XmlRenderTheme {
        val requested = options.mapsforgeRenderTheme
        if (requested.startsWith("CUSTOM:")) {
            val fileName = requested.removePrefix("CUSTOM:")
            val dir = customThemesDir
            val isSafeName = fileName.isNotBlank() &&
                !fileName.contains("..") &&
                !fileName.contains('/') &&
                !fileName.contains('\\')
            val xmlFile = if (dir != null && isSafeName) {
                try {
                    val dirCanonical = dir.canonicalPath
                    val dirPrefix = if (dirCanonical.endsWith(File.separator)) {
                        dirCanonical
                    } else {
                        "$dirCanonical${File.separator}"
                    }
                    val candidate = File(dir, fileName)
                    if (candidate.canonicalPath.startsWith(dirPrefix)) candidate else null
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            if (xmlFile != null && xmlFile.exists() && xmlFile.isFile) {
                val callback = XmlRenderThemeMenuCallback { styleMenu ->
                    captureStyleMenu(fileName, styleMenu, options)
                }
                try {
                    return ExternalRenderTheme(xmlFile, callback)
                } catch (_: Exception) {
                    // Fall back to default built-in theme below.
                }
            }
        }

        val builtIn = when (requested.uppercase()) {
            "DEFAULT" -> MapsforgeThemes.DEFAULT
            "MOTORIDER" -> MapsforgeThemes.MOTORIDER
            "MOTORIDER_DARK" -> MapsforgeThemes.MOTORIDER_DARK
            "OSMARENDER" -> MapsforgeThemes.OSMARENDER
            else -> when (themeKey.uppercase()) {
                "NIGHT", "DARK_NIGHT", "MOTO_AMBER" -> MapsforgeThemes.MOTORIDER_DARK
                "HIGH_CONTRAST" -> MapsforgeThemes.OSMARENDER
                "OFFROAD_TOPO", "TOPO_WARM" -> MapsforgeThemes.DEFAULT
                else -> MapsforgeThemes.MOTORIDER
            }
        }
        builtIn.setMenuCallback { styleMenu ->
            captureStyleMenu(builtIn.name, styleMenu, options)
        }
        return builtIn
    }

    private fun captureStyleMenu(
        themeId: String,
        styleMenu: XmlRenderThemeStyleMenu,
        options: MapRenderOptions
    ): Set<String> {
        val lang = options.safeLanguage.ifBlank { styleMenu.defaultLanguage ?: "en" }
        val visibleStyles = styleMenu.layers.values.filter { it.isVisible }.map { layer ->
            val title = layer.getTitle(lang) ?: layer.getTitle(styleMenu.defaultLanguage) ?: layer.id
            val overlays = layer.overlays.map { ov ->
                val ovTitle = ov.getTitle(lang) ?: ov.getTitle(styleMenu.defaultLanguage) ?: ov.id
                MapsforgeOverlayOption(id = ov.id, title = ovTitle, defaultEnabled = ov.isEnabled)
            }
            MapsforgeStyleOption(id = layer.id, title = title, overlays = overlays)
        }
        if (visibleStyles.isNotEmpty()) {
            _activeStyleMenu.value = MapsforgeStyleMenuSnapshot(
                themeId = themeId,
                defaultStyleId = styleMenu.defaultValue ?: visibleStyles.first().id,
                styles = visibleStyles
            )
        } else {
            _activeStyleMenu.value = null
        }

        val activeStyleId = options.mapsforgeThemeStyleId.takeIf { it.isNotBlank() && styleMenu.getLayer(it) != null }
            ?: styleMenu.defaultValue
        val baseLayer = activeStyleId?.let { styleMenu.getLayer(it) } ?: return emptySet()
        val categories = linkedSetOf<String>()
        categories.addAll(baseLayer.categories)
        for (ov in baseLayer.overlays) {
            val isExplicitlyDisabled = ov.id in options.disabledMapsforgeOverlays
            if (!isExplicitlyDisabled && ov.isEnabled) {
                categories.addAll(ov.categories)
            }
        }
        return categories
    }

    fun tileUrlTemplate(
        mapFile: File,
        theme: MapVisualTheme,
        colorPresetCode: String? = null,
        options: MapRenderOptions = MapRenderOptions(),
        themesDirectory: File? = null
    ): String? {
        customThemesDir = themesDirectory
        synchronized(renderLock) {
            if (options.safeTextScale != activeOptions.safeTextScale) {
                internalTileCache.purge()
                pngCache.evictAll()
            }
            activeOptions = options
        }
        if (!ensureMounted(mapFile, options.safeLanguage)) return null
        val activePort = try {
            ensureServerStarted()
        } catch (_: Exception) {
            return null
        }
        val themeKey = when (colorPresetCode?.uppercase()) {
            "DARK_NIGHT", "HIGH_CONTRAST", "TOPO_WARM", "MOTO_AMBER" -> colorPresetCode.lowercase()
            else -> theme.code.lowercase()
        }
        val rev = "${mapFile.name.hashCode()}_${mapFile.lastModified()}_${options.mapsforgeRevisionKey().hashCode()}"
        return "http://127.0.0.1:$activePort/tiles/$rev/$themeKey/{z}/{x}/{y}.png"
    }

    /**
     * Registers a local raster tile-pack directory so it can be served over HTTP loopback
     * at `http://127.0.0.1:<port>/tilepack/<packId>/{z}/{x}/{y}.png`, optionally caching missing
     * tiles on the fly from [fallbackUrlTemplate].
     */
    fun registerTilePackUrl(
        packId: String,
        packDir: File,
        fallbackUrlTemplate: String? = null
    ): String? {
        val cleanId = packId.trim()
        if (cleanId.isBlank() || cleanId.contains('/') || cleanId.contains('\\') || cleanId.contains("..")) {
            return null
        }
        val activePort = try {
            ensureServerStarted()
        } catch (_: Exception) {
            return null
        }
        tilePacks[cleanId] = TilePackRegistration(
            packDir = packDir,
            fallbackUrlTemplate = fallbackUrlTemplate?.takeIf { it.isNotBlank() }
        )
        return "http://127.0.0.1:$activePort/tilepack/$cleanId/{z}/{x}/{y}.png"
    }

    /**
     * Registers a MapLibre style JSON document so MapLibre OfflineManager can load it
     * via `http://127.0.0.1:<port>/style/<key>.json` instead of `file://` URLs.
     */
    fun registerStyleJsonUrl(key: String, styleJson: String): String? {
        val cleanKey = key.trim().replace(Regex("[^a-zA-Z0-9._-]"), "_")
        if (cleanKey.isBlank()) return null
        val activePort = try {
            ensureServerStarted()
        } catch (_: Exception) {
            return null
        }
        styleJsons[cleanKey] = styleJson
        return "http://127.0.0.1:$activePort/style/$cleanKey.json"
    }

    fun readMapMetadata(mapFile: File): MapsforgeMapMetadata? {
        if (!ensureMounted(mapFile, activeOptions.safeLanguage)) return null
        return synchronized(renderLock) {
            try {
                val info = mountedMapFile?.mapFileInfo
                val center = mountedMapFile?.boundingBox()?.centerPoint
                val langs = info?.languagesPreference
                    ?.split(',', ';', ' ')
                    ?.map { it.trim().lowercase() }
                    ?.filter { it.isNotBlank() }
                    ?.distinct()
                    .orEmpty()
                MapsforgeMapMetadata(
                    fileName = mapFile.name,
                    embeddedLanguages = langs,
                    comment = info?.comment,
                    createdBy = info?.createdBy,
                    centerLat = center?.latitude?.takeIf { it.isFinite() },
                    centerLon = center?.longitude?.takeIf { it.isFinite() }
                )
            } catch (_: Exception) {
                null
            }
        }
    }

    fun readMapCenter(mapFile: File): Pair<Double, Double>? {
        val meta = readMapMetadata(mapFile) ?: return null
        val lat = meta.centerLat ?: return null
        val lon = meta.centerLon ?: return null
        return lat to lon
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 5000
                val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                val requestLine = reader.readLine() ?: return
                while (true) {
                    val headerLine = reader.readLine() ?: break
                    if (headerLine.isEmpty()) break
                }
                val parts = requestLine.split(' ')
                if (parts.size < 2) {
                    writeResponse(s, 400, ByteArray(0), "text/plain")
                    return
                }
                val path = parts[1].substringBefore('?')
                val segs = path.trimStart('/').split('/')

                when {
                    // GET /style/<key>.json
                    segs.size == 2 && segs[0] == "style" && segs[1].endsWith(".json") -> {
                        val key = segs[1].removeSuffix(".json")
                        val styleJson = styleJsons[key]
                        if (styleJson != null) {
                            writeResponse(s, 200, styleJson.toByteArray(Charsets.UTF_8), "application/json")
                        } else {
                            writeResponse(s, 404, ByteArray(0), "text/plain")
                        }
                    }

                    // GET /tilepack/<packId>/<z>/<x>/<y>.png
                    segs.size == 5 && segs[0] == "tilepack" -> {
                        val packId = segs[1]
                        val z = segs[2].toIntOrNull()
                        val x = segs[3].toIntOrNull()
                        val y = segs[4].removeSuffix(".png").toIntOrNull()
                        if (z == null || x == null || y == null || z !in 0..22 || x < 0 || y < 0) {
                            writeResponse(s, 400, ByteArray(0), "text/plain")
                            return
                        }
                        val reg = tilePacks[packId]
                        if (reg == null) {
                            writeResponse(s, 404, ByteArray(0), "text/plain")
                            return
                        }
                        val png = serveTilePackTile(reg, z, x, y)
                        if (png != null && png.isNotEmpty()) {
                            writeResponse(s, 200, png, "image/png")
                        } else {
                            writeResponse(s, 404, ByteArray(0), "text/plain")
                        }
                    }

                    // GET /tiles/<rev>/<theme>/<z>/<x>/<y>.png
                    segs.size >= 6 && segs[0] == "tiles" -> {
                        val rev = segs[1]
                        val themeKey = segs[2].uppercase()
                        val z = segs[3].toIntOrNull()
                        val x = segs[4].toIntOrNull()
                        val y = segs[5].removeSuffix(".png").toIntOrNull()
                        if (z == null || x == null || y == null || z !in 0..22 || x < 0 || y < 0) {
                            writeResponse(s, 400, ByteArray(0), "text/plain")
                            return
                        }
                        val png = renderTilePng(rev, z, x, y, themeKey)
                        writeResponse(s, 200, png, "image/png", cacheable = png !== emptyTilePng)
                    }

                    else -> writeResponse(s, 404, ByteArray(0), "text/plain")
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun writeTilePackFileAtomically(tileFile: File, bytes: ByteArray) {
        try {
            val parent = tileFile.parentFile ?: return
            if (!parent.exists()) {
                parent.mkdirs()
            }
            val tmpFile = File.createTempFile("${tileFile.name}.", ".tmp", parent)
            try {
                FileOutputStream(tmpFile).use { it.write(bytes) }
                try {
                    Files.move(
                        tmpFile.toPath(),
                        tileFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE
                    )
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(
                        tmpFile.toPath(),
                        tileFile.toPath(),
                        StandardCopyOption.REPLACE_EXISTING
                    )
                }
            } finally {
                if (tmpFile.exists()) {
                    tmpFile.delete()
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun serveTilePackTile(reg: TilePackRegistration, z: Int, x: Int, y: Int): ByteArray? {
        val tileFile = File(reg.packDir, "$z/$x/$y.png")
        if (tileFile.exists() && tileFile.isFile && tileFile.length() > 0L) {
            return try {
                tileFile.readBytes().takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
        }
        val providerKey = OfflineMapManager.normalizeRasterProviderKey(reg.fallbackUrlTemplate)
        if (providerKey.isNotBlank()) {
            for (other in tilePacks.values) {
                if (other.packDir.absolutePath == reg.packDir.absolutePath) continue
                if (OfflineMapManager.normalizeRasterProviderKey(other.fallbackUrlTemplate) != providerKey) continue
                val siblingFile = File(other.packDir, "$z/$x/$y.png")
                if (siblingFile.exists() && siblingFile.isFile && siblingFile.length() > 0L) {
                    val bytes = try {
                        siblingFile.readBytes().takeIf { it.isNotEmpty() }
                    } catch (_: Exception) {
                        null
                    }
                    if (bytes != null) {
                        writeTilePackFileAtomically(tileFile, bytes)
                        return bytes
                    }
                }
            }
        }
        val template = reg.fallbackUrlTemplate ?: return null
        val url = template
            .replace("{z}", z.toString())
            .replace("{x}", x.toString())
            .replace("{y}", y.toString())
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "KurveCounter-Android/1.0")
                .build()
            fallbackHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                if (bytes.isEmpty()) return null
                writeTilePackFileAtomically(tileFile, bytes)
                bytes
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun renderTilePng(rev: String, z: Int, x: Int, y: Int, themeKey: String): ByteArray {
        val initialFileKey = mountedFile?.absolutePath ?: return emptyTilePng
        if (z < 0 || z > 21) return emptyTilePng
        val scaleKey = (activeOptions.safeTextScale * 100).toInt()
        val cacheKey = "$initialFileKey|$rev|$themeKey|$scaleKey|$z|$x|$y"
        pngCache.get(cacheKey)?.let { return it }

        var resolvedKey: String? = null
        var resolvedScale = 0f
        var cachedBytes: ByteArray? = null
        val tileBitmap = synchronized(renderLock) {
            val currentFileKey = mountedFile?.absolutePath ?: return@synchronized null
            val opts = activeOptions
            val lockedKey = "$currentFileKey|$rev|$themeKey|${(opts.safeTextScale * 100).toInt()}|$z|$x|$y"
            val cached = pngCache.get(lockedKey)
            if (cached != null) {
                cachedBytes = cached
                return@synchronized null
            }
            val renderer = mountedRenderer ?: return@synchronized null
            val mf = mountedMapFile ?: return@synchronized null
            try {
                val tile = Tile(x, y, z.toByte(), TILE_SIZE)
                if (!mf.supportsTile(tile)) {
                    return@synchronized null
                }
                val themeFuture = getOrCreateTheme(themeKey, opts)
                val job = RendererJob(tile, mf, themeFuture, displayModel, opts.safeTextScale, false, false)
                resolvedKey = lockedKey
                resolvedScale = opts.safeTextScale
                renderer.executeJob(job)
            } catch (_: Exception) {
                null
            }
        }

        cachedBytes?.let { return it }
        if (tileBitmap == null) return emptyTilePng
        val cachePutKey = resolvedKey ?: run {
            tileBitmap.decrementRefCount()
            return emptyTilePng
        }

        return try {
            val androidBmp = AndroidGraphicFactory.getBitmap(tileBitmap)
            val baos = ByteArrayOutputStream(16 * 1024)
            androidBmp.compress(Bitmap.CompressFormat.PNG, 90, baos)
            val bytes = baos.toByteArray()
            if (bytes.isEmpty()) {
                emptyTilePng
            } else {
                synchronized(renderLock) {
                    val activeFileKey = mountedFile?.absolutePath
                    if (activeFileKey != null && activeOptions.safeTextScale == resolvedScale) {
                        val activeKey = "$activeFileKey|$rev|$themeKey|${(activeOptions.safeTextScale * 100).toInt()}|$z|$x|$y"
                        if (activeKey == cachePutKey) {
                            pngCache.put(cachePutKey, bytes)
                        }
                    }
                }
                bytes
            }
        } catch (_: Exception) {
            emptyTilePng
        } finally {
            tileBitmap.decrementRefCount()
        }
    }

    private fun writeResponse(
        socket: Socket,
        status: Int,
        body: ByteArray,
        contentType: String,
        cacheable: Boolean = (status == 200)
    ) {
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "Error"
        }
        val cacheControl = if (cacheable && status == 200) "max-age=86400" else "no-store"
        val out = socket.getOutputStream()
        val header = buildString {
            append("HTTP/1.1 $status $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Cache-Control: $cacheControl\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.US_ASCII))
        if (body.isNotEmpty()) {
            out.write(body)
        }
        out.flush()
    }

    fun trimMemoryCaches() {
        pngCache.evictAll()
        runCatching { internalTileCache.purge() }
    }

    fun shutdown() {
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
        port = -1
        workerPool.shutdownNow()
        tilePacks.clear()
        styleJsons.clear()
        synchronized(renderLock) {
            clearThemeFutures()
            try {
                mountedMapFile?.close()
            } catch (_: Exception) {
            }
            mountedMapFile = null
            mountedRenderer = null
            mountedFile = null
            mountedLanguage = ""
            pngCache.evictAll()
        }
    }

    companion object {
        private const val TILE_SIZE = 256
        private val instances = CopyOnWriteArrayList<WeakReference<MapsforgeTileServer>>()

        fun trimAllMemoryCaches() {
            val dead = mutableListOf<WeakReference<MapsforgeTileServer>>()
            for (ref in instances) {
                val server = ref.get()
                if (server != null) {
                    server.trimMemoryCaches()
                } else {
                    dead.add(ref)
                }
            }
            if (dead.isNotEmpty()) {
                instances.removeAll(dead)
            }
        }
    }
}
