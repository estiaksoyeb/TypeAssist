package com.typeassist.app.voice

import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.provider.OpenableColumns
import com.google.gson.Gson
import com.typeassist.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.GZIPInputStream
import kotlin.coroutines.CoroutineContext

internal data class InstalledVoiceModel(
    val id: String,
    val file: File,
    val fileName: String,
    val sizeBytes: Long,
    val isActive: Boolean,
    val catalogPack: TinyModelPack?,
    val languages: List<String>
)

internal class InvalidVoiceModelException(message: String) :
    IOException(message)

internal class NoModelSpaceException(message: String) :
    IOException(message)

internal sealed class TransferPhase {
    data object Preparing : TransferPhase()
    data object DownloadingVad : TransferPhase()
    data class Downloading(val percent: Int, val downloadedBytes: Long, val totalBytes: Long) : TransferPhase()
    data object Verifying : TransferPhase()
    data object Unpacking : TransferPhase()
}

/**
 * Cloud-first voice model & auxiliary asset store under noBackupFilesDir/voice.
 * Fresh installs ship zero models in the APK; all weights come from verified cloud downloads
 * or explicit user SAF imports.
 */
internal object VoiceModelStore {
    private const val VOICE_DIR = "voice"
    private const val MODELS_SUBDIR = "models"
    private const val VAD_SUBDIR = "vad"
    private const val PARA_SUBDIR = "para"
    private const val BENCHMARK_PREFS = "voice_benchmarks"
    private const val RESERVED_FREE_SPACE_BYTES = 16L * 1024 * 1024

    private val ALLOWED_MODEL_HOSTS = setOf(
        "huggingface.co",
        "us.aws.cdn.hf.co",
        "eu.aws.cdn.hf.co",
        "cas-bridge.xethub.hf.co",
        "cdn-lfs.huggingface.co",
        "cdn-lfs.hf.co",
        "cdn-lfs-us-1.hf.co",
        "cdn-lfs-eu-1.hf.co"
    )

    private val lock = Mutex()
    private val gson = Gson()

    private val http by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun voiceRootDir(context: Context): File =
        File(context.noBackupFilesDir, VOICE_DIR).apply { mkdirs() }

    fun modelsDir(context: Context): File =
        File(voiceRootDir(context), MODELS_SUBDIR).apply { mkdirs() }

    fun vadFile(context: Context): File =
        File(File(voiceRootDir(context), VAD_SUBDIR).apply { mkdirs() }, TinyCatalog.VAD_FILE_NAME)

    fun tinyParFile(context: Context): File =
        File(File(voiceRootDir(context), PARA_SUBDIR).apply { mkdirs() }, TinyCatalog.TINYPAR_FILE_NAME)

    fun isVadInstalled(context: Context): Boolean {
        val f = vadFile(context)
        return f.isFile && f.length() == TinyCatalog.VAD_EXPANDED_BYTES
    }

    fun isTinyParInstalled(context: Context): Boolean {
        val f = tinyParFile(context)
        return f.isFile && f.length() == TinyCatalog.TINYPAR_EXPANDED_BYTES
    }

    fun packFile(context: Context, packId: String): File =
        File(modelsDir(context), "$packId.tzf")

    fun partialGzFile(context: Context, packId: String): File =
        File(modelsDir(context), "$packId.tzf.gz.part")

    fun isPackInstalled(context: Context, pack: TinyModelPack): Boolean {
        val f = packFile(context, pack.id)
        return f.isFile && f.length() == pack.expandedBytes.toLong()
    }

    fun partialBytes(context: Context, pack: TinyModelPack): Long {
        val part = partialGzFile(context, pack.id)
        if (!part.isFile) return 0L
        val len = part.length()
        return if (len in 1..pack.compressedBytes) len else 0L
    }

    fun hasSpace(usableBytes: Long, bytesNeeded: Long): Boolean =
        bytesNeeded <= 0L || usableBytes >= bytesNeeded + RESERVED_FREE_SPACE_BYTES

