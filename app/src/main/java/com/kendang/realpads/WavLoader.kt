package com.kendang.realpads

import android.content.ContentResolver
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class WavData(val pcm: ShortArray, val channels: Int, val sampleRate: Int, val isBass: Boolean)

// Parser WAV PCM 16-bit sederhana. Cukup buat sample drum/kendang pada umumnya.
object WavLoader {
    // Dipakai waktu user milih file lewat SAF (content:// uri)
    fun load(resolver: ContentResolver, uri: Uri): WavData? {
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        return parse(bytes)
    }

    // Dipakai buat decode ulang dari bytes yang udah disimpan di internal storage,
    // atau dari entry zip preset yang baru diimport.
    fun parse(bytes: ByteArray): WavData? {
        if (bytes.size < 44) return null

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = String(bytes, 0, 4, Charsets.US_ASCII)
        val wave = String(bytes, 8, 4, Charsets.US_ASCII)
        if (riff != "RIFF" || wave != "WAVE") return null

        var pos = 12
        var channels = 1
        var sampleRate = 44100
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = bb.getInt(pos + 4)
            val chunkStart = pos + 8
            when (chunkId) {
                "fmt " -> {
                    channels = bb.getShort(chunkStart + 2).toInt()
                    sampleRate = bb.getInt(chunkStart + 4)
                    bitsPerSample = bb.getShort(chunkStart + 14).toInt()
                }
                "data" -> {
                    dataOffset = chunkStart
                    dataSize = chunkSize
                }
            }
            pos = chunkStart + chunkSize + (chunkSize % 2)
        }

        if (dataOffset < 0 || bitsPerSample != 16) return null
        val numSamples = dataSize / 2
        val pcm = ShortArray(numSamples)
        for (i in 0 until numSamples) {
            pcm[i] = bb.getShort(dataOffset + i * 2)
        }
        return WavData(pcm, channels, sampleRate, estimateIsBass(pcm, channels, sampleRate))
    }

    // Estimasi kasar: apakah sample ini "nada rendah" (kick/bass tom, dll) atau bukan
    // (hihat/snare/clap yang lebih terang). Dihitung SEKALI di sini pas sample dimuat,
    // bukan tiap dipukul -> gak ada beban ke audio thread/real-time playback sama
    // sekali, jadi gak mungkin bikin suara lag/delay.
    //
    // Caranya pakai zero-crossing rate (ZCR): berapa kali sinyal ganti tanda (+/-)
    // per detik. Nada rendah alaminya jarang ganti tanda (gelombangnya lebar/lambat),
    // nada tinggi/berisik (hihat, clap) sering banget ganti tanda. Ini heuristik
    // sederhana (bukan analisis frekuensi penuh/FFT), cukup akurat buat bedain
    // kick/bass vs instrumen perkusi yang lebih terang, dan murah secara komputasi.
    private fun estimateIsBass(pcm: ShortArray, channels: Int, sampleRate: Int): Boolean {
        if (pcm.isEmpty() || sampleRate <= 0) return false
        val step = if (channels > 0) channels else 1
        if (pcm.size <= step) return false

        var crossings = 0
        var counted = 0
        var prev = pcm[0].toInt()
        var i = step
        while (i < pcm.size) {
            val cur = pcm[i].toInt()
            if ((prev >= 0) != (cur >= 0)) crossings++
            prev = cur
            counted++
            i += step
        }
        if (counted == 0) return false

        val durationSec = counted.toDouble() / sampleRate
        if (durationSec <= 0.0) return false
        val crossingsPerSecond = crossings / durationSec

        // ZCR kira-kira 2x frekuensi dominan. Ambang ini (400/detik ~ setara
        // frekuensi dominan di bawah ~200Hz) sengaja agak longgar biar kick yang
        // ada sedikit "klik" transient di awal tetap kehitung nada rendah, tapi
        // sample yang jelas terang (hihat/clap/snare) tetap gak kepilih.
        return crossingsPerSecond < 400.0
    }
}
