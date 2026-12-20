package com.openlotus.app.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.openlotus.app.log.AppLog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject

private const val TAG = "settings"
private const val DATA_STORE_NAME = "openlotus_prefs"

private val Context.dataStore by preferencesDataStore(DATA_STORE_NAME)

data class Settings(
    val brightness: Int = 60,
    val speed: Int = 50,
    val red: Int = 255,
    val green: Int = 80,
    val blue: Int = 0,
    val dwellMs: Int = 800,
    val fadeMs: Int = 0,
    /** 0 cut, 1 crossfade, 2 gradual. */
    val transition: Int = 0,
    val powerOn: Boolean = false,
    /** True once the user has set power from the app, so a fresh install does not send off. */
    val powerKnown: Boolean = false,
    /** Last built-in mode code, 0 when a plain color is showing. */
    val modeCode: Int = 0,
    val sequenceJson: String = "[]",
    val lastDeviceAddress: String = "",
    val lastDeviceName: String = "",
    /** True once the app has stored timer values, so a fresh install does not clear the strip. */
    val timerKnown: Boolean = false,
    val timerOnEnabled: Boolean = false,
    val timerOnHour: Int = 8,
    val timerOnMinute: Int = 0,
    val timerOnWeeks: Int = 0x7F,
    val timerOffEnabled: Boolean = false,
    val timerOffHour: Int = 23,
    val timerOffMinute: Int = 0,
    val timerOffWeeks: Int = 0x7F,
    val calRedGain: Float = 1f,
    val calGreenGain: Float = 1f,
    val calBlueGain: Float = 1f,
    val calGamma: Float = 1f,
    /** Which calibration model the gains were tuned with. 1 is the old one. */
    val calModel: Int = 1,
    val presetColors: String = "",
)

object Keys {
    val brightness = intPreferencesKey("brightness")
    val speed = intPreferencesKey("speed")
    val red = intPreferencesKey("red")
    val green = intPreferencesKey("green")
    val blue = intPreferencesKey("blue")
    val dwellMs = intPreferencesKey("dwell_ms")
    val fadeMs = intPreferencesKey("fade_ms")
    val transition = intPreferencesKey("transition")
    val powerOn = booleanPreferencesKey("power_on")
    val modeCode = intPreferencesKey("mode_code")
    val sequenceJson = stringPreferencesKey("sequence_json")
    val lastDeviceAddress = stringPreferencesKey("last_device_address")
    val lastDeviceName = stringPreferencesKey("last_device_name")
    val timerOnEnabled = booleanPreferencesKey("timer_on_enabled")
    val timerOnHour = intPreferencesKey("timer_on_hour")
    val timerOnMinute = intPreferencesKey("timer_on_minute")
    val timerOnWeeks = intPreferencesKey("timer_on_weeks")
    val timerOffEnabled = booleanPreferencesKey("timer_off_enabled")
    val timerOffHour = intPreferencesKey("timer_off_hour")
    val timerOffMinute = intPreferencesKey("timer_off_minute")
    val timerOffWeeks = intPreferencesKey("timer_off_weeks")
    val calRedGain = floatPreferencesKey("cal_red_gain")
    val calGreenGain = floatPreferencesKey("cal_green_gain")
    val calBlueGain = floatPreferencesKey("cal_blue_gain")
    val calGamma = floatPreferencesKey("cal_gamma")
    val calModel = intPreferencesKey("cal_model")
    val presetColors = stringPreferencesKey("preset_colors")
}

class SettingsStore(private val context: Context) {

    val settingsFlow: Flow<Settings> = context.dataStore.data
        .map { prefs -> mapToSettings(prefs) }
        .distinctUntilChanged()

    suspend fun setBrightness(value: Int) {
        val v = value.coerceIn(0, 100)
        AppLog.d(TAG, "setBrightness $v")
        context.dataStore.edit { it[Keys.brightness] = v }
    }

