package app.gyrolet.mpvrx.utils.device

import android.Manifest
import android.content.Context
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
    private val executor = Executors.newSingleThreadExecutor()
    private lateinit var app: Context
    private var adb: MpvAdb? = null

    @Volatile private var wanted = false

    // (namespace, key, value while playing). Old values are saved and restored.
    private val tweaks = listOf(
        Triple("system", "peak_refresh_rate", "120.0"),
        Triple("system", "min_refresh_rate", "120.0"),
        Triple("system", "screen_paper_mode_enabled", "0"),
        Triple("secure", "night_display_activated", "0"),
        Triple("global", "low_power", "0"),
        Triple("global", "low_power_trigger_level", "0"),
    )

    private val prefs get() = app.getSharedPreferences("adb_perf", Context.MODE_PRIVATE)

    fun init(context: Context) {
        app = context.applicationContext
        // Restore anything left over if the app was killed during playback.
        if (prefs.getBoolean("applied", false)) executor.execute { sync() }
    }

    fun start() {
        wanted = true
        executor.execute { sync() }
    }

    fun stop() {
        wanted = false
        executor.execute { sync() }
    }

    fun pair(port: Int, code: String, done: (String) -> Unit) = executor.execute {
        val result = runCatching {
            manager().pair("127.0.0.1", port, code)
            check(connect()) { "Ghép đôi được nhưng chưa kết nối được" }
            shell("pm grant ${app.packageName} ${Manifest.permission.WRITE_SECURE_SETTINGS}")
            adb?.disconnect()
        }.fold({ "Ghép đôi thành công" }, { "Lỗi: ${it.message}" })
        Handler(Looper.getMainLooper()).post { done(result) }
    }

    private fun manager() = adb ?: MpvAdb(app).also { adb = it }

    private fun enableWirelessDebugging() {
        val granted = app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return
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

    private fun sync() {
        runCatching {
            if (!connect()) {
                toast("Chưa bật được chế độ hiệu năng (ADB không kết nối)")
                return
            }
            if (wanted) apply() else restore()
            adb?.disconnect()
        }.onFailure {
            runCatching { adb?.disconnect() }
            toast("Lỗi ADB: ${it.message}")
        }
    }

    private fun apply() {
        if (!prefs.getBoolean("applied", false)) {
            val editor = prefs.edit()
            tweaks.forEach { (ns, key, _) ->
                editor.putString("$ns/$key", shell("settings get $ns $key"))
            }
            editor.putBoolean("applied", true).commit()
        }
        tweaks.forEach { (ns, key, value) -> shell("settings put $ns $key $value") }
        shell("cmd power set-adaptive-power-saver-enabled false")
        shell("cmd power set-fixed-performance-mode-enabled true")
        // Report "no thermal throttling" to the framework while playing.
        shell("cmd thermalservice override-status 0")
        shell("am set-standby-bucket ${app.packageName} active")
        shell("am kill-all")
    }

    private fun restore() {
        shell("cmd power set-fixed-performance-mode-enabled false")
        shell("cmd thermalservice reset")
        if (!prefs.getBoolean("applied", false)) return
        tweaks.forEach { (ns, key, _) ->
            val old = prefs.getString("$ns/$key", null)
            when {
                old == null -> Unit
                old == "null" || old.isEmpty() -> shell("settings delete $ns $key")
                else -> shell("settings put $ns $key $old")
            }
        }
        prefs.edit().clear().commit()
    }

    private fun toast(message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
        }
    }
}
