package dk.fynogjylland.paafartennav

import android.annotation.SuppressLint
import android.bluetooth.*
import android.content.Context
import android.graphics.*
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.util.Calendar
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** One bounded, independent BLE session; never writes saved program slots. */
@SuppressLint("MissingPermission")
internal object LedGatt {
    private fun uuid(s: String) = UUID.fromString("0000$s-0000-1000-8000-00805f9b34fb")
    private val serviceId = uuid("00fa")
    private val writeId = uuid("fa02")
    private val notifyId = uuid("fa03")
    private val cccdId = uuid("2902")

    private fun image(name: String): ByteArray {
        val bitmap = Bitmap.createBitmap(64, 20, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.BLACK)
            if (name.isNotEmpty()) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.rgb(255, 191, 53)
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    textSize = 17f
                    textAlign = Paint.Align.CENTER
                }
                val w = paint.measureText(name)
                if (w > 62) paint.textScaleX = 62f / w
                canvas.drawText(name, 32f, 10f - (paint.ascent() + paint.descent()) / 2f, paint)
            }
            return ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                LedProtocol.imagePacket(it.toByteArray())
            }
        } finally { bitmap.recycle() }
    }

    private data class Event(val kind: String, val status: Int)
    private class Session : BluetoothGattCallback() {
        val events = LinkedBlockingQueue<Event>()
        val replies = LinkedBlockingQueue<ByteArray>()
        @Volatile var disconnected = false
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS)
                events.offer(Event("connect", status))
            else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                disconnected = true
                events.offer(Event("disconnect", status))
            }
        }
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            events.offer(Event("services", status))
        }
        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == cccdId) events.offer(Event("descriptor", status))
        }
        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            if (characteristic.uuid == writeId) events.offer(Event("write", status))
        }
        @Deprecated("Legacy BLE callback")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (characteristic.uuid == notifyId) characteristic.value?.let { replies.offer(it.copyOf()) }
        }
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            if (characteristic.uuid == notifyId) replies.offer(value.copyOf())
        }

        fun await(kind: String, timeout: Long) {
            val deadline = SystemClock.elapsedRealtime() + timeout
            while (true) {
                check(!disconnected) { "Bluetooth afbrudt" }
                val left = deadline - SystemClock.elapsedRealtime()
                check(left > 0) { "Bluetooth timeout: $kind" }
                val event = events.poll(minOf(left, 250L), TimeUnit.MILLISECONDS) ?: continue
                if (event.kind != kind) continue
                check(event.status == BluetoothGatt.GATT_SUCCESS) { "Bluetooth-fejl: ${event.status}" }
                return
            }
        }

        fun reply(command: Int, info: Boolean): ByteArray {
            val deadline = SystemClock.elapsedRealtime() + 8000
            while (true) {
                check(!disconnected) { "Bluetooth afbrudt" }
                val left = deadline - SystemClock.elapsedRealtime()
                check(left > 0) { "Displayet gav intet svar" }
                val b = replies.poll(minOf(left, 250L), TimeUnit.MILLISECONDS) ?: continue
                if (b.size < 5 || ((b[2].toInt() and 255) or ((b[3].toInt() and 255) shl 8)) != command) continue
                if (info) {
                    if (b.size >= 11) return b
                } else {
                    when (b[4].toInt() and 255) {
                        3 -> return b
                        0 -> error("Displayet afviste billedet")
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    fun send(context: Context, device: BluetoothDevice, name: String) {
        val session = Session()
        val gatt = device.connectGatt(context, false, session, BluetoothDevice.TRANSPORT_LE)
            ?: error("Kunne ikke oprette Bluetooth-forbindelse")
        try {
            session.await("connect", 12000)
            check(gatt.discoverServices()) { "Kunne ikke finde tjeneste" }
            session.await("services", 7000)
            val service = gatt.getService(serviceId) ?: error("Ikke et iPixel-display")
            val write = service.getCharacteristic(writeId) ?: error("Skrivekanal mangler")
            val notify = service.getCharacteristic(notifyId) ?: error("Svarkanal mangler")
            val descriptor = notify.getDescriptor(cccdId) ?: error("Svarkonfiguration mangler")
            check(gatt.setCharacteristicNotification(notify, true))
            descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            check(gatt.writeDescriptor(descriptor))
            session.await("descriptor", 7000)

            val response = write.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0
            check(response || write.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0)
            write.writeType = if (response) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                              else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            fun command(packet: ByteArray, code: Int, info: Boolean): ByteArray {
                session.replies.clear()
                val deadline = SystemClock.elapsedRealtime() + 20000
                for (i in packet.indices step 20) {
                    check(!session.disconnected && SystemClock.elapsedRealtime() < deadline)
                    write.value = packet.copyOfRange(i, minOf(i + 20, packet.size))
                    check(gatt.writeCharacteristic(write)) { "Bluetooth-skrivning mislykkedes" }
                    // Android reports completion even for WRITE_NO_RESPONSE.
                    session.await("write", 3500)
                    if (!response) Thread.sleep(35)
                }
                return session.reply(code, info)
            }
            val now = Calendar.getInstance()
            val info = command(byteArrayOf(8, 0, 1, 0x80.toByte(),
                now.get(Calendar.HOUR_OF_DAY).toByte(), now.get(Calendar.MINUTE).toByte(),
                now.get(Calendar.SECOND).toByte(), 0), 0x8001, true)
            check((info[4].toInt() and 255) == 133) { "Displayet er ikke 64 × 20" }
            check(info[10].toInt() != 1) { "Displayet kræver adgangskode" }
            command(image(name), 2, false)
        } finally {
            try { gatt.disconnect() } catch (_: Exception) {}
            gatt.close()
        }
    }
}
