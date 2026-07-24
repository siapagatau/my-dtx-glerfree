package com.kendang.realpads

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// Nyimpen sample WAV mentah (raw bytes) di internal storage app, per preset & per pad,
// biar begitu apk dibuka lagi semua suara yang udah di-set gak ilang.
// Struktur: filesDir/samples/p{preset}/pad{pad}.wav
object PresetStorage {
    const val MAX_PRESET = 4
    const val MAX_PAD = 12

    private fun presetDir(context: Context, preset: Int): File =
        File(File(context.filesDir, "samples"), "p$preset")

    private fun padFile(context: Context, preset: Int, pad: Int): File =
        File(presetDir(context, preset), "pad$pad.wav")

    // File penanda kosong (isinya cuma "1") buat nandain pad ini kedengeran nada
    // rendah/kick -> dipakai buat micu efek getar layar (GLER). Disimpen terpisah
    // dari file .wav-nya biar gampang, gak perlu format file WAV/JSON tambahan.
    private fun bassFile(context: Context, preset: Int, pad: Int): File =
        File(presetDir(context, preset), "pad$pad.bass")

    fun setBassFlag(context: Context, preset: Int, pad: Int, isBass: Boolean) {
        val f = bassFile(context, preset, pad)
        if (isBass) {
            f.parentFile?.mkdirs()
            f.writeText("1")
        } else if (f.exists()) {
            f.delete()
        }
    }

    fun isBassPad(context: Context, preset: Int, pad: Int): Boolean = bassFile(context, preset, pad).exists()

    // Simpen raw bytes WAV ke disk begitu user assign suara ke sebuah pad.
    fun saveSample(context: Context, preset: Int, pad: Int, bytes: ByteArray) {
        val file = padFile(context, preset, pad)
        file.parentFile?.mkdirs()
        file.writeBytes(bytes)
    }

    // Dipanggil sekali pas app start: baca semua file yang ada di disk lalu
    // langsung load ke native engine, jadi semua preset balik seperti sebelum apk ditutup.
    // onPadLoaded dipanggil buat tiap pad yang berhasil dimuat, ngasih tau juga apakah
    // pad itu nada rendah/kick (dibaca dari file penanda .bass, bukan dihitung ulang -
    // sudah dihitung sekali pas pertama kali sample-nya di-assign).
    fun loadAllIntoEngine(context: Context, onPadLoaded: (preset: Int, pad: Int, isBass: Boolean) -> Unit = { _, _, _ -> }) {
        for (preset in 1..MAX_PRESET) {
            for (pad in 1..MAX_PAD) {
                val file = padFile(context, preset, pad)
                if (!file.exists()) continue
                val wav = WavLoader.parse(file.readBytes()) ?: continue
                AudioEngine.nativeLoadSample(preset, pad, wav.pcm, wav.channels)
                onPadLoaded(preset, pad, isBassPad(context, preset, pad))
            }
        }
    }

    // Cek apakah sebuah preset punya minimal satu pad yang udah diisi suara.
    fun presetHasAnySample(context: Context, preset: Int): Boolean {
        val dir = presetDir(context, preset)
        val files = dir.listFiles() ?: return false
        return files.any { it.isFile }
    }

    // Export semua pad dari 1 preset jadi 1 file .zip (entry: pad1.wav, pad2.wav, dst).
    // Return jumlah pad yang berhasil di-export.
    fun exportPreset(context: Context, preset: Int, out: OutputStream): Int {
        var count = 0
        ZipOutputStream(out).use { zip ->
            for (pad in 1..MAX_PAD) {
                val file = padFile(context, preset, pad)
                if (!file.exists()) continue
                zip.putNextEntry(ZipEntry("pad$pad.wav"))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
                count++
            }
        }
        return count
    }

    // Import file .zip hasil export ke sebuah preset: nulis tiap entry ke disk
    // lalu langsung load-in ke native engine. Return jumlah pad yang berhasil dimuat.
    // onPadLoaded sama fungsinya kayak di loadAllIntoEngine, dipanggil per pad yang
    // berhasil di-import.
    fun importPreset(context: Context, preset: Int, input: InputStream, onPadLoaded: (pad: Int, isBass: Boolean) -> Unit = { _, _ -> }): Int {
        var count = 0
        ZipInputStream(input).use { zip ->
            var entry: ZipEntry? = zip.nextEntry
            while (entry != null) {
                val name = entry.name
                val match = Regex("""pad(\d+)\.wav$""").find(name)
                val pad = match?.groupValues?.get(1)?.toIntOrNull()
                if (pad != null && pad in 1..MAX_PAD) {
                    val bytes = zip.readBytes()
                    val wav = WavLoader.parse(bytes)
                    if (wav != null) {
                        saveSample(context, preset, pad, bytes)
                        setBassFlag(context, preset, pad, wav.isBass)
                        AudioEngine.nativeLoadSample(preset, pad, wav.pcm, wav.channels)
                        onPadLoaded(pad, wav.isBass)
                        count++
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return count
    }
}
