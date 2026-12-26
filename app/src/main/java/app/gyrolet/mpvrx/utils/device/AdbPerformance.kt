package app.gyrolet.mpvrx.utils.device

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.sun.security.x509.AlgorithmId
import android.sun.security.x509.CertificateAlgorithmId
import android.sun.security.x509.CertificateIssuerName
import android.sun.security.x509.CertificateSerialNumber
import android.sun.security.x509.CertificateSubjectName
import android.sun.security.x509.CertificateValidity
import android.sun.security.x509.CertificateVersion
import android.sun.security.x509.CertificateX509Key
import android.sun.security.x509.X500Name
import android.sun.security.x509.X509CertImpl
import android.sun.security.x509.X509CertInfo
import android.widget.Toast
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

private class MpvAdb(context: Context) : AbsAdbConnectionManager() {
    private val key: PrivateKey
    private val cert: Certificate

    init {
        setApi(Build.VERSION.SDK_INT)
        setTimeout(10, TimeUnit.SECONDS)
        val keyFile = File(context.noBackupFilesDir, "adb.key")
        val certFile = File(context.noBackupFilesDir, "adb.crt")
        if (keyFile.exists() && certFile.exists()) {
            key = KeyFactory.getInstance("RSA")
                .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            cert = certFile.inputStream().use {
                CertificateFactory.getInstance("X.509").generateCertificate(it)
            }
        } else {
            val pair = KeyPairGenerator.getInstance("RSA")
                .apply { initialize(2048) }.generateKeyPair()
            key = pair.private
            val name = X500Name("CN=mpvRx")
            val now = System.currentTimeMillis()
            val info = X509CertInfo()
            info.set("version", CertificateVersion(2))
            info.set("serialNumber", CertificateSerialNumber((now % Int.MAX_VALUE).toInt()))
            info.set("algorithmID", CertificateAlgorithmId(AlgorithmId.get("SHA512withRSA")))
            info.set("subject", CertificateSubjectName(name))
            info.set("issuer", CertificateIssuerName(name))
            info.set("key", CertificateX509Key(pair.public))
            info.set(
                "validity",
                CertificateValidity(Date(now - 86_400_000L), Date(now + 315_360_000_000L)),
            )
            cert = X509CertImpl(info).also { it.sign(key, "SHA512withRSA") }
            keyFile.writeBytes(key.encoded)
            certFile.writeBytes(cert.encoded)
        }
    }

    override fun getPrivateKey() = key
    override fun getCertificate() = cert
    override fun getDeviceName() = "mpvRx"
}

object AdbPerformance {
    private const val PLAYBACK_SIZE = "1440x3200"
    private const val COMMAND_TIMEOUT_SECONDS = 15L

    private class Rule(
        val name: String,
        val apply: String,
        val read: String? = null,
        val matches: (String) -> Boolean = { true },
    )

    private fun setting(namespace: String, key: String, value: String) = Rule(
        name = "$key=$value",
        apply = "settings put $namespace $key $value",
        read = "settings get $namespace $key",
        matches = { current ->
            val a = current.toDoubleOrNull()
            val b = value.toDoubleOrNull()
            if (a != null && b != null) abs(a - b) < 0.01 else current == value
        },
    )

    private val rules by lazy {
        listOf(
            setting("system", "power_mode", "high"),
            setting("system", "display_color_mode", "0"),
            setting("system", "screen_color_level", "3"),
            setting("secure", "miui_refresh_rate", "1"),
            setting("system", "peak_refresh_rate", "1"),
            setting("system", "min_refresh_rate", "1"),
            setting("system", "max_refresh_rate", "1"),
            setting("system", "user_refresh_rate", "1"),
            setting("system", "screen_paper_mode_enabled", "0"),
            setting("secure", "night_display_activated", "0"),
            setting("global", "low_power", "0"),
            setting("global", "low_power_trigger_level", "0"),
            Rule(
                "thermal override-status 0",
                "cmd thermalservice override-status 0",
                "dumpsys thermalservice",
            ) { "IsStatusOverride: true" in it && "Thermal Status: 0" in it },
            // The system offers no reliable way to read these back: re-run every pass.
            Rule(
                "fixed-performance-mode true",
                "cmd power set-fixed-performance-mode-enabled true",
            ),
            Rule(
                "adaptive-power-saver false",
                "cmd power set-adaptive-power-saver-enabled false",
            ),
            Rule("standby-bucket active", "am set-standby-bucket ${app.packageName} active"),
        )
    }

    private val executor = Executors.newSingleThreadScheduledExecutor()
    private lateinit var app: Context
    private var adb: MpvAdb? = null
    private var scheduled = false
    @Volatile private var playing = false
    private val checkQueued = AtomicBoolean(false)
    private val lastResult = HashMap<String, String>()

    fun init(context: Context) {
        app = context.applicationContext
        AdbLog.attach(app)
        // Does nothing until a video has been played since the last reboot.
        if (needsGuard()) startGuard()
    }

