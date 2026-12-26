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
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
            Rule("wm size 1440x3200", "wm size 1440x3200", "wm size") {
                "Override size: 1440x3200" in it
            },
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
    private val lastResult = HashMap<String, String>()

    fun init(context: Context) {
        app = context.applicationContext
        // May be refused while the app is in the background; playback start retries.
        runCatching { app.startForegroundService(Intent(app, AdbGuardService::class.java)) }
    }

    internal fun attach(context: Context) {
        app = context.applicationContext
        executor.execute {
            if (scheduled) return@execute
            scheduled = true
            executor.scheduleWithFixedDelay({ enforce() }, 0, 15, TimeUnit.SECONDS)
            executor.scheduleWithFixedDelay({ AdbLog.flush(app) }, 1, 1, TimeUnit.SECONDS)
        }
    }

    fun checkNow() {
        executor.execute { enforce() }
    }

    fun start() {
        init(app)
        executor.execute {
            AdbLog.replay()
            enforce()
            stopOtherApps()
        }
    }

    // Values are intentionally left in place after playback.
    fun stop() = Unit

    fun pair(port: Int, code: String, done: (String) -> Unit) = executor.execute {
        val result = runCatching {
            manager().pair("127.0.0.1", port, code)
            check(connect()) { "Ghép đôi được nhưng chưa kết nối được" }
            val output = run("pm grant ${app.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}")
            check(hasSecureSettings()) { "Chưa được cấp quyền: ${output.second.take(150)}" }
        }.fold({ "Ghép đôi và cấp quyền thành công" }, { "Lỗi: ${it.message}" })
        init(app)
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

    private fun shell(command: String): String =
        manager().openStream("shell:$command").use { stream ->
            val out = ByteArrayOutputStream()
            val input = stream.openInputStream()
            val buffer = ByteArray(4096)
            try {
                while (true) {
                    val n = input.read(buffer, 0, buffer.size)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
            } catch (_: IOException) {
                // The stream closes when the command ends.
            }
            out.toString().trim()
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
