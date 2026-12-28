package dk.fynogjylland.paafartennav

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

/** Tablet-local bus-to-display assignments. No writes to navigation or workday data. */
@SuppressLint("MissingPermission")
internal class LedController(
    private val activity: MainActivity,
    private val requestPermissions: (Array<String>) -> Unit
) {
    private val prefs = activity.getSharedPreferences("led_display_v1", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(2)
    private val adapter: BluetoothAdapter?
        get() = activity.getSystemService(BluetoothManager::class.java)?.adapter
    private var bus = ""
    private var target: Target? = null
    private var closed = false
    private var scanStop: (() -> Unit)? = null
    private var settingsDialog: AlertDialog? = null
    private var permissionPending = false

    private data class Target(val bus: String, val day: String, val name: String)
    private data class Panel(val address: String, val label: String)
    private data class Attempt(val target: Target, val at: Long, val ok: Boolean, val message: String)
    private val busy = mutableSetOf<String>()
    private val attempts = mutableMapOf<String, Attempt>()

    private fun permissions() = if (Build.VERSION.SDK_INT >= 31)
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    private fun permitted() = permissions().all {
        ContextCompat.checkSelfPermission(activity, it) == PackageManager.PERMISSION_GRANTED
    }
    private fun ready() = permitted() && adapter?.isEnabled == true
    private fun key(reg: String, slot: Int) = "panel:$reg:$slot"
    private fun panel(reg: String, slot: Int): Panel? {
        val raw = prefs.getString(key(reg, slot), null) ?: return null
        return try {
            val obj = JSONObject(raw)
            val address = obj.getString("address")
            if (!BluetoothAdapter.checkBluetoothAddress(address)) null
            else Panel(address, obj.getString("label"))
        } catch (_: Exception) { null }
    }

    private fun normalBus(reg: String) = reg.uppercase(Locale.ROOT).replace(Regex("\\s+"), "").take(32)
    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()

    fun update(data: JSONObject) {
        if (closed) return
        bus = normalBus(data.optString("bus"))
        val dayId = data.optString("day")
        val driver = data.optString("driver")
        val status = data.optString("status")
        if (dayId.isBlank() || driver.isBlank() || dayId.length > 32 || driver.length > 32) {
            target = null
            return
        }
        val day = "$driver:$dayId"
        val first = data.optString("firstName").trim().split(Regex("\\s+")).firstOrNull()
            .orEmpty().take(40).uppercase(Locale.forLanguageTag("da-DK"))
        if (status == "active" && bus.isNotEmpty() && first.isNotEmpty() && first.none { it.isISOControl() }) {
            val current = Target(bus, day, first)
            target = current
            if (prefs.getString("lastDay", "") != day || prefs.getString("lastBus", "") != bus) {
                prefs.edit().putString("lastDay", day).putString("lastBus", bus).apply()
            }
        } else if (status == "done" && prefs.getString("lastDay", "") == day) {
            // Clear only the bus this tablet saw active for this driver and workday.
            val lastBus = prefs.getString("lastBus", "").orEmpty()
            target = if (lastBus.isNotEmpty()) Target(lastBus, day, "") else null
        } else target = null
        dispatch()
    }

    fun pageLeft() {
        bus = ""
        target = null
    }

    private fun dispatch(force: Boolean = false) {
        val wanted = target ?: return
        if (closed || scanStop != null || !ready()) return
        val now = SystemClock.elapsedRealtime()
        for (slot in 0..1) {
            val p = panel(wanted.bus, slot) ?: continue
            if (p.address in busy) continue
            val old = attempts[p.address]
            if (!force && old != null && old.target == wanted) {
                // Retry a failed display independently and refresh active text after power cycling.
                if (old.ok && wanted.name.isEmpty()) continue
                if (now - old.at < (if (old.ok) 120000L else 30000L)) continue
            }
            val device = try { adapter?.getRemoteDevice(p.address) } catch (_: Exception) { null } ?: continue
            busy.add(p.address)
            workers.execute {
                var ok = false
                var message = "Intet svar"
                try {
                    LedGatt.send(activity.applicationContext, device, wanted.name)
                    ok = true
                    message = if (wanted.name.isEmpty()) "Ryddet" else "Viser ${wanted.name}"
                } catch (e: Exception) {
                    message = e.message?.take(100) ?: "Forbindelse mislykkedes"
                }
                main.post {
                    busy.remove(p.address)
                    if (!closed) {
                        attempts[p.address] = Attempt(wanted, SystemClock.elapsedRealtime(), ok, message)
                        dispatch()
                    }
                }
            }
        }
    }

    fun openSettings() {
        if (closed) return
        if (bus.isEmpty()) {
            toast("Ingen bus tildelt. Hent dagens vagt før LED-opsætning.")
            return
        }
        if (!permitted()) {
            if (!permissionPending) { permissionPending = true; requestPermissions(permissions()) }
            return
        }
        if (adapter?.isEnabled != true) {
            toast("Tænd Bluetooth på tabletten.")
            return
        }
        showSettings(bus)
    }

    fun afterPermission() {
        permissionPending = false
        if (permitted()) openSettings()
        else toast("Bluetooth-tilladelse kræves kun til LED-displayet.")
    }

    private fun showSettings(reg: String) {
        if (closed) return
        settingsDialog?.dismiss()
        val rows = (0..1).map { slot ->
            val p = panel(reg, slot)
            val label = p?.label ?: "Ikke valgt"
            val status = p?.let {
                if (it.address in busy) "Forbinder…"
                else attempts[it.address]?.message ?: "Klar til næste arbejdsdag"
            } ?: if (slot == 1) "Valgfrit" else "Vælg display"
            "Display ${slot + 1}: $label\n$status"
        }.toTypedArray()
        settingsDialog = AlertDialog.Builder(activity)
            .setTitle("LED-display · $reg")
            .setItems(rows) { _, slot -> chooseAction(reg, slot) }
            .setNegativeButton("Luk", null)
            .setNeutralButton("Send igen") { _, _ ->
                if (target?.bus == reg) { dispatch(force = true); toast("Opdaterer valgte displays.") }
                else toast("Start arbejdsdagen, før navnet sendes.")
            }
            .create().also { it.show() }
    }

    private fun chooseAction(reg: String, slot: Int) {
        if (panel(reg, slot) == null) { scan(reg, slot); return }
        settingsDialog = AlertDialog.Builder(activity).setTitle("Display ${slot + 1}")
            .setItems(arrayOf("Vælg andet display", "Fjern display")) { _, action ->
                if (action == 0) scan(reg, slot)
                else {
                    val old = panel(reg, slot)
                    prefs.edit().remove(key(reg, slot)).apply()
                    old?.let { attempts.remove(it.address) }
                    showSettings(reg)
                }
            }.setNegativeButton("Tilbage") { _, _ -> showSettings(reg) }
            .create().also { it.show() }
    }

    private fun scan(reg: String, slot: Int) {
        if (!ready()) { openSettings(); return }
        val scanner = adapter?.bluetoothLeScanner ?: run { toast("Bluetooth-søgning er ikke klar."); return }
        scanStop?.invoke()
        val results = linkedMapOf<String, Panel>()
        val labels = ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1)
        var scanning = true
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Søger LED_BLE-display…")
            .setAdapter(labels) { _, position ->
                val p = results.values.elementAtOrNull(position)
                if (p != null) {
                    val alreadyLinked = prefs.all.any { (k, v) ->
                        k.startsWith("panel:") && k != key(reg, slot) &&
                            try { JSONObject(v.toString()).optString("address") == p.address }
                            catch (_: Exception) { false }
                    }
                    if (alreadyLinked) toast("Displayet er allerede valgt i en anden plads eller bus.")
                    else {
                        prefs.edit().putString(key(reg, slot), JSONObject()
                            .put("address", p.address).put("label", p.label).toString()).apply()
                        attempts.remove(p.address)
                    }
                    main.post { showSettings(reg); dispatch() }
                }
            }
            .setNegativeButton("Tilbage") { _, _ -> main.post { showSettings(reg) } }
            .create()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                main.post {
                    if (!scanning || closed) return@post
                    val name = result.scanRecord?.deviceName ?: result.device.name ?: return@post
                    if (!name.startsWith("LED_BLE_")) return@post
                    val address = result.device.address
                    if (results.containsKey(address)) return@post
                    results[address] = Panel(address, name)
                    labels.add("$name\n$address")
                }
            }
            override fun onScanFailed(errorCode: Int) {
                main.post { if (scanning) { scanStop?.invoke(); dialog.setTitle("Søgning mislykkedes ($errorCode)") } }
            }
        }
        val stop = {
            if (scanning) {
                scanning = false
                try { scanner.stopScan(callback) } catch (_: Exception) {}
                scanStop = null
            }
            Unit
        }
        scanStop = stop
        dialog.setOnDismissListener { stop(); dispatch() }
        settingsDialog = dialog
        dialog.show()
        try {
            scanner.startScan(callback)
            main.postDelayed({
                if (scanning) {
                    stop()
                    dialog.setTitle(if (results.isEmpty()) "Ingen LED-displays fundet" else "Vælg display")
                }
            }, 12000)
        } catch (_: Exception) {
            stop()
            dialog.setTitle("Bluetooth-søgning mislykkedes")
        }
    }

    fun close() {
        closed = true
        scanStop?.invoke()
        settingsDialog?.dismiss()
        main.removeCallbacksAndMessages(null)
        workers.shutdownNow()
    }
}