    private fun startGuard() {
        // May be refused while the app is in the background; playback start retries.
        runCatching { app.startForegroundService(Intent(app, AdbGuardService::class.java)) }
    }

    private fun prefs() = app.getSharedPreferences("adb_perf", Context.MODE_PRIVATE)

    private fun bootCount() =
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** True once a video has been played since the last reboot. */
    internal fun isArmed() = prefs().getInt("armed_boot", -1) == bootCount()

    internal fun attach(context: Context) {
        app = context.applicationContext
        AdbLog.attach(app)
        executor.execute {
            if (scheduled || !needsGuard()) return@execute
            scheduled = true
            executor.scheduleWithFixedDelay({ enforce() }, 0, 15, TimeUnit.SECONDS)
        }
    }

    internal fun needsGuard() = isArmed() || savedSize() != null

    /**
     * Settings change many times a second (e.g. brightness): keep at most one check queued,
     * so playback start and stop are not stuck behind a long backlog.
     */
    fun checkNow() {
        if (!checkQueued.compareAndSet(false, true)) return
        executor.schedule(
            Runnable {
                checkQueued.set(false)
                enforce()
            },
            3,
            TimeUnit.SECONDS,
        )
    }

    fun start() {
        playing = true
        prefs().edit().putInt("armed_boot", bootCount()).commit()
        startGuard()
        executor.execute {
            AdbLog.replay()
            AdbLog.ok("bắt đầu phát video")
            applySize()
            enforce()
            stopOtherApps()
        }
    }

    /** Only wm size is restored; the other values stay as they are. */
    fun stop() {
        playing = false
        executor.execute {
            AdbLog.ok("kết thúc phát video")
            if (playing) return@execute
            if (savedSize() == null) {
                AdbLog.error("không có wm size đã lưu để khôi phục")
            } else {
                restoreSize()
            }
        }
    }

    private fun savedSize(): String? = prefs().getString("saved_size", null)

    /** The size in effect now: the override if there is one, else the physical size. */
    private fun currentSize(): String? {
        val output = run("wm size").second
        fun find(label: String) =
            Regex("$label size: (\\d+x\\d+)").find(output)?.groupValues?.get(1)
        return find("Override") ?: find("Physical")
    }

    private fun setSize(size: String): Boolean {
        val (code, output) = run("wm size $size")
        val ok = code == 0 && currentSize() == size
        if (!ok) AdbLog.error("wm size $size: mã $code ${output.take(150)}")
        return ok
    }

    private fun applySize() {
        runCatching {
            if (!connect()) return AdbLog.error("wm size: ADB chưa kết nối")
            val before = currentSize() ?: return AdbLog.error("wm size: không đọc được giá trị")
            AdbLog.ok("wm size hiện tại $before, đã lưu ${savedSize() ?: "chưa có"}")
            if (before == PLAYBACK_SIZE) {
                if (savedSize() == null) {
                    AdbLog.error("wm size đã là $PLAYBACK_SIZE từ trước nên không có giá trị cũ")
                }
                return
            }
            // Always the value in use right before this playback.
            prefs().edit().putString("saved_size", before).commit()
            if (setSize(PLAYBACK_SIZE)) AdbLog.ok("wm size $PLAYBACK_SIZE (trước đó ${savedSize()})")
        }.onFailure { AdbLog.error("wm size: ${it.message}") }
    }

    private fun restoreSize() {
        val size = savedSize() ?: return
        runCatching {
            if (!connect()) return AdbLog.error("khôi phục wm size: ADB chưa kết nối")
            if (setSize(size)) {
                prefs().edit().remove("saved_size").commit()
                AdbLog.ok("đã khôi phục wm size $size")
            }
        }.onFailure {
            runCatching { adb?.disconnect() }
            AdbLog.error("khôi phục wm size: ${it.message}")
        }
    }

    fun pair(port: Int, code: String, done: (String) -> Unit) = executor.execute {
        val result = runCatching {
            manager().pair("127.0.0.1", port, code)
            check(connect()) { "Ghép đôi được nhưng chưa kết nối được" }
            val output = run("pm grant ${app.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}")
            check(hasSecureSettings()) { "Chưa được cấp quyền: ${output.second.take(150)}" }
        }.fold({ "Ghép đôi và cấp quyền thành công" }, { "Lỗi: ${it.message}" })
        // Pairing only pairs: the commands wait for the first video.
        Handler(Looper.getMainLooper()).post { done(result) }
    }

    private fun manager() = adb ?: MpvAdb(app).also { adb = it }

    private fun hasSecureSettings() =
        app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED

    private fun enableWirelessDebugging() {
        if (!hasSecureSettings()) return
        val resolver = app.contentResolver
        if (Settings.Global.getInt(resolver, "adb_wifi_enabled", 0) != 1) {
            Settings.Global.putInt(resolver, "adb_wifi_enabled", 1)
            Thread.sleep(2_000)
        }
    }

