package com.circuitlab.app.common

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.RandomAccessFile
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 全局崩溃日志：把未捕获异常（及主动记录的非致命异常）追加写入
 * `filesDir/crash.log`，供设置页查看/清空、用户回传排查闪退。
 *
 * 接线方式（设置页）：
 * - 查看：`val text = CrashLog.read(context)`（无日志返回空串；默认只读尾部
 *   [DEFAULT_READ_CHARS] 字符，避免大文本卡 UI，可传 maxChars 调整）。
 * - 是否有日志：`CrashLog.hasLog(context)`。
 * - 清空：`CrashLog.clear(context)`（返回是否成功）。
 * - 安装：MainActivity.onCreate 最开头 `CrashLog.install(this)`（幂等）。
 * - 记录已捕获的降级异常：`CrashLog.record(context, "标签", throwable)`。
 *
 * 所有函数内部吞异常，绝不因日志本身再崩；文件与单条记录均有大小上限，
 * 超限时先截断旧内容，防止 crash.log 无限膨胀。
 */
object CrashLog {

    const val FILE_NAME = "crash.log"
    const val DEFAULT_READ_CHARS = 20_000

    /** 文件总上限：超过则写入前清空旧内容，只保留最新记录。 */
    private const val MAX_FILE_BYTES = 512L * 1024L

    /** 单条记录上限（堆栈截断），防止超长堆栈/消息撑爆文件。 */
    private const val MAX_ENTRY_CHARS = 64 * 1024

    @Volatile
    private var installed = false

    private val lock = Any()

    /**
     * 安装全局 UncaughtExceptionHandler：先写日志，再交回原 handler
     * （系统默认 handler 负责弹崩溃框/杀进程，行为与未安装时一致）。
     * 幂等：重复调用不重复包装，避免 handler 链套娃。
     */
    fun install(context: Context) {
        if (installed) return
        synchronized(lock) {
            if (installed) return
            val file = runCatching { File(context.applicationContext.filesDir, FILE_NAME) }
                .getOrNull() ?: return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                // 写日志绝不能影响后续交回原 handler
                runCatching { append(file, "CRASH", thread, throwable) }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable)
                } else {
                    // 无原 handler 时按系统默认行为结束进程，避免僵死
                    android.os.Process.killProcess(android.os.Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
            installed = true
        }
    }

    /** 记录一个已被捕获降级的非致命异常（初始化失败、DB 写入失败等）。 */
    fun record(context: Context, tag: String, throwable: Throwable) {
        runCatching {
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            append(file, tag.take(64).ifBlank { "NON_FATAL" }, Thread.currentThread(), throwable)
        }
    }

    /**
     * 读取日志尾部最多 [maxChars] 字符；文件不存在/读取失败返回空串。
     * 只读尾部字节，避免整文件读入内存。
     */
    fun read(context: Context, maxChars: Int = DEFAULT_READ_CHARS): String {
        val limit = maxChars.coerceIn(0, 200_000)
        if (limit == 0) return ""
        return runCatching {
            val file = File(context.applicationContext.filesDir, FILE_NAME)
            if (!file.isFile || file.length() <= 0L) return ""
            // UTF-8 每字符最多 4 字节，按字节上限读尾部再截字符
            val maxBytes = limit.toLong() * 4L
            val length = file.length()
            val start = if (length > maxBytes) length - maxBytes else 0L
            val bytes = ByteArray((length - start).toInt())
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                raf.readFully(bytes)
            }
            // 尾部截断可能切在多字节字符中间，String 解码会以 � 替代，不抛异常
            String(bytes, Charsets.UTF_8).takeLast(limit)
        }.getOrDefault("")
    }

    fun hasLog(context: Context): Boolean = runCatching {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        file.isFile && file.length() > 0L
    }.getOrDefault(false)

    /** 清空日志；成功（或本就不存在）返回 true。 */
    fun clear(context: Context): Boolean = runCatching {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) true else file.delete() || run {
            FileOutputStream(file, false).use { it.write(ByteArray(0)) }
            file.length() == 0L
        }
    }.getOrDefault(false)

    private fun append(file: File, tag: String, thread: Thread, throwable: Throwable) {
        val entry = buildEntry(tag, thread, throwable)
        synchronized(lock) {
            runCatching {
                file.parentFile?.mkdirs()
                // 超限先截断：宁可丢旧记录，也不能让日志文件无限长
                if (file.isFile && file.length() > MAX_FILE_BYTES) {
                    FileOutputStream(file, false).use { it.write(ByteArray(0)) }
                }
                FileOutputStream(file, true).use { out ->
                    out.write(entry.toByteArray(Charsets.UTF_8))
                    out.flush()
                }
            }
        }
    }

    private fun buildEntry(tag: String, thread: Thread, throwable: Throwable): String {
        val time = runCatching {
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        }.getOrDefault(System.currentTimeMillis().toString())
        val stack = runCatching {
            val sw = StringWriter()
            throwable.printStackTrace(PrintWriter(sw))
            sw.toString()
        }.getOrDefault("${throwable.javaClass.name}: ${throwable.message}")
        val sb = StringBuilder()
        sb.append("==== ").append(tag).append(" @ ").append(time)
            .append(" thread=").append(thread.name)
            .append(" (id=").append(thread.id).append(") ====\n")
        sb.append(stack)
        if (!stack.endsWith("\n")) sb.append('\n')
        sb.append('\n')
        val text = sb.toString()
        return if (text.length > MAX_ENTRY_CHARS) {
            text.take(MAX_ENTRY_CHARS) + "\n...[truncated]\n\n"
        } else {
            text
        }
    }
}
