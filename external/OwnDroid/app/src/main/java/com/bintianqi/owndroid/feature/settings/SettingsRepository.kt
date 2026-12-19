package com.bintianqi.owndroid.feature.settings

import kotlinx.serialization.json.Json
import java.io.File

class SettingsRepository(val file: File) {
    var data: MySettings

    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    init {
        if (file.exists()) {
            data = runCatching { readData() }.getOrElse { MySettings() }
        } else {
            data = MySettings()
            runCatching { write() }
        }
    }

    fun readData(): MySettings {
        return json.decodeFromString(file.readText())
    }

    fun update(block: (MySettings) -> Unit) {
        block(data)
        write()
    }

    fun write() {
        file.writeText(json.encodeToString(data))
    }
}