    private fun connect(): Boolean {
        val m = manager()
        if (m.isConnected) return true
        runCatching {
            enableWirelessDebugging()
            m.connectTls(app, 8_000)
        }
        // Fallback without Wi-Fi: works only after "adb tcpip 5555", until reboot.
        if (!m.isConnected) runCatching { m.connect("127.0.0.1", 5555) }
        return m.isConnected
    }

    private val io = Executors.newCachedThreadPool()

    /**
     * Stops reading as soon as the end marker arrives instead of waiting for the stream to close,
     * and gives up after a time limit so one stuck command cannot block every later one.
     */
    private fun shell(command: String): String {
        val m = manager()
        val task = io.submit(
            Callable {
                m.openStream("shell:$command").use { stream ->
                    val out = ByteArrayOutputStream()
                    val input = stream.openInputStream()
                    val buffer = ByteArray(4096)
                    val end = Regex("__rc=\\d+\\s")
                    try {
                        while (!end.containsMatchIn(out.toString())) {
                            val n = input.read(buffer, 0, buffer.size)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                        }
                    } catch (_: IOException) {
                        // The stream closes when the command ends.
                    }
                    out.toString().trim()
                }
            },
        )
        return try {
            task.get(COMMAND_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            task.cancel(true)
            // Start over with a new connection; closing the old one may block too.
            adb = null
            io.execute { runCatching { m.disconnect() } }
            throw IOException("quá $COMMAND_TIMEOUT_SECONDS giây: ${command.substringBefore(") 2>&1").removePrefix("(")}")
        }
    }

    /** Returns the exit code and the combined output. */
    private fun run(command: String): Pair<Int, String> {
        val raw = shell("($command) 2>&1; echo \"__rc=$?\"")
        val code = raw.substringAfterLast("__rc=", "-1").trim().toIntOrNull() ?: -1
        return code to raw.substringBeforeLast("__rc=").trim()
    }

    /** Log only when the result of a rule changes, so the console is not flooded. */
    private fun report(name: String, ok: Boolean, detail: String = "") {
        val result = if (ok) "ok" else "error:$detail"
        if (lastResult.put(name, result) == result) return
        if (ok) AdbLog.ok(name) else AdbLog.error("$name: $detail")
    }

    private fun enforce() {
        // Retry a restore that failed or was cut off.
        if (!playing) restoreSize()
        if (!isArmed()) return
        runCatching {
            if (!connect()) {
                report("ADB", false, "không kết nối được (kiểm tra Wi-Fi, ghép đôi)")
                return
            }
            report("ADB kết nối", true)
            rules.forEach { rule ->
                val read = rule.read
                if (read != null) {
                    if (rule.matches(run(read).second)) {
                        if (lastResult[rule.name] != "ok") report(rule.name, true)
                        return@forEach
                    }
                    // The value differs: forget the old result so the fix is logged.
                    if (lastResult[rule.name] == "ok") {
                        lastResult.remove(rule.name)
                        AdbLog.ok("phát hiện thay đổi, đặt lại: ${rule.name}")
                    }
                }
                val (code, output) = run(rule.apply)
                val failed = code != 0 || "Exception" in output || "Error" in output
                when {
                    failed -> report(rule.name, false, "mã $code ${output.take(150)}")
                    read != null && !rule.matches(run(read).second) ->
                        report(rule.name, false, "lệnh chạy nhưng giá trị không đổi")
                    else -> report(rule.name, true)
                }
            }
        }.onFailure {
            runCatching { adb?.disconnect() }
            report("ADB", false, it.message ?: it.javaClass.simpleName)
        }
    }

    private fun stopOtherApps() {
        runCatching {
            if (!connect()) return
            val keep = mutableSetOf(app.packageName)
            Settings.Secure.getString(app.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.let { keep += it.substringBefore('/') }
            run("settings get secure enabled_accessibility_services").second
                .split(':')
                .forEach { keep += it.substringBefore('/') }
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            app.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
                ?.let { keep += it.activityInfo.packageName }

            val safeName = Regex("[A-Za-z0-9._]+")
            val protectedWords = listOf("shizuku", "ashell", "vpn", "mpvrx")
            val targets = run("pm list packages -3").second
                .lines()
                .map { it.removePrefix("package:").trim() }
                .filter { name ->
                    safeName.matches(name) && name !in keep &&
                        protectedWords.none { it in name.lowercase() }
                } + listOf("com.android.vending", "com.xiaomi.mipicks")

            var failures = 0
            targets.forEach { name ->
                val (code, output) = run("am force-stop $name")
                if (code != 0) {
                    failures++
                    AdbLog.error("force-stop $name: ${output.take(100)}")
                }
            }
            AdbLog.ok("đã buộc dừng ${targets.size - failures}/${targets.size} app")
            val (code, output) = run("am kill-all")
            if (code == 0) AdbLog.ok("am kill-all") else AdbLog.error("am kill-all: $output")
        }.onFailure { AdbLog.error("dừng app nền: ${it.message}") }
    }
}