    suspend fun setSpeed(value: Int) {
        val v = value.coerceIn(0, 100)
        AppLog.d(TAG, "setSpeed $v")
        context.dataStore.edit { it[Keys.speed] = v }
    }

    suspend fun setColor(red: Int, green: Int, blue: Int) {
        val r = red.coerceIn(0, 255)
        val g = green.coerceIn(0, 255)
        val b = blue.coerceIn(0, 255)
        AppLog.d(TAG, "setColor $r,$g,$b")
        context.dataStore.edit {
            it[Keys.red] = r
            it[Keys.green] = g
            it[Keys.blue] = b
        }
    }

    suspend fun setDwell(value: Int) {
        val v = value.coerceIn(100, 60000)
        AppLog.d(TAG, "setDwell $v")
        context.dataStore.edit { it[Keys.dwellMs] = v }
    }

    suspend fun setFade(value: Int) {
        val v = value.coerceIn(0, 3000)
        AppLog.d(TAG, "setFade $v")
        context.dataStore.edit { it[Keys.fadeMs] = v }
    }

    suspend fun setTransition(value: Int) {
        val v = value.coerceIn(0, 2)
        AppLog.d(TAG, "setTransition $v")
        context.dataStore.edit { it[Keys.transition] = v }
    }

    suspend fun setPowerOn(value: Boolean) {
        AppLog.d(TAG, "setPowerOn $value")
        context.dataStore.edit { it[Keys.powerOn] = value }
    }

    suspend fun setModeCode(code: Int) {
        val c = code.coerceIn(0, 0xFF)
        AppLog.d(TAG, "setModeCode 0x%02X".format(c))
        context.dataStore.edit { it[Keys.modeCode] = c }
    }

    suspend fun setSequenceJson(json: String) {
        AppLog.d(TAG, "setSequenceJson len=${json.length}")
        context.dataStore.edit { it[Keys.sequenceJson] = json }
    }

    suspend fun setLastDevice(address: String, name: String) {
        AppLog.d(TAG, "setLastDevice $address $name")
        context.dataStore.edit {
            it[Keys.lastDeviceAddress] = address
            it[Keys.lastDeviceName] = name
        }
    }

    suspend fun setPresetColors(json: String) {
        AppLog.d(TAG, "setPresetColors len=${json.length}")
        context.dataStore.edit { it[Keys.presetColors] = json }
    }

    suspend fun setCalibration(redGain: Float, greenGain: Float, blueGain: Float, gamma: Float) {
        AppLog.d(TAG, "setCalibration r=$redGain g=$greenGain b=$blueGain gamma=$gamma")
        context.dataStore.edit {
            it[Keys.calRedGain] = redGain
            it[Keys.calGreenGain] = greenGain
            it[Keys.calBlueGain] = blueGain
            it[Keys.calGamma] = gamma
            it[Keys.calModel] = 2
        }
    }

    suspend fun setTimer(on: Boolean, enabled: Boolean, hour: Int, minute: Int, weeks: Int) {        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        val w = weeks and 0xFF
        AppLog.d(TAG, "setTimer ${if (on) "on" else "off"} enabled=$enabled $h:$m weeks=${Integer.toBinaryString(w)}")
        context.dataStore.edit {
            if (on) {
                it[Keys.timerOnEnabled] = enabled
                it[Keys.timerOnHour] = h
                it[Keys.timerOnMinute] = m
                it[Keys.timerOnWeeks] = w
            } else {
                it[Keys.timerOffEnabled] = enabled
                it[Keys.timerOffHour] = h
                it[Keys.timerOffMinute] = m
                it[Keys.timerOffWeeks] = w
            }
        }
    }