    suspend fun cleanInterruptedImports(context: Context) = withContext(Dispatchers.IO) {
        lock.withLock {
            for (dir in listOf(modelsDir(context), vadFile(context).parentFile, tinyParFile(context).parentFile)) {
                dir?.listFiles().orEmpty()
                    .filter { it.name.endsWith(".import") || it.name.endsWith(".tmp") }
                    .forEach { file -> runCatching { file.delete() } }
            }
        }
    }

    fun listInstalledModels(context: Context, activeModelId: String): List<InstalledVoiceModel> {
        val files = modelsDir(context).listFiles { f ->
            f.isFile && f.name.endsWith(".tzf", ignoreCase = true)
        }?.toList().orEmpty()

        return files
            .map { file ->
                val id = file.name.removeSuffix(".tzf")
                val catalogPack = TinyCatalog.findPack(id)
                InstalledVoiceModel(
                    id = id,
                    file = file,
                    fileName = file.name,
                    sizeBytes = file.length(),
                    isActive = id == activeModelId,
                    catalogPack = catalogPack,
                    languages = catalogPack?.languages ?: listOf("en")
                )
            }
            .sortedWith(compareByDescending<InstalledVoiceModel> { it.isActive }.thenBy { it.id })
    }

    fun resolveActiveModelFiles(context: Context, selectedModelId: String): Pair<File, File>? {
        val vad = vadFile(context)
        if (!isVadInstalled(context)) return null
        if (selectedModelId.isBlank()) return null
        val model = packFile(context, selectedModelId)
        if (!model.isFile || model.length() <= 0L) return null
        return model to vad
    }

    fun resolveParaFileIfEnabled(context: Context, enabled: Boolean): File? {
        if (!enabled) return null
        return tinyParFile(context).takeIf { isTinyParInstalled(context) }
    }

    fun probeModelLanguages(modelFile: File, vadFile: File, context: Context? = null): Result<List<String>> = runCatching {
        val rawJson = TinyAsrNative.getModelLanguages(modelFile.absolutePath, vadFile.absolutePath)
        val parsed = gson.fromJson(rawJson, NativeLanguagesResponse::class.java)
            ?: error(context?.getString(R.string.voice_err_native_languages_parse) ?: "Failed to parse native languages response")
        if (!parsed.ok) {
            error(parsed.error ?: context?.getString(R.string.voice_err_inspect_languages_failed) ?: "Failed to inspect TinyASR model languages")
        }
        parsed.languages.orEmpty().filter { it.isNotBlank() }
    }

    suspend fun downloadPack(
        context: Context,
        pack: TinyModelPack,
        onPhase: (TransferPhase) -> Unit = {}
    ): Result<InstalledVoiceModel> = withContext(Dispatchers.IO) {
        runCatching {
            val owner = currentCoroutineContext()
            owner.ensureActive()
            lock.withLock {
                val vad = ensureVadDownloadedLocked(context, owner, onPhase)
                val finalFile = packFile(context, pack.id)
                if (finalFile.isFile && finalFile.length() == pack.expandedBytes.toLong()) {
                    val langs = probeModelLanguages(finalFile, vad, context).getOrElse { pack.languages }
                    return@withLock InstalledVoiceModel(
                        id = pack.id,
                        file = finalFile,
                        fileName = finalFile.name,
                        sizeBytes = finalFile.length(),
                        isActive = false,
                        catalogPack = pack,
                        languages = langs
                    )
                }

                val dir = modelsDir(context)
                val part = partialGzFile(context, pack.id)
                val importTmp = File(dir, "${pack.id}.tzf.import")
                importTmp.delete()

                if (part.isFile && part.length() > pack.compressedBytes) {
                    part.delete()
                }
                val offset = part.length()
                val remaining = (pack.compressedBytes - offset) + pack.expandedBytes.toLong()
                if (!hasSpace(dir.usableSpace, remaining)) {
                    throw NoModelSpaceException(context.getString(R.string.voice_err_no_space))
                }

                try {
                    if (offset < pack.compressedBytes) {
                        fetchAllowlisted(
                            context = context,
                            urlString = pack.downloadUrl,
                            target = part,
                            expectedTotalBytes = pack.compressedBytes,
                            offset = offset,
                            owner = owner
                        ) { downloaded ->
                            val pct = ((downloaded * 100L) / pack.compressedBytes).toInt().coerceIn(0, 99)
                            onPhase(TransferPhase.Downloading(pct, downloaded, pack.compressedBytes))
                        }
                    }

                    onPhase(TransferPhase.Verifying)
                    verifyFileSizeAndSha256(part, pack.compressedBytes, pack.gzSha256, owner, context)

                    onPhase(TransferPhase.Unpacking)
                    gunzipExact(part, importTmp, pack.expandedBytes.toLong(), owner, context)
                    val langs = probeModelLanguages(importTmp, vad, context).getOrElse {
                        throw InvalidVoiceModelException(context.getString(R.string.voice_err_unpacked_load_failed))
                    }
                    promoteFile(context, importTmp, finalFile)
                    part.delete()

                    InstalledVoiceModel(
                        id = pack.id,
                        file = finalFile,
                        fileName = finalFile.name,
                        sizeBytes = finalFile.length(),
                        isActive = false,
                        catalogPack = pack,
                        languages = langs
                    )
                } catch (invalid: InvalidVoiceModelException) {
                    part.delete()
                    importTmp.delete()
                    throw invalid
                } finally {
                    importTmp.delete()
                }
            }
        }
    }

