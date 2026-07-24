package com.kendang.realpads

// Jembatan tipis ke native engine (C++/Oboe). Semua playback beneran
// terjadi di audio thread native, bukan di JVM/UI thread.
object AudioEngine {
    init {
        System.loadLibrary("padengine")
    }

    external fun nativeInit()
    external fun nativeLoadSample(preset: Int, pad: Int, pcm: ShortArray, channels: Int)
    external fun nativeTrigger(preset: Int, pad: Int)
    external fun nativeShutdown()

    // Dipanggil dari onPause/onResume Activity (bukan onCreate/onDestroy) - buat
    // ngelepas jalur audio exclusive begitu app ke-background, dan ambil lagi begitu
    // balik ke depan. Ini yang bikin app FREE & Premium yang diinstall bareng gak
    // rebutan jalur exclusive kalau dibuka gantian: sample yang udah di-load ke pad
    // TETEP ada (gak kayak nativeShutdown yang bongkar semuanya), cuma jalur audio
    // hardware-nya aja yang dilepas-sambung.
    external fun nativePause()
    external fun nativeResume()

    // Rekam mixdown pad (stereo, 48kHz, interleaved) -> dipakai fitur record.
    external fun nativeStartRecording()
    external fun nativeStopRecording(): ShortArray

    // Player lagu latar. PCM harus udah 48kHz (di-resample di MusicLoader.kt
    // sebelum dikirim ke sini) -> ikut kemix & kerekam bareng suara kendang.
    // Return false kalau gagal dimuat ke native engine (mis. device gak punya cukup
    // memori buat lagu yang panjang/berat) -> dipakai buat kasih tau user dengan toast,
    // bukan biarin app crash.
    external fun nativeLoadMusic(pcm: ShortArray, channels: Int): Boolean
    external fun nativePlayMusic()
    external fun nativeStopMusic()
    external fun nativeSeekMusic(seconds: Double)
    external fun nativeGetMusicPosition(): Double
    external fun nativeGetMusicDuration(): Double
    external fun nativeIsMusicPlaying(): Boolean

    // Volume terpisah: kendang (semua pad) vs musik latar.
    external fun nativeSetKendangVolume(volume: Float)
    external fun nativeSetMusicVolume(volume: Float)
}