    /**
     * Everything a reinstall would otherwise lose: colors, sequence, timers,
     * quick colors and calibration. The strip's own schedule is not included,
     * it lives on the strip.
     */
    suspend fun exportJson(): String {
        val s = settingsFlow.first()
        val o = JSONObject()
        o.put("version", 1)
        o.put("brightness", s.brightness)
        o.put("speed", s.speed)
        o.put("red", s.red)
        o.put("green", s.green)
        o.put("blue", s.blue)
        o.put("dwellMs", s.dwellMs)
        o.put("fadeMs", s.fadeMs)
        o.put("transition", s.transition)
        o.put("powerOn", s.powerOn)
        o.put("powerKnown", s.powerKnown)
        o.put("modeCode", s.modeCode)
        o.put("sequenceJson", s.sequenceJson)
        o.put("presetColors", s.presetColors)
        o.put("timerOnEnabled", s.timerOnEnabled)
        o.put("timerOnHour", s.timerOnHour)
        o.put("timerOnMinute", s.timerOnMinute)
        o.put("timerOnWeeks", s.timerOnWeeks)
        o.put("timerOffEnabled", s.timerOffEnabled)
        o.put("timerOffHour", s.timerOffHour)
        o.put("timerOffMinute", s.timerOffMinute)
        o.put("timerOffWeeks", s.timerOffWeeks)
        o.put("calRedGain", s.calRedGain)
        o.put("calGreenGain", s.calGreenGain)
        o.put("calBlueGain", s.calBlueGain)
        o.put("calGamma", s.calGamma)
        o.put("calModel", s.calModel)
        AppLog.d(TAG, "exported settings ${o.toString().length}b")
        return o.toString(2)
    }

    /** Apply an exported file. Values are clamped, unknown fields are ignored. */
    suspend fun importJson(text: String) {
        val o = JSONObject(text)
        val version = o.optInt("version", 0)
        if (version < 1) throw IllegalArgumentException("unsupported settings version $version")
        AppLog.d(TAG, "importing settings")
        context.dataStore.edit { p ->
            p[Keys.brightness] = o.optInt("brightness", 60).coerceIn(0, 100)
            p[Keys.speed] = o.optInt("speed", 50).coerceIn(0, 100)
            p[Keys.red] = o.optInt("red", 255).coerceIn(0, 255)
            p[Keys.green] = o.optInt("green", 80).coerceIn(0, 255)
            p[Keys.blue] = o.optInt("blue", 0).coerceIn(0, 255)
            p[Keys.dwellMs] = o.optInt("dwellMs", 800).coerceIn(100, 60000)
            p[Keys.fadeMs] = o.optInt("fadeMs", 0).coerceIn(0, 3000)
            p[Keys.transition] = o.optInt("transition", 0).coerceIn(0, 2)
            p[Keys.powerOn] = o.optBoolean("powerOn", false)
            p[Keys.modeCode] = o.optInt("modeCode", 0).coerceIn(0, 0xFF)
            p[Keys.sequenceJson] = o.optString("sequenceJson", "[]")
            p[Keys.presetColors] = o.optString("presetColors", "")
            p[Keys.timerOnEnabled] = o.optBoolean("timerOnEnabled", false)
            p[Keys.timerOnHour] = o.optInt("timerOnHour", 8).coerceIn(0, 23)
            p[Keys.timerOnMinute] = o.optInt("timerOnMinute", 0).coerceIn(0, 59)
            p[Keys.timerOnWeeks] = o.optInt("timerOnWeeks", 0x7F) and 0xFF
            p[Keys.timerOffEnabled] = o.optBoolean("timerOffEnabled", false)
            p[Keys.timerOffHour] = o.optInt("timerOffHour", 23).coerceIn(0, 23)
            p[Keys.timerOffMinute] = o.optInt("timerOffMinute", 0).coerceIn(0, 59)
            p[Keys.timerOffWeeks] = o.optInt("timerOffWeeks", 0x7F) and 0xFF
            p[Keys.calRedGain] = o.optDouble("calRedGain", 1.0).toFloat().coerceIn(0.5f, 2f)
            p[Keys.calGreenGain] = o.optDouble("calGreenGain", 1.0).toFloat().coerceIn(0.5f, 2f)
            p[Keys.calBlueGain] = o.optDouble("calBlueGain", 1.0).toFloat().coerceIn(0.5f, 2f)
            p[Keys.calGamma] = o.optDouble("calGamma", 1.0).toFloat().coerceIn(0.5f, 2.5f)
            p[Keys.calModel] = 2
        }
        AppLog.d(TAG, "imported settings")
    }