    suspend fun downloadVad(
        context: Context,
        onPhase: (TransferPhase) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val owner = currentCoroutineContext()
            lock.withLock { ensureVadDownloadedLocked(context, owner, onPhase) }
        }
    }

    suspend fun downloadTinyPar(
        context: Context,
        onPhase: (TransferPhase) -> Unit = {}
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val owner = currentCoroutineContext()
            owner.ensureActive()
            lock.withLock {
                val finalDest = tinyParFile(context)
                if (isTinyParInstalled(context)) {
                    return@withLock finalDest
                }
                val dir = finalDest.parentFile!!
                if (!hasSpace(dir.usableSpace, TinyCatalog.TINYPAR_EXPANDED_BYTES * 2L)) {
                    throw NoModelSpaceException(context.getString(R.string.voice_err_no_space))
                }
                val gzTmp = File(dir, "${TinyCatalog.TINYPAR_FILE_NAME}.gz.import")
                val outTmp = File(dir, "${TinyCatalog.TINYPAR_FILE_NAME}.import")
                gzTmp.delete()
                outTmp.delete()
                try {
                    onPhase(TransferPhase.Preparing)
                    fetchAllowlistedUnknownSize(context, TinyCatalog.TINYPAR_URL, gzTmp, owner) { dl, total ->
                        if (total > 0L) {
                            val pct = ((dl * 100L) / total).toInt().coerceIn(0, 99)
                            onPhase(TransferPhase.Downloading(pct, dl, total))
                        }
                    }
                    onPhase(TransferPhase.Unpacking)
                    gunzipExact(gzTmp, outTmp, TinyCatalog.TINYPAR_EXPANDED_BYTES, owner, context)
                    onPhase(TransferPhase.Verifying)
                    verifyFileSizeAndSha256(
                        outTmp,
                        TinyCatalog.TINYPAR_EXPANDED_BYTES,
                        TinyCatalog.TINYPAR_EXPANDED_SHA256,
                        owner,
                        context
                    )
                    promoteFile(context, outTmp, finalDest)
                    finalDest
                } finally {
                    gzTmp.delete()
                    outTmp.delete()
                }
            }
        }
    }

    suspend fun importModelFromUri(
        context: Context,
        uri: Uri,
        expectedPack: TinyModelPack? = null,
        onPhase: (TransferPhase) -> Unit = {}
    ): Result<InstalledVoiceModel> = withContext(Dispatchers.IO) {
        runCatching {
            if (uri.scheme != "content") {
                throw InvalidVoiceModelException(context.getString(R.string.voice_err_unsupported_uri_scheme))
            }
            val owner = currentCoroutineContext()
            owner.ensureActive()
            lock.withLock {
                val rawName = resolveDisplayName(context, uri)
                    ?: expectedPack?.fileName
                    ?: "imported.tzf"
                val isGz = rawName.endsWith(".gz", ignoreCase = true)
                val safeTzfName = TinyCatalog.sanitizeSafeFileName(rawName, requiredExt = ".tzf")
                    ?: throw InvalidVoiceModelException(context.getString(R.string.voice_err_unsupported_filename, rawName))

                val targetId = expectedPack?.id ?: safeTzfName.removeSuffix(".tzf")
                val dir = modelsDir(context)
                val rawTmp = File(dir, "$targetId.raw.import")
                val tzfTmp = File(dir, "$targetId.tzf.import")
                val finalDest = packFile(context, targetId)
                rawTmp.delete()
                tzfTmp.delete()

                try {
                    val vad = vadFile(context)
                    if (!isVadInstalled(context)) {
                        ensureVadDownloadedLocked(context, owner, onPhase)
                    }

                    onPhase(TransferPhase.Preparing)
                    copyUriCancellable(context, uri, rawTmp, owner)

                    if (expectedPack != null && isGz) {
                        onPhase(TransferPhase.Verifying)
                        verifyFileSizeAndSha256(rawTmp, expectedPack.compressedBytes, expectedPack.gzSha256, owner, context)
                        onPhase(TransferPhase.Unpacking)
                        gunzipExact(rawTmp, tzfTmp, expectedPack.expandedBytes.toLong(), owner, context)
                    } else if (isGz) {
                        onPhase(TransferPhase.Unpacking)
                        gunzipBounded(context, rawTmp, tzfTmp, MAX_MODEL_BYTES, owner)
                    } else {
                        if (expectedPack != null && rawTmp.length() != expectedPack.expandedBytes.toLong()) {
                            throw InvalidVoiceModelException(
                                context.getString(R.string.voice_err_selected_size_mismatch, expectedPack.fileName)
                            )
                        }
                        promoteFile(context, rawTmp, tzfTmp)
                    }

                    onPhase(TransferPhase.Verifying)
                    val langs = probeModelLanguages(tzfTmp, vad, context).getOrElse { err ->
                        throw InvalidVoiceModelException(
                            err.message ?: context.getString(R.string.voice_err_model_verification_failed)
                        )
                    }
                    if (langs.isEmpty()) {
                        throw InvalidVoiceModelException(context.getString(R.string.voice_err_no_supported_languages))
                    }
                    promoteFile(context, tzfTmp, finalDest)
                    if (expectedPack != null) {
                        partialGzFile(context, expectedPack.id).delete()
                    }

                    InstalledVoiceModel(
                        id = targetId,
                        file = finalDest,
                        fileName = finalDest.name,
                        sizeBytes = finalDest.length(),
                        isActive = false,
                        catalogPack = expectedPack ?: TinyCatalog.findPack(targetId),
                        languages = langs
                    )
                } finally {
                    rawTmp.delete()
                    tzfTmp.delete()
                }
            }
        }
    }

    suspend fun importVadFromUri(context: Context, uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (uri.scheme != "content") {
                throw InvalidVoiceModelException(context.getString(R.string.voice_err_unsupported_uri_scheme))
            }
            val owner = currentCoroutineContext()
            lock.withLock {
                val dest = vadFile(context)
                val dir = dest.parentFile!!
                val tmp = File(dir, "${TinyCatalog.VAD_FILE_NAME}.import")
                tmp.delete()
                try {
                    copyUriCancellable(context, uri, tmp, owner)
                    val digest = computeSha256(tmp, owner)
                    if (digest !in TinyCatalog.VAD_ALLOWED_IMPORT_SHA256S) {
                        throw InvalidVoiceModelException(context.getString(R.string.voice_err_vad_sha_mismatch))
                    }
                    promoteFile(context, tmp, dest)
                    dest
                } finally {
                    tmp.delete()
                }
            }
        }
    }

    suspend fun deleteModel(context: Context, packId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            lock.withLock {
                packFile(context, packId).let {
                    if (it.exists() && !it.delete()) {
                        error(context.getString(R.string.voice_err_delete_failed, packId))
                    }
                }
                partialGzFile(context, packId).let { if (it.exists()) it.delete() }
                VoiceSpeedBenchmark.clear(context, packId)
            }
        }
    }

    fun deletePartialDownload(context: Context, packId: String) {
        partialGzFile(context, packId).delete()
    }

    private suspend fun ensureVadDownloadedLocked(
        context: Context,
        owner: CoroutineContext,
        onPhase: (TransferPhase) -> Unit
    ): File {
        val vad = vadFile(context)
        if (isVadInstalled(context)) {
            return vad
        }
        val dir = vad.parentFile!!
        if (!hasSpace(dir.usableSpace, TinyCatalog.VAD_EXPANDED_BYTES * 2L)) {
            throw NoModelSpaceException(context.getString(R.string.voice_err_no_space))
        }
        val gzTmp = File(dir, "${TinyCatalog.VAD_FILE_NAME}.gz.import")
        val outTmp = File(dir, "${TinyCatalog.VAD_FILE_NAME}.import")
        gzTmp.delete()
        outTmp.delete()
        return try {
            onPhase(TransferPhase.DownloadingVad)
            fetchAllowlistedUnknownSize(context, TinyCatalog.VAD_URL, gzTmp, owner) { _, _ -> }
            gunzipExact(gzTmp, outTmp, TinyCatalog.VAD_EXPANDED_BYTES, owner, context)
            verifyFileSizeAndSha256(
                outTmp,
                TinyCatalog.VAD_EXPANDED_BYTES,
                TinyCatalog.VAD_EXPANDED_SHA256,
                owner,
                context
            )
            promoteFile(context, outTmp, vad)
            vad
        } finally {
            gzTmp.delete()
            outTmp.delete()
        }
    }

    private suspend fun fetchAllowlisted(
        context: Context,
        urlString: String,
        target: File,
        expectedTotalBytes: Long,
        offset: Long,
        owner: CoroutineContext,
        onBytes: (Long) -> Unit
    ) {
        var url = urlString.toHttpUrl()
        repeat(5) {
            owner.ensureActive()
            if (!url.isAllowedModelHost()) {
                throw InvalidVoiceModelException(context.getString(R.string.voice_err_blocked_host, url.host))
            }
            val req = Request.Builder()
                .url(url)
                .header("Accept-Encoding", "identity")
                .apply {
                    if (offset > 0L) header("Range", "bytes=$offset-")
                }
                .build()

            url = suspendCancellableCoroutine<HttpUrl?> { continuation ->
                val call = http.newCall(req)
                continuation.invokeOnCancellation { call.cancel() }
                continuation.resumeWith(runCatching {
                    call.execute().use { resp ->
                        if (resp.isRedirect) {
                            val loc = resp.header("Location")
                                ?: throw InvalidVoiceModelException(context.getString(R.string.voice_err_missing_redirect))
                            url.resolve(loc)
                                ?: throw InvalidVoiceModelException(context.getString(R.string.voice_err_invalid_redirect))
                        } else {
                            receiveExactResponse(context, resp, target, expectedTotalBytes, offset, owner, onBytes)
                            null
                        }
                    }
                })
            } ?: return
        }
        throw InvalidVoiceModelException(context.getString(R.string.voice_err_too_many_redirects))
    }

    private suspend fun fetchAllowlistedUnknownSize(
        context: Context,
        urlString: String,
        target: File,
        owner: CoroutineContext,
        onBytes: (Long, Long) -> Unit
    ) {
        var url = urlString.toHttpUrl()
        repeat(5) {
            owner.ensureActive()
            if (!url.isAllowedModelHost()) {
                throw InvalidVoiceModelException(context.getString(R.string.voice_err_blocked_host, url.host))
            }
            val req = Request.Builder()
                .url(url)
                .header("Accept-Encoding", "identity")
                .build()
            url = suspendCancellableCoroutine<HttpUrl?> { continuation ->
                val call = http.newCall(req)
                continuation.invokeOnCancellation { call.cancel() }
                continuation.resumeWith(runCatching {
                    call.execute().use { resp ->
                        if (resp.isRedirect) {
                            val loc = resp.header("Location")
                                ?: throw InvalidVoiceModelException(context.getString(R.string.voice_err_missing_redirect))
                            url.resolve(loc)
                                ?: throw InvalidVoiceModelException(context.getString(R.string.voice_err_invalid_redirect))
                        } else {
                            if (!resp.isSuccessful) {
                                throw IOException(context.getString(R.string.voice_err_download_http, resp.code))
                            }
                            val body = resp.body ?: throw IOException(context.getString(R.string.voice_err_empty_body))
                            val total = body.contentLength()
                            copyStreamBounded(context, body.byteStream(), target, append = false, startOffset = 0L, maxTotalBytes = MAX_MODEL_BYTES, owner = owner) { written ->
                                onBytes(written, total)
                            }
                            null
                        }
                    }
                })
            } ?: return
        }
        throw InvalidVoiceModelException(context.getString(R.string.voice_err_too_many_redirects))
    }

    private fun HttpUrl.isAllowedModelHost(): Boolean =
        isHttps && port == 443 && username.isEmpty() && password.isEmpty() && fragment == null &&
            host in ALLOWED_MODEL_HOSTS

    private fun receiveExactResponse(
        context: Context,
        resp: Response,
        target: File,
        expectedTotalBytes: Long,
        offset: Long,
        owner: CoroutineContext,
        onBytes: (Long) -> Unit
    ) {
        val start = when (resp.code) {
            200 -> 0L
            206 -> {
                val expectedRange = "bytes $offset-${expectedTotalBytes - 1}/$expectedTotalBytes"
                if (offset <= 0L || resp.header("Content-Range") != expectedRange) {
                    throw InvalidVoiceModelException(context.getString(R.string.voice_err_unexpected_range))
                }
                offset
            }
            416 -> throw InvalidVoiceModelException(context.getString(R.string.voice_err_invalid_resume_offset))
            else -> throw IOException(context.getString(R.string.voice_err_download_http, resp.code))
        }
        val body = resp.body ?: throw IOException(context.getString(R.string.voice_err_empty_body))
        if (resp.header("Content-Encoding", "identity") != "identity" ||
            (resp.code == 200 && resp.header("Content-Range") != null) ||
            (body.contentLength() != -1L && body.contentLength() != expectedTotalBytes - start)
        ) {
            throw InvalidVoiceModelException(context.getString(R.string.voice_err_mismatched_headers))
        }
        copyStreamBounded(
            context = context,
            input = body.byteStream(),
            target = target,
            append = start > 0L,
            startOffset = start,
            maxTotalBytes = expectedTotalBytes,
            owner = owner,
            onBytes = onBytes
        )
        if (target.length() < expectedTotalBytes) {
            throw IOException(context.getString(R.string.voice_err_incomplete_download, target.length(), expectedTotalBytes))
        }
    }

    private fun copyStreamBounded(
        context: Context,
        input: InputStream,
        target: File,
        append: Boolean,
        startOffset: Long,
        maxTotalBytes: Long,
        owner: CoroutineContext,
        onBytes: (Long) -> Unit
    ) {
        owner.ensureActive()
        FileOutputStream(target, append).use { output ->
            val buf = ByteArray(128 * 1024)
            var total = startOffset
            while (true) {
                onBytes(total)
                owner.ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                if (n == 0) continue
                if (total + n > maxTotalBytes) {
                    throw InvalidVoiceModelException(context.getString(R.string.voice_err_stream_overflow))
                }
                output.write(buf, 0, n)
                total += n
            }
            output.fd.sync()
        }
    }

    internal fun gunzipExact(
        gzFile: File,
        outFile: File,
        expectedExpandedBytes: Long,
        owner: CoroutineContext,
        context: Context? = null
    ) {
        owner.ensureActive()
        try {
            GZIPInputStream(FileInputStream(gzFile), 64 * 1024).use { gz ->
                FileOutputStream(outFile).use { out ->
                    val buf = ByteArray(128 * 1024)
                    var total = 0L
                    while (true) {
                        owner.ensureActive()
                        val n = gz.read(buf)
                        if (n < 0) break
                        if (total + n > expectedExpandedBytes) {
                            throw InvalidVoiceModelException(
                                context?.getString(R.string.voice_err_decompressed_larger)
                                    ?: "Decompressed file larger than expected"
                            )
                        }
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.fd.sync()
                    if (total != expectedExpandedBytes) {
                        throw InvalidVoiceModelException(
                            context?.getString(R.string.voice_err_decompressed_size_mismatch, total, expectedExpandedBytes)
                                ?: "Decompressed size $total != $expectedExpandedBytes"
                        )
                    }
                }
            }
        } catch (e: EOFException) {
            throw InvalidVoiceModelException(
                context?.getString(R.string.voice_err_truncated_gzip) ?: "Truncated gzip archive"
            ).apply { initCause(e) }
        }
    }

    private fun gunzipBounded(context: Context, gzFile: File, outFile: File, maxBytes: Long, owner: CoroutineContext) {
        owner.ensureActive()
        try {
            GZIPInputStream(FileInputStream(gzFile), 64 * 1024).use { gz ->
                FileOutputStream(outFile).use { out ->
                    val buf = ByteArray(128 * 1024)
                    var total = 0L
                    while (true) {
                        owner.ensureActive()
                        val n = gz.read(buf)
                        if (n < 0) break
                        if (total + n > maxBytes) {
                            throw InvalidVoiceModelException(context.getString(R.string.voice_err_decompressed_max))
                        }
                        out.write(buf, 0, n)
                        total += n
                    }
                    out.fd.sync()
                }
            }
        } catch (e: EOFException) {
            throw InvalidVoiceModelException(context.getString(R.string.voice_err_truncated_gzip)).apply { initCause(e) }
        }
    }

    internal fun verifyFileSizeAndSha256(
        file: File,
        expectedBytes: Long,
        expectedSha256: String,
        owner: CoroutineContext,
        context: Context? = null
    ) {
        if (!file.isFile || file.length() != expectedBytes) {
            throw InvalidVoiceModelException(
                context?.getString(R.string.voice_err_file_size_mismatch, file.length(), expectedBytes)
                    ?: "File size ${file.length()} != expected $expectedBytes"
            )
        }
        val actual = computeSha256(file, owner)
        if (!actual.equals(expectedSha256, ignoreCase = true)) {
            throw InvalidVoiceModelException(
                context?.getString(R.string.voice_err_sha_mismatch, actual, expectedSha256)
                    ?: "SHA-256 mismatch ($actual != $expectedSha256)"
            )
        }
    }

    internal fun computeSha256(file: File, owner: CoroutineContext): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(128 * 1024)
        FileInputStream(file).use { input ->
            while (true) {
                owner.ensureActive()
                val n = input.read(buf)
                if (n < 0) break
                if (n > 0) digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private suspend fun copyUriCancellable(
        context: Context,
        uri: Uri,
        dest: File,
        owner: CoroutineContext
    ) {
        suspendCancellableCoroutine<Unit> { continuation ->
            val signal = CancellationSignal()
            val streamRef = AtomicReference<InputStream?>()
            continuation.invokeOnCancellation {
                signal.cancel()
                runCatching { streamRef.get()?.close() }
            }
            continuation.resumeWith(runCatching {
                val pfd = context.contentResolver.openAssetFileDescriptor(uri, "r", signal)
                    ?: throw IOException(context.getString(R.string.voice_err_open_selected_file))
                pfd.use { afd ->
                    afd.createInputStream().use { input ->
                        streamRef.set(input)
                        copyStreamBounded(
                            context = context,
                            input = input,
                            target = dest,
                            append = false,
                            startOffset = 0L,
                            maxTotalBytes = MAX_MODEL_BYTES,
                            owner = owner,
                            onBytes = {}
                        )
                    }
                }
            })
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

    private fun promoteFile(context: Context, tmp: File, dest: File) {
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) {
            throw IOException(context.getString(R.string.voice_err_install_failed, dest.name))
        }
    }

    private const val MAX_MODEL_BYTES = 128L * 1024 * 1024
}
