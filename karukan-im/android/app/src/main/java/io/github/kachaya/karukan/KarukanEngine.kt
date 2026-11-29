package io.github.kachaya.karukan

import android.content.Context
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream

/**
 * Karukan IME のアセットファイル (GGUFモデル、Tokenizer、システム辞書 dict.tgz 等)
 * の非同期展開・準備を行うヘルパーオブジェクトです。
 */
object EngineAssetPreparer {

    private const val TAG = "EngineAssetPreparer"
    private const val SYSTEM_DICT_TGZ_NAME = "dict.tgz"
    private const val SYSTEM_DICT_FILE_NAME = "dict.bin"
    private const val USER_DICTS_DIR = "user_dicts"

    private val assetCopyLock = Any()

    @JvmStatic
    @JvmOverloads
    fun prepareSystemDictAsset(
        context: Context,
        forceOverwrite: Boolean = false,
        onProgress: ((progressText: String, percent: Int) -> Unit)? = null
    ): String? {
        val targetFile = File(context.filesDir, SYSTEM_DICT_FILE_NAME)
        if (!forceOverwrite && targetFile.exists() && targetFile.length() > 0) {
            return targetFile.absolutePath
        }

        synchronized(assetCopyLock) {
            if (!forceOverwrite && targetFile.exists() && targetFile.length() > 0) {
                return targetFile.absolutePath
            }

            return try {
                val assetList = context.assets.list("") ?: emptyArray()
                if (assetList.contains(SYSTEM_DICT_TGZ_NAME)) {
                    extractTarGzAsset(context, SYSTEM_DICT_TGZ_NAME, context.filesDir, onProgress)
                } else if (assetList.contains(SYSTEM_DICT_FILE_NAME)) {
                    prepareAssetFile(context, SYSTEM_DICT_FILE_NAME)
                }
                if (targetFile.exists() && targetFile.length() > 0) targetFile.absolutePath else null
            } catch (e: Exception) {
                Log.e(TAG, "Failed to prepare system dict asset", e)
                null
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun prepareAssetFile(
        context: Context,
        fileName: String,
        onProgress: ((progressText: String, percent: Int) -> Unit)? = null
    ): String? {
        val targetFile = File(context.filesDir, fileName)
        if (targetFile.exists() && targetFile.length() > 0) {
            return targetFile.absolutePath
        }

        synchronized(assetCopyLock) {
            if (targetFile.exists() && targetFile.length() > 0) {
                return targetFile.absolutePath
            }

            val tempFile = File(context.filesDir, "$fileName.tmp")
            return try {
                val totalSize = try {
                    context.assets.openFd(fileName).use { it.length }
                } catch (_: Exception) {
                    try {
                        context.assets.open(fileName).use { it.available().toLong() }
                    } catch (_: Exception) {
                        -1L
                    }
                }

                context.assets.open(fileName).use { input ->
                    FileOutputStream(tempFile).use { output ->
                        copyStreamWithProgress(
                            input = input,
                            output = output,
                            totalBytes = totalSize,
                            label = "コピー中 ($fileName)",
                            onProgress = onProgress
                        )
                    }
                }
                if (tempFile.renameTo(targetFile)) {
                    targetFile.absolutePath
                } else if (targetFile.exists() && targetFile.length() > 0) {
                    targetFile.absolutePath
                } else {
                    null
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to prepare asset file: $fileName", e)
                if (tempFile.exists()) tempFile.delete()
                if (targetFile.exists() && targetFile.length() == 0L) targetFile.delete()
                null
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun prepareUserDictAssets(
        context: Context,
        forceOverwrite: Boolean = false,
        onProgress: ((progressText: String, percent: Int) -> Unit)? = null
    ) {
        val userDictDir = File(context.filesDir, USER_DICTS_DIR)
        if (!userDictDir.exists()) {
            userDictDir.mkdirs()
        }

        try {
            val list = context.assets.list(USER_DICTS_DIR) ?: emptyArray()
            for (fileName in list) {
                val assetPath = "$USER_DICTS_DIR/$fileName"
                val isTgz = fileName.endsWith(".tgz") || fileName.endsWith(".tar.gz")
                val isGzip = fileName.endsWith(".gz") && !isTgz

                if (isTgz) {
                    val targetFileName = "dict.bin"
                    val targetFile = File(userDictDir, targetFileName)
                    val disabledFile = File(userDictDir, "$targetFileName.disabled")

                    if (!forceOverwrite && ((targetFile.exists() && targetFile.length() > 0) || disabledFile.exists())) {
                        continue
                    }

                    try {
                        extractTarGzAsset(context, assetPath, userDictDir, onProgress)
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to extract tgz user dict asset $fileName", e)
                    }
                } else {
                    val targetFileName = if (isGzip) fileName.removeSuffix(".gz") else fileName
                    val targetFile = File(userDictDir, targetFileName)
                    val disabledFile = File(userDictDir, "$targetFileName.disabled")

                    if (!forceOverwrite && ((targetFile.exists() && targetFile.length() > 0) || disabledFile.exists())) {
                        continue
                    }

                    try {
                        context.assets.open(assetPath).use { rawInput ->
                            val input = if (isGzip) GZIPInputStream(rawInput) else rawInput
                            FileOutputStream(targetFile).use { output ->
                                input.copyTo(output)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Failed to copy user dict asset $fileName", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "No user_dicts in assets or error listing user dict assets: ${e.message}")
        }
    }

    private fun extractTarGzAsset(
        context: Context,
        assetPath: String,
        targetDir: File,
        onProgress: ((progressText: String, percent: Int) -> Unit)? = null
    ) {
        context.assets.open(assetPath).use { rawIn ->
            GZIPInputStream(rawIn).use { gzipIn ->
                TarArchiveInputStream(gzipIn).use { tarIn ->
                    var entry = tarIn.nextEntry
                    while (entry != null) {
                        if (!entry.isDirectory) {
                            val fileName = File(entry.name).name
                            if (fileName == "dict.bin") {
                                val outputFile = File(targetDir, fileName)
                                val tempFile = File(targetDir, "$fileName.tmp")
                                try {
                                    val totalSize = entry.size
                                    FileOutputStream(tempFile).use { output ->
                                        copyStreamWithProgress(tarIn, output, totalSize, "展開中", onProgress)
                                    }
                                    if (outputFile.exists()) outputFile.delete()
                                    tempFile.renameTo(outputFile)
                                } catch (e: Exception) {
                                    if (tempFile.exists()) tempFile.delete()
                                    throw e
                                }
                            }
                        }
                        entry = tarIn.nextEntry
                    }
                }
            }
        }
    }

    private fun copyStreamWithProgress(
        input: InputStream,
        output: FileOutputStream,
        totalBytes: Long,
        label: String = "展開中",
        onProgress: ((progressText: String, percent: Int) -> Unit)? = null
    ) {
        val buffer = ByteArray(65536)
        var written = 0L
        var lastReportTime = 0L

        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            output.write(buffer, 0, read)
            written += read

            val now = System.currentTimeMillis()
            if (now - lastReportTime > 100 || (totalBytes > 0 && written == totalBytes)) {
                lastReportTime = now
                if (totalBytes > 0) {
                    val percent = ((written * 100) / totalBytes).toInt().coerceIn(0, 95)
                    val text = "$label: ${DictUtils.formatFileSize(written)} / ${DictUtils.formatFileSize(totalBytes)} (${percent}%)"
                    onProgress?.invoke(text, percent)
                }
            }
        }
    }
}

// -------------------------------------------------------------------------------------------------
// Region: Data Structures & Callbacks
// -------------------------------------------------------------------------------------------------

data class LearningItem(
    val reading: String,
    val surface: String,
    val count: Int = 1,
    val timestamp: Long = 0L
)

data class PresetDictItem(
    val file: File,
    val name: String,
    val isEnabled: Boolean,
    val sizeBytes: Long
)

data class DictEntryItem(
    val reading: String,
    val surface: String,
    val pos: String = "",
    val comment: String = ""
)

fun interface DictLoadProgressListener {
    fun onProgress(message: String, percent: Int)
}

// -------------------------------------------------------------------------------------------------
// Region: IPC Data Models
// -------------------------------------------------------------------------------------------------

data class IpcPreeditAttribute(
    val start: Int,
    val end: Int,
    val attrType: String
)

data class IpcCandidate(
    val text: String,
    val reading: String? = null,
    val description: String? = null
)

sealed class IpcAction {
    data class UpdatePreedit(
        val text: String,
        val caret: Int,
        val attributes: List<IpcPreeditAttribute>
    ) : IpcAction()

    data class ShowCandidates(
        val candidates: List<IpcCandidate>,
        val cursor: Int
    ) : IpcAction()

    object HideCandidates : IpcAction()
    data class Commit(val text: String) : IpcAction()
    data class UpdateAuxText(val text: String) : IpcAction()
    object HideAuxText : IpcAction()
}

sealed class IpcResponse {
    data class Ack(
        val isEmpty: Boolean,
        val preeditText: String
    ) : IpcResponse()

    data class EngineResult(
        val consumed: Boolean,
        val actions: List<IpcAction>,
        val isEmpty: Boolean,
        val preeditText: String
    ) : IpcResponse()

    data class Error(val message: String) : IpcResponse()
}

sealed class IpcRequest {
    object Init : IpcRequest()
    data class ProcessKey(
        val keysym: Int,
        val modifiers: IpcKeyModifiers = IpcKeyModifiers(),
        val isPress: Boolean = true
    ) : IpcRequest()
    object Commit : IpcRequest()
    object Reset : IpcRequest()
    data class SetSurroundingContext(
        val left: String,
        val right: String
    ) : IpcRequest()
    object SaveLearning : IpcRequest()
    object ReloadSettings : IpcRequest()
    object ReloadLearning : IpcRequest()
    object Shutdown : IpcRequest()

    fun toJson(): String {
        val obj = JSONObject()
        when (this) {
            Init -> obj.put("Init", JSONObject.NULL)
            is ProcessKey -> {
                val pk = JSONObject().apply {
                    put("keysym", keysym)
                    put("modifiers", JSONObject().apply {
                        put("shift_key", modifiers.shiftKey)
                        put("control_key", modifiers.controlKey)
                        put("alt_key", modifiers.altKey)
                        put("super_key", modifiers.superKey)
                    })
                    put("is_press", isPress)
                }
                obj.put("ProcessKey", pk)
            }
            Commit -> obj.put("Commit", JSONObject.NULL)
            Reset -> obj.put("Reset", JSONObject.NULL)
            is SetSurroundingContext -> {
                val sc = JSONObject().apply {
                    put("left", left)
                    put("right", right)
                }
                obj.put("SetSurroundingContext", sc)
            }
            SaveLearning -> obj.put("SaveLearning", JSONObject.NULL)
            ReloadSettings -> obj.put("ReloadSettings", JSONObject.NULL)
            ReloadLearning -> obj.put("ReloadLearning", JSONObject.NULL)
            Shutdown -> obj.put("Shutdown", JSONObject.NULL)
        }
        return obj.toString()
    }
}

/**
 * karukan AI かな漢字変換エンジンの JNI IPC ブリッジクラス
 */
class KarukanEngine(private val context: Context) {

    private var isLoaded = false
    private val executor = Executors.newSingleThreadExecutor()
    private val fileIoExecutor = Executors.newSingleThreadExecutor()
    private var learningCache: MutableList<LearningItem>? = null
    private val learningLock = Any()

    private var currentLoadedModelName: String? = null
    private val userDictFileManager = UserDictFileManager(context)

    companion object {
        private const val TAG = "KarukanEngine"
        private const val DEFAULT_MODEL_NAME = "jinen-v2-xsmall-Q8_0.gguf"
        private const val TOKENIZER_NAME = "tokenizer.json"
        private const val SYSTEM_DICT_FILE_NAME = "dict.bin"
        private const val LEARNING_HISTORY_FILE = "learning_history.txt"

        private val globalModelLock = Any()

        @JvmStatic
        @JvmOverloads
        fun prepareSystemDictAsset(
            context: Context,
            forceOverwrite: Boolean = false,
            onProgress: ((progressText: String, percent: Int) -> Unit)? = null
        ): String? = EngineAssetPreparer.prepareSystemDictAsset(context, forceOverwrite, onProgress)

        @JvmStatic
        @JvmOverloads
        fun prepareAssetFile(
            context: Context,
            fileName: String,
            onProgress: ((progressText: String, percent: Int) -> Unit)? = null
        ): String? = EngineAssetPreparer.prepareAssetFile(context, fileName, onProgress)

        @JvmStatic
        @JvmOverloads
        fun prepareUserDictAssets(
            context: Context,
            forceOverwrite: Boolean = false,
            onProgress: ((progressText: String, percent: Int) -> Unit)? = null
        ) = EngineAssetPreparer.prepareUserDictAssets(context, forceOverwrite, onProgress)

        private var isLibraryLoaded = false

        init {
            try {
                try {
                    System.loadLibrary("c++_shared")
                } catch (e: UnsatisfiedLinkError) {
                    Log.w(TAG, "c++_shared library load skipped or not needed: ${e.message}")
                }
                System.loadLibrary("karukan_android")
                isLibraryLoaded = true
            } catch (e: Throwable) {
                Log.e(TAG, "Failed to load native library karukan_android", e)
            }
        }

        fun calculateOptimalNThreads(): Int {
            val processors = Runtime.getRuntime().availableProcessors()
            return when {
                processors >= 8 -> 4
                processors >= 4 -> 3
                else -> maxOf(1, processors - 1)
            }
        }


    }

    // ---------------------------------------------------------------------------------------------
    // Region: Model Switching & Progress
    // ---------------------------------------------------------------------------------------------

    fun interface OnEngineLoadProgressListener {
        fun onProgress(message: String, percent: Int)
    }

    @Volatile
    var loadProgressListener: OnEngineLoadProgressListener? = null

    @Volatile
    var currentLoadStatus: String = ""
        private set

    @Volatile
    var currentLoadPercent: Int = 100
        private set

    @Volatile
    var isPreparing: Boolean = false
        private set

    private val mainHandler = Handler(Looper.getMainLooper())

    private fun reportLoadProgress(msg: String, percent: Int) {
        currentLoadStatus = msg
        currentLoadPercent = percent
        mainHandler.post {
            loadProgressListener?.onProgress(msg, percent)
        }
    }

    init {
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context)
        val initialModel = prefs.getString("pref_model_name", DEFAULT_MODEL_NAME) ?: DEFAULT_MODEL_NAME
        switchModel(initialModel)
    }

    @JvmOverloads
    fun switchModel(modelName: String, onProgress: ((message: String, percent: Int) -> Unit)? = null) {
        val targetModelName = modelName.ifEmpty { DEFAULT_MODEL_NAME }
        if (currentLoadedModelName == targetModelName && isLoaded) {
            reportLoadProgress("準備完了", 100)
            onProgress?.invoke("準備完了", 100)
            return
        }

        isPreparing = true
        executor.execute {
            synchronized(globalModelLock) {
                fun report(msg: String, percent: Int) {
                    reportLoadProgress(msg, percent)
                    onProgress?.invoke(msg, percent)
                }

                try {
                    if (!isLibraryLoaded) {
                        Log.e(TAG, "Cannot initialize native model: libkarukan_android.so is not loaded")
                        isPreparing = false
                        return@execute
                    }

                    report("Tokenizer 準備中...", 5)
                    prepareAssetFile(context, TOKENIZER_NAME) { text, subPercent ->
                        val overall = 5 + (subPercent * 5 / 100)
                        report(text, overall)
                    }

                    report("モデルファイル準備中...", 10)
                    val modelPath = prepareAssetFile(context, targetModelName) { text, subPercent ->
                        val overall = 10 + (subPercent * 60 / 100)
                        report(text, overall)
                    }

                    if (modelPath != null) {
                        report("モデル初期化中...", 70)
                        val success = nativeInit(modelPath)
                        isLoaded = success
                        if (isLoaded) {
                            currentLoadedModelName = targetModelName
                            report("システム辞書ロード中...", 80)
                            loadSystemDict { progressText, subPercent ->
                                val overall = 80 + (subPercent * 10 / 100)
                                report(progressText, overall)
                            }
                            report("ユーザー辞書ロード中...", 90)
                            loadUserDicts { progressText, subPercent ->
                                val overall = 90 + (subPercent * 5 / 100)
                                report(progressText, overall)
                            }
                            report("エンジンウォームアップ中...", 95)
                            try {
                                nativeProcessKey(keysym = 0x0061, shift = false, ctrl = false, alt = false, superKey = false, isPress = true)
                                nativeResetEngine()
                            } catch (e: Throwable) {
                                Log.w(TAG, "Engine warmup failed", e)
                            }
                            isPreparing = false
                            report("準備完了", 100)
                        } else {
                            Log.e(TAG, "KarukanEngine nativeInit failed for $targetModelName")
                            isPreparing = false
                            report("モデル初期化失敗", 100)
                        }
                    } else {
                        Log.e(TAG, "Model file preparation failed ($targetModelName)")
                        isPreparing = false
                        report("モデルファイル準備失敗", 100)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error switching model to $targetModelName", e)
                    isPreparing = false
                    report("モデル設定エラー", 100)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Region: System & User Dictionary Management Delegation
    // ---------------------------------------------------------------------------------------------

    fun getSystemDictFile(): File {
        return File(context.filesDir, SYSTEM_DICT_FILE_NAME)
    }

    fun loadSystemDict(onProgress: ((progressText: String, percent: Int) -> Unit)? = null) {
        if (!isLibraryLoaded) return
        try {
            prepareSystemDictAsset(context, false) { progressText, percent ->
                onProgress?.invoke(progressText, percent / 2)
            }
            val systemDictFile = getSystemDictFile()
            if (systemDictFile.exists() && systemDictFile.length() > 0) {
                val nativeListener = DictLoadProgressListener { message, percent ->
                    val totalPercent = 50 + (percent / 2)
                    onProgress?.invoke(message, totalPercent)
                }
                nativeLoadSystemDict(systemDictFile.absolutePath, nativeListener)
            } else {
                Log.w(TAG, "System dict file does not exist: ${systemDictFile.absolutePath}")
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error loading system dict", e)
        }
    }

    fun getUserDictDir(): File {
        return userDictFileManager.getUserDictDir()
    }

    fun getLearningHistoryFile(): File {
        return File(getUserDictDir(), LEARNING_HISTORY_FILE)
    }

    fun getLearningEntries(): List<LearningItem> {
        synchronized(learningLock) {
            if (learningCache == null) {
                learningCache = loadLearningEntriesFromFile().toMutableList()
            }
            return learningCache!!.toList()
        }
    }

    private fun loadLearningEntriesFromFile(): List<LearningItem> {
        val file = getLearningHistoryFile()
        if (!file.exists()) return emptyList()

        val list = mutableListOf<LearningItem>()
        try {
            file.forEachLine(Charsets.UTF_8) { line ->
                val trimmed = line.trim()
                if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                    val parts = trimmed.split("\t")
                    if (parts.size >= 2) {
                        val reading = parts[0].trim()
                        val surface = parts[1].trim()
                        val count = if (parts.size >= 3) parts[2].trim().toIntOrNull() ?: 1 else 1
                        val timestamp = if (parts.size >= 4) parts[3].trim().toLongOrNull() ?: 0L else 0L
                        if (reading.isNotEmpty() && surface.isNotEmpty()) {
                            list.add(LearningItem(reading, surface, count, timestamp))
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error reading learning entries from file", e)
        }
        return list
    }

    private fun saveLearningEntriesToFile(entries: List<LearningItem>) {
        val file = getLearningHistoryFile()
        try {
            file.printWriter(Charsets.UTF_8).use { writer ->
                writer.println("# karukan 学習履歴データ (TSV形式)")
                for (item in entries) {
                    writer.println("${item.reading}\t${item.surface}\t${item.count}\t${item.timestamp}")
                }
            }
            saveLearning()
        } catch (e: Exception) {
            Log.e(TAG, "Error writing learning entries to file", e)
        }
    }

    fun removeLearningEntry(reading: String, surface: String) {
        val r = reading.trim()
        val s = surface.trim()
        synchronized(learningLock) {
            val list = getLearningEntries().toMutableList()
            list.removeAll { it.reading == r && it.surface == s }
            learningCache = list
            fileIoExecutor.execute {
                saveLearningEntriesToFile(list)
            }
        }
    }

    fun recordLearning(reading: String, surface: String) {
        val r = reading.trim()
        val s = surface.trim()
        if (r.isEmpty() || s.isEmpty()) return
        synchronized(learningLock) {
            val list = getLearningEntries().toMutableList()
            val index = list.indexOfFirst { it.reading == r && it.surface == s }
            if (index >= 0) {
                val existing = list.removeAt(index)
                list.add(0, LearningItem(r, s, existing.count + 1, System.currentTimeMillis()))
            } else {
                list.add(0, LearningItem(r, s, 1, System.currentTimeMillis()))
            }
            learningCache = list
            fileIoExecutor.execute {
                saveLearningEntriesToFile(list)
            }
        }
    }

    fun clearLearning() {
        synchronized(learningLock) {
            learningCache = mutableListOf()
            fileIoExecutor.execute {
                try {
                    val file = getLearningHistoryFile()
                    if (file.exists()) {
                        file.delete()
                    }
                    saveLearning()
                } catch (e: Exception) {
                    Log.e(TAG, "Error deleting learning history file", e)
                }
            }
        }
    }

    fun backupLearningToStream(outputStream: OutputStream) {
        val sourceFile = getLearningHistoryFile()
        if (sourceFile.exists()) {
            sourceFile.inputStream().use { input ->
                input.copyTo(outputStream)
            }
        } else {
            outputStream.write("# karukan 学習履歴データ (TSV形式)\n".toByteArray(Charsets.UTF_8))
        }
    }

    fun restoreLearningFromStream(inputStream: InputStream): Boolean {
        return try {
            val destFile = getLearningHistoryFile()
            destFile.outputStream().use { output ->
                inputStream.copyTo(output)
            }
            synchronized(learningLock) {
                learningCache = null
            }
            saveLearning()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error restoring learning history stream", e)
            false
        }
    }

    fun loadUserDicts(onProgress: ((progressText: String, percent: Int) -> Unit)? = null) {
        if (!isLibraryLoaded) return
        try {
            prepareUserDictAssets(context, false) { progressText, percent ->
                onProgress?.invoke(progressText, percent / 2)
            }
            val dir = getUserDictDir()
            val nativeListener = DictLoadProgressListener { message, percent ->
                val totalPercent = 50 + (percent / 2)
                onProgress?.invoke(message, totalPercent)
            }
            nativeLoadUserDicts(dir.absolutePath, nativeListener)

            onProgress?.invoke("ロード完了", 100)
        } catch (e: Throwable) {
            Log.e(TAG, "Error loading user dicts", e)
        }
    }

    fun getEntriesFromDictFile(file: File): List<DictEntryItem> =
        userDictFileManager.getEntriesFromDictFile(file)

    fun addEntryToDictFile(
        file: File,
        reading: String,
        surface: String,
        pos: String = "",
        comment: String = ""
    ): Boolean = userDictFileManager.addEntryToDictFile(file, reading, surface, pos, comment) {
        loadUserDicts()
    }

    fun removeEntryFromDictFile(file: File, reading: String, surface: String): Boolean =
        userDictFileManager.removeEntryFromDictFile(file, reading, surface) {
            loadUserDicts()
        }

    fun updateEntryInDictFile(
        file: File,
        oldReading: String,
        oldSurface: String,
        newReading: String,
        newSurface: String
    ): Boolean = userDictFileManager.updateEntryInDictFile(file, oldReading, oldSurface, newReading, newSurface) {
        loadUserDicts()
    }

    fun importDictFile(inputStream: InputStream, fileName: String, onProgress: ((progressText: String, percent: Int) -> Unit)? = null): Boolean =
        userDictFileManager.importDictFile(inputStream, fileName) { _, _ ->
            loadUserDicts(onProgress)
        }

    fun getPresetDictItems(): List<PresetDictItem> =
        userDictFileManager.getPresetDictItems()

    fun togglePresetDict(item: PresetDictItem, enable: Boolean, onProgress: ((progressText: String, percent: Int) -> Unit)? = null): Boolean =
        userDictFileManager.togglePresetDict(item, enable) { progressText, percent ->
            loadUserDicts(onProgress)
        }

    fun deletePresetDict(item: PresetDictItem, onProgress: ((progressText: String, percent: Int) -> Unit)? = null): Boolean =
        userDictFileManager.deletePresetDict(item) { progressText, percent ->
            loadUserDicts(onProgress)
        }

    // ---------------------------------------------------------------------------------------------
    // Region: IPC Native Operations & Methods
    // ---------------------------------------------------------------------------------------------

    fun processKey(
        keysym: Int,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        superKey: Boolean = false,
        isPress: Boolean = true
    ): IpcResponse {
        if (!isLibraryLoaded || !isLoaded) return IpcResponse.Error("Engine not ready")
        return try {
            nativeProcessKey(keysym, shift, ctrl, alt, superKey, isPress)
        } catch (e: Throwable) {
            Log.e(TAG, "Error in processKey: keysym=0x${keysym.toString(16)}", e)
            IpcResponse.Error(e.message ?: "Native error")
        }
    }

    suspend fun processKeyAsync(
        keysym: Int,
        shift: Boolean = false,
        ctrl: Boolean = false,
        alt: Boolean = false,
        superKey: Boolean = false,
        isPress: Boolean = true
    ): IpcResponse = withContext(Dispatchers.Default) {
        processKey(keysym, shift, ctrl, alt, superKey, isPress)
    }

    fun processRequest(request: IpcRequest): IpcResponse {
        if (!isLibraryLoaded || !isLoaded) return IpcResponse.Error("Engine not ready")
        return try {
            nativeProcessRequest(request.toJson())
        } catch (e: Throwable) {
            Log.e(TAG, "Error in processRequest", e)
            IpcResponse.Error(e.message ?: "Native error")
        }
    }

    fun commit(): IpcResponse {
        if (!isLibraryLoaded || !isLoaded) return IpcResponse.Error("Engine not ready")
        return try {
            nativeCommit()
        } catch (e: Throwable) {
            Log.e(TAG, "Error in commit", e)
            IpcResponse.Error(e.message ?: "Native error")
        }
    }

    fun resetEngine() {
        if (!isLibraryLoaded) return
        try {
            nativeResetEngine()
        } catch (e: Throwable) {
            Log.e(TAG, "Error resetting engine", e)
        }
    }

    fun setSurroundingContext(left: String, right: String) {
        if (!isLibraryLoaded) return
        try {
            nativeSetSurroundingContext(left, right)
        } catch (e: Throwable) {
            Log.e(TAG, "Error setting surrounding context", e)
        }
    }

    fun saveLearning() {
        if (!isLibraryLoaded) return
        try {
            nativeSaveLearning()
        } catch (e: Throwable) {
            Log.e(TAG, "Error saving learning", e)
        }
    }

    fun getModelName(): String {
        if (!isLibraryLoaded) return ""
        return try {
            nativeGetModelName()
        } catch (e: Throwable) {
            ""
        }
    }

    fun toHankakuKatakana(input: String): String =
        TextTransformUtils.toHankakuKatakanaFallback(input)

    fun toZenkakuAlphanumeric(input: String): String =
        TextTransformUtils.toZenkakuAlphanumericFallback(input)

    fun getEmojiCategories(): Map<String, List<String>> {
        val categories = LinkedHashMap<String, List<String>>()
        val paint = Paint()
        try {
            context.assets.open("emoji_categories.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val parts = line.split("=", limit = 2)
                    if (parts.size == 2) {
                        val name = parts[0].trim()
                        val emojis = parts[1].split(",")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() && paint.hasGlyph(it) }
                        if (emojis.isNotEmpty()) {
                            categories[name] = emojis
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error loading emoji categories", e)
        }
        return categories
    }

    fun calculateOptimalNThreads(): Int = Companion.calculateOptimalNThreads()

    fun updateEngineConfig(settings: KarukanSettings) {
        if (!isLibraryLoaded) return
        if (settings.modelName.isNotEmpty() && settings.modelName != currentLoadedModelName && !isPreparing) {
            switchModel(settings.modelName)
        }
        try {
            nativeUpdateEngineConfig(
                nThreads = settings.nThreads,
                strategy = settings.strategy,
                maxLatencyMs = settings.maxLatencyMs,
                chunkChars = settings.chunkChars,
                chunkSymbols = settings.chunkSymbols,
                chunkDigits = settings.chunkDigits,
                chunkAlphabets = settings.chunkAlphabets,
                beamWidth = settings.beamWidth,
                beamChars = settings.beamChars,
                persona = settings.persona,
                contextChars = settings.contextChars,
                useContext = settings.useContext,
                punctuation = settings.punctuationStyle,
                bracket = settings.bracketStyle,
                slash = settings.slashStyle,
                space = settings.spaceStyle,
                kanaSymbolWidth = settings.kanaSymbolWidth,
                asciiSymbolWidth = settings.asciiWidth,
                digitWidth = settings.digitWidth,
                maxLearningEntries = settings.maxLearningEntries,
                maxLearningSurfaceChars = settings.maxLearningSurfaceChars,
                isLearningEnabled = settings.isLearningEnabled,
                isDateConversionEnabled = settings.isDateConversionEnabled
            )
            nativeSetDateConfigJson(settings.dateConfigJson)
        } catch (e: Throwable) {
            Log.e(TAG, "Error updating engine config", e)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Region: External Native Function Declarations
    // ---------------------------------------------------------------------------------------------

    @Suppress("JniMissingFunction")
    private external fun nativeInit(modelPath: String): Boolean

    @Suppress("JniMissingFunction")
    private external fun nativeLoadSystemDict(dictPath: String, listener: DictLoadProgressListener? = null): Boolean

    @Suppress("JniMissingFunction")
    private external fun nativeLoadUserDicts(dictDirPath: String, listener: DictLoadProgressListener? = null): Boolean

    @Suppress("JniMissingFunction")
    private external fun nativeUpdateEngineConfig(
        nThreads: Int,
        strategy: String,
        maxLatencyMs: Int,
        chunkChars: Int,
        chunkSymbols: Int,
        chunkDigits: Int,
        chunkAlphabets: Int,
        beamWidth: Int,
        beamChars: Int,
        persona: String,
        contextChars: Int,
        useContext: Boolean,
        punctuation: String,
        bracket: String,
        slash: String,
        space: String,
        kanaSymbolWidth: String,
        asciiSymbolWidth: String,
        digitWidth: String,
        maxLearningEntries: Int,
        maxLearningSurfaceChars: Int,
        isLearningEnabled: Boolean,
        isDateConversionEnabled: Boolean
    )

    @Suppress("JniMissingFunction")
    private external fun nativeSetDateConfigJson(json: String)

    @Suppress("JniMissingFunction")
    private external fun nativeProcessRequest(requestJson: String): IpcResponse

    @Suppress("JniMissingFunction")
    private external fun nativeProcessKey(
        keysym: Int,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
        superKey: Boolean,
        isPress: Boolean
    ): IpcResponse

    @Suppress("JniMissingFunction")
    private external fun nativeGetModelName(): String

    @Suppress("JniMissingFunction")
    private external fun nativeCommit(): IpcResponse

    @Suppress("JniMissingFunction")
    private external fun nativeResetEngine()

    @Suppress("JniMissingFunction")
    private external fun nativeSetSurroundingContext(left: String, right: String)

    @Suppress("JniMissingFunction")
    private external fun nativeSaveLearning()
}