    private fun mapToSettings(prefs: Preferences): Settings {
        val model = prefs[Keys.calModel] ?: 1
        // Calibration tuned before model 2 was applied in the opposite
        // direction. Keeping those numbers would tint everything, so they are
        // read back as neutral and the wizard starts clean.
        val tuned = model >= 2
        val settings = Settings(
            brightness = prefs[Keys.brightness] ?: 60,
            speed = prefs[Keys.speed] ?: 50,
            red = prefs[Keys.red] ?: 255,
            green = prefs[Keys.green] ?: 80,
            blue = prefs[Keys.blue] ?: 0,
            dwellMs = prefs[Keys.dwellMs] ?: 800,
            fadeMs = prefs[Keys.fadeMs] ?: 0,
            transition = prefs[Keys.transition] ?: 0,
            powerOn = prefs[Keys.powerOn] ?: false,
            powerKnown = prefs.contains(Keys.powerOn),
            modeCode = prefs[Keys.modeCode] ?: 0,
            sequenceJson = prefs[Keys.sequenceJson] ?: "[]",
            lastDeviceAddress = prefs[Keys.lastDeviceAddress] ?: "",
            lastDeviceName = prefs[Keys.lastDeviceName] ?: "",
            timerKnown = prefs.contains(Keys.timerOnEnabled) || prefs.contains(Keys.timerOffEnabled),
            timerOnEnabled = prefs[Keys.timerOnEnabled] ?: false,
            timerOnHour = prefs[Keys.timerOnHour] ?: 8,
            timerOnMinute = prefs[Keys.timerOnMinute] ?: 0,
            timerOnWeeks = prefs[Keys.timerOnWeeks] ?: 0x7F,
            timerOffEnabled = prefs[Keys.timerOffEnabled] ?: false,
            timerOffHour = prefs[Keys.timerOffHour] ?: 23,
            timerOffMinute = prefs[Keys.timerOffMinute] ?: 0,
            timerOffWeeks = prefs[Keys.timerOffWeeks] ?: 0x7F,
            calRedGain = if (tuned) prefs[Keys.calRedGain] ?: 1f else 1f,
            calGreenGain = if (tuned) prefs[Keys.calGreenGain] ?: 1f else 1f,
            calBlueGain = if (tuned) prefs[Keys.calBlueGain] ?: 1f else 1f,
            calGamma = if (tuned) prefs[Keys.calGamma] ?: 1f else 1f,
            calModel = model,
            presetColors = prefs[Keys.presetColors] ?: "",
        )
        AppLog.t(
            TAG,
            "loaded brightness=${settings.brightness} speed=${settings.speed} " +
                "rgb=${settings.red},${settings.green},${settings.blue} " +
                "dwell=${settings.dwellMs} power=${settings.powerOn} mode=0x%02X ".format(settings.modeCode) +
                "sequence=${settings.sequenceJson.length}b last=${settings.lastDeviceAddress} " +
                "timerOn=${settings.timerOnEnabled}@${settings.timerOnHour}:${settings.timerOnMinute}w${settings.timerOnWeeks} " +
                "timerOff=${settings.timerOffEnabled}@${settings.timerOffHour}:${settings.timerOffMinute}w${settings.timerOffWeeks} " +
                "cal=${settings.calRedGain},${settings.calGreenGain},${settings.calBlueGain},${settings.calGamma} " +
                "calModel=$model presets=${settings.presetColors.length}",
        )
        return settings
    }
}
