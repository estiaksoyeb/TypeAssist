package com.typeassist.app.voice

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

internal data class InstalledVoiceModel(
    val file: File,
    val fileName: String,
    val sizeBytes: Long,
    val isActive: Boolean,
    val isBundled: Boolean,
    val catalogPack: TinyModelPack?
)

internal object VoiceModelStore {
    private const val VOICE_DIR = "voice"
    private const val MODELS_SUBDIR = "models"
    private const val VAD_SUBDIR = "vad"
    private const val PARA_SUBDIR = "para"
    private const val ASSET_MODEL = TinyAsrDebugPrefs.DEFAULT_MODEL_FILE
    private const val ASSET_VAD = "silero_vad.onnx"

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    fun modelsDir(context: Context): File =
        File(File(context.filesDir, VOICE_DIR), MODELS_SUBDIR).apply { mkdirs() }

    fun vadDir(context: Context): File =
        File(File(context.filesDir, VOICE_DIR), VAD_SUBDIR).apply { mkdirs() }

    fun paraDir(context: Context): File =
        File(File(context.filesDir, VOICE_DIR), PARA_SUBDIR).apply { mkdirs() }

    fun tinyParFile(context: Context): File =
        File(paraDir(context), TinyCatalog.TINYPAR_FILE_NAME)

    fun isTinyParInstalled(context: Context): Boolean {
        val f = tinyParFile(context)
        return f.exists() && f.length() > 0L
    }

    fun ensureVadFile(context: Context): File {
        val dest = File(vadDir(context), ASSET_VAD)
        return ensureDebugAssetCopied(context, ASSET_VAD, dest)
    }

    fun ensureBundledDefaultModel(context: Context): File {
        val dest = File(modelsDir(context), ASSET_MODEL)
        if (dest.exists() && dest.length() > 0L) return dest

        // Reuse existing extracted test asset if already present to save copying time.
        val legacyTestFile = File(File(context.filesDir, "tinyasr_test"), ASSET_MODEL)
        if (legacyTestFile.exists() && legacyTestFile.length() > 0L) {
            copyStreamAtomically(FileInputStream(legacyTestFile), dest)
            return dest
        }
        return ensureDebugAssetCopied(context, ASSET_MODEL, dest)
    }

    fun resolveActiveModelFiles(context: Context): Pair<File, File> {
        val vadFile = ensureVadFile(context)
        val bundledFile = ensureBundledDefaultModel(context)
        val preferredName = TinyAsrDebugPrefs.getActiveModelFile(context)
        val preferredFile = File(modelsDir(context), preferredName)
        val activeModel = if (preferredFile.exists() && preferredFile.length() > 0L) {
            preferredFile
        } else {
            TinyAsrDebugPrefs.setActiveModelFile(context, bundledFile.name)
            bundledFile
        }
        return activeModel to vadFile
    }

    fun resolveParaFileIfEnabled(context: Context): File? {
        if (!TinyAsrDebugPrefs.isTinyParEnabled(context)) return null
        val file = tinyParFile(context)
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    fun listInstalledModels(context: Context): List<InstalledVoiceModel> {
        ensureBundledDefaultModel(context)
        val activeName = TinyAsrDebugPrefs.getActiveModelFile(context)
        val files = modelsDir(context).listFiles { f ->
            f.isFile && f.name.endsWith(".tzf", ignoreCase = true) && !f.name.endsWith(".tmp")
        }?.toList().orEmpty()

        return files.sortedWith(compareByDescending<File> { it.name == activeName }.thenBy { it.name })
            .map { file ->
                InstalledVoiceModel(
                    file = file,
                    fileName = file.name,
                    sizeBytes = file.length(),
                    isActive = file.name == activeName,
                    isBundled = file.name == ASSET_MODEL,
                    catalogPack = TinyCatalog.findPack(file.name)
                )
            }
    }

    fun activateModel(context: Context, fileName: String): Result<List<String>> = runCatching {
        val target = File(modelsDir(context), fileName)
        require(target.exists() && target.length() > 0L) { "Model file not found: $fileName" }
        val vadFile = ensureVadFile(context)
        val langs = TinyAsrTester.probeModelLanguages(target, vadFile).getOrThrow()
        require(langs.isNotEmpty()) { "Model contains no recognizable languages: $fileName" }

        TinyAsrDebugPrefs.setActiveModelFile(context, target.name)
        val currentLang = TinyAsrDebugPrefs.getSelectedLanguage(context)
        if (currentLang !in langs) {
            TinyAsrDebugPrefs.setSelectedLanguage(context, langs.first())
        }
        langs
    }

    fun deleteModel(context: Context, fileName: String): Result<Unit> = runCatching {
        val target = File(modelsDir(context), fileName)
        val activeName = TinyAsrDebugPrefs.getActiveModelFile(context)
        require(fileName != ASSET_MODEL) { "Bundled default model cannot be removed in debug builds" }
        require(fileName != activeName) { "Switch to another active model before deleting $fileName" }
        if (target.exists() && !target.delete()) {
            error("Failed to delete $fileName")
        }
    }

    fun downloadPack(
        context: Context,
        pack: TinyModelPack,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = runCatching {
        val vadFile = ensureVadFile(context)
        val dir = modelsDir(context)
        val gzTmp = File(dir, "${pack.fileName}.gz.tmp")
        val tzfTmp = File(dir, "${pack.fileName}.tmp")
        val finalDest = File(dir, pack.fileName)

        gzTmp.delete()
        tzfTmp.delete()
        try {
            downloadFile(pack.downloadUrl, gzTmp, onProgress)
            gunzipFile(gzTmp, tzfTmp)
            TinyAsrTester.probeModelLanguages(tzfTmp, vadFile).getOrThrow()
            promoteTmpFile(tzfTmp, finalDest)
            finalDest
        } finally {
            gzTmp.delete()
            tzfTmp.delete()
        }
    }

    fun downloadTinyPar(
        context: Context,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<File> = runCatching {
        val dir = paraDir(context)
        val gzTmp = File(dir, "${TinyCatalog.TINYPAR_FILE_NAME}.gz.tmp")
        val paraTmp = File(dir, "${TinyCatalog.TINYPAR_FILE_NAME}.tmp")
        val finalDest = tinyParFile(context)

        gzTmp.delete()
        paraTmp.delete()
        try {
            downloadFile(TinyCatalog.TINYPAR_URL, gzTmp, onProgress)
            gunzipFile(gzTmp, paraTmp)
            require(paraTmp.length() > 1024L) { "Downloaded TinyPAR file looks invalid" }
            promoteTmpFile(paraTmp, finalDest)
            finalDest
        } finally {
            gzTmp.delete()
            paraTmp.delete()
        }
    }

    fun importFromUri(context: Context, uri: Uri): Result<InstalledVoiceModel> = runCatching {
        val vadFile = ensureVadFile(context)
        val rawName = resolveDisplayName(context, uri) ?: "imported.tzf"
        val isGz = rawName.endsWith(".gz", ignoreCase = true)
        val safeName = TinyCatalog.sanitizeSafeFileName(rawName, requiredExt = ".tzf")
            ?: error("Unsupported filename: $rawName")

        val dir = modelsDir(context)
        val rawTmp = File(dir, "$safeName.raw.tmp")
        val tzfTmp = File(dir, "$safeName.tmp")
        val finalDest = File(dir, safeName)

        rawTmp.delete()
        tzfTmp.delete()
        try {
            val stream = context.contentResolver.openInputStream(uri)
                ?: error("Could not open selected file")
            stream.use { input ->
                FileOutputStream(rawTmp).use { out ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                    out.fd.sync()
                }
            }
            if (isGz) {
                gunzipFile(rawTmp, tzfTmp)
            } else {
                promoteTmpFile(rawTmp, tzfTmp)
            }
            TinyAsrTester.probeModelLanguages(tzfTmp, vadFile).getOrThrow()
            promoteTmpFile(tzfTmp, finalDest)

            val activeName = TinyAsrDebugPrefs.getActiveModelFile(context)
            InstalledVoiceModel(
                file = finalDest,
                fileName = finalDest.name,
                sizeBytes = finalDest.length(),
                isActive = finalDest.name == activeName,
                isBundled = finalDest.name == ASSET_MODEL,
                catalogPack = TinyCatalog.findPack(finalDest.name)
            )
        } finally {
            rawTmp.delete()
            tzfTmp.delete()
        }
    }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun downloadFile(
        url: String,
        dest: File,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        val req = Request.Builder().url(url).build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("HTTP ${resp.code} downloading ${url.substringAfterLast('/')}")
            }
            val body = resp.body ?: error("Empty response body")
            val total = body.contentLength()
            var downloaded = 0L
            val buf = ByteArray(64 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        downloaded += n
                        onProgress(downloaded, total)
                    }
                    output.fd.sync()
                }
            }
        }
    }

    private fun gunzipFile(gzFile: File, outFile: File) {
        GZIPInputStream(FileInputStream(gzFile), 64 * 1024).use { gz ->
            FileOutputStream(outFile).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = gz.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                out.fd.sync()
            }
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) return c.getString(idx)
                }
            }
        }
        return uri.lastPathSegment
    }

    private fun ensureDebugAssetCopied(context: Context, assetName: String, dest: File): File {
        if (dest.exists() && dest.length() > 0L) return dest
        context.assets.open(assetName).use { input ->
            copyStreamAtomically(input, dest)
        }
        return dest
    }

    private fun copyStreamAtomically(input: InputStream, dest: File) {
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        tmp.delete()
        input.use { src ->
            FileOutputStream(tmp).use { out ->
                src.copyTo(out, bufferSize = 64 * 1024)
                out.fd.sync()
            }
        }
        promoteTmpFile(tmp, dest)
    }

    private fun promoteTmpFile(tmp: File, dest: File) {
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            error("Failed to move ${tmp.name} to ${dest.absolutePath}")
        }
    }
}
