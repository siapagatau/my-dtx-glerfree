#include "PadEngine.h"
#include <algorithm>
#include <cmath>
#include <chrono>

bool PadEngine::loadMusic(const int16_t* pcm, int numFrames, int channels) {
    if (pcm == nullptr || numFrames <= 0) return false;

    // Lagu panjang/berat butuh alokasi vector yang gede (lihat catatan di MusicTrack
    // pada PadEngine.h). Kalau device gak punya memori cukup, std::vector::resize()
    // ngelempar std::bad_alloc/std::length_error -> kalau gak ditangkep di sini,
    // exception itu bakal nembus JNI boundary dan bikin seluruh aplikasi force close.
    // Makanya di-try/catch: gagal alokasi cuma bikin fungsi ini return false (lagu
    // lama yang lagi keputer, kalau ada, dibiarin gak keganggu), bukan crash total.
    try {
        MusicTrack track;
        track.totalFrames = numFrames;
        track.data.resize((size_t)numFrames * 2); // selalu disimpen stereo, mono di-duplikat ke L/R
        for (int i = 0; i < numFrames; i++) {
            int16_t l, r;
            if (channels <= 1) {
                l = r = pcm[i];
            } else {
                l = pcm[(size_t)i * channels + 0];
                r = pcm[(size_t)i * channels + 1];
            }
            track.data[(size_t)i * 2 + 0] = l;
            track.data[(size_t)i * 2 + 1] = r;
        }

        std::lock_guard<std::mutex> lock(musicMutex_);
        music_ = std::move(track);
        musicTotalFrames_.store(music_.totalFrames);
        musicPosition_.store(0);
        musicPlaying_.store(false);
        return true;
    } catch (const std::exception&) {
        return false;
    } catch (...) {
        return false;
    }
}

void PadEngine::playMusic() {
    musicPlaying_.store(true);
}

void PadEngine::stopMusic() {
    musicPlaying_.store(false);
}

void PadEngine::seekMusic(double seconds) {
    int64_t frame = (int64_t)(seconds * kMusicSampleRate);
    int64_t total = musicTotalFrames_.load();
    if (frame < 0) frame = 0;
    if (frame > total) frame = total;
    musicPosition_.store(frame);
}

double PadEngine::getMusicPositionSeconds() const {
    return (double)musicPosition_.load() / kMusicSampleRate;
}

double PadEngine::getMusicDurationSeconds() const {
    return (double)musicTotalFrames_.load() / kMusicSampleRate;
}

bool PadEngine::isMusicPlaying() const {
    return musicPlaying_.load();
}

void PadEngine::setKendangVolume(float v) {
    kendangVolume_.store(v);
}

void PadEngine::setMusicVolume(float v) {
    musicVolume_.store(v);
}

void PadEngine::startRecording() {
    std::lock_guard<std::mutex> lock(recordMutex_);
    recordBuffer_.clear();
    recording_.store(true);
}

std::vector<int16_t> PadEngine::stopRecording() {
    recording_.store(false);
    std::lock_guard<std::mutex> lock(recordMutex_);
    // Copy ke vector di sini aman -> ini dipanggil dari thread biasa (bukan audio
    // callback), jadi walau rekamannya panjang gak akan bikin audio glitch.
    std::vector<int16_t> result(recordBuffer_.begin(), recordBuffer_.end());
    recordBuffer_.clear();
    return result;
}

int PadEngine::indexOf(int preset, int pad) const {
    if (preset < 1 || preset > kMaxPresets || pad < 1 || pad > kMaxPads) return -1;
    return (preset - 1) * kMaxPads + (pad - 1);
}

bool PadEngine::openStream() {
    oboe::AudioStreamBuilder builder;
    builder.setDirection(oboe::Direction::Output)
           ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
           ->setSharingMode(oboe::SharingMode::Exclusive)
           ->setFormat(oboe::AudioFormat::Float)
           ->setChannelCount(oboe::ChannelCount::Stereo)
           ->setSampleRate(48000)
           ->setCallback(this);

    // Coba sekali lagi (dengan jeda singkat) sebelum nyerah ke mode Shared.
    // Kenapa: kalau app baru aja ditutup terus dibuka lagi cepet, jalur audio
    // Exclusive dari sesi sebelumnya kadang belum sempurna dilepas sama sistem
    // Android (butuh puluhan ms). Percobaan PERTAMA bisa gagal gara-gara itu,
    // padahal beberapa saat kemudian jalurnya udah kosong lagi. Tanpa retry ini,
    // kegagalan sesaat itu langsung bikin turun ke mode Shared (lewat mixer
    // software biasa) -> itu sebabnya sebelumnya kerasa beda tiap buka ulang:
    // volume dikit lebih keras + delay dikit lebih kerasa, padahal cuma
    // beda jalur audio doang, bukan beda volume yang di-set aplikasi.
    oboe::Result result = builder.openStream(stream_);
    if (result != oboe::Result::OK) {
        std::this_thread::sleep_for(std::chrono::milliseconds(60));
        result = builder.openStream(stream_);
    }
    if (result != oboe::Result::OK) {
        // fallback kalau device gak support exclusive low-latency stream
        builder.setSharingMode(oboe::SharingMode::Shared);
        result = builder.openStream(stream_);
        if (result != oboe::Result::OK) return false;
    }
    stream_->requestStart();
    return true;
}

bool PadEngine::start() {
    if (stream_) return true; // stream udah kebuka -> gak perlu buka lagi (idempoten,
                               // aman dipanggil berkali-kali dari onResume tanpa efek samping)
    return openStream();
}

void PadEngine::stop() {
    // Kalau ada proses reconnect yang lagi jalan, tunggu beres dulu biar
    // gak balapan sama stream_ yang lagi kita reset di sini.
    if (restartThread_.joinable()) {
        restartThread_.join();
    }
    if (stream_) {
        stream_->requestStop();
        stream_->close();
        stream_.reset();
    }
}

void PadEngine::onErrorBeforeClose(oboe::AudioStream *stream, oboe::Result error) {
    // Ini yang biasa kepanggil pas mulai/berhenti screen recording: sistem
    // narik paksa stream low-latency eksklusif buat nge-route audio ke
    // capture pipeline si recorder. Gak perlu ngapa-ngapain di sini selain
    // logging kalau perlu, actual recovery-nya ada di onErrorAfterClose.
    (void)stream;
    (void)error;
}

void PadEngine::onErrorAfterClose(oboe::AudioStream *stream, oboe::Result error) {
    (void)stream;
    (void)error;

    // Hindari numpuk banyak thread restart kalau errornya beruntun.
    bool expected = false;
    if (!restarting_.compare_exchange_strong(expected, true)) return;

    // Buka stream baru di thread terpisah (bukan di audio callback thread)
    // biar gak nge-block dan recovery-nya cepet -- ini yang bikin delay
    // ilang begitu sistem selesai reroute audio buat screen recording.
    if (restartThread_.joinable()) restartThread_.join();
    restartThread_ = std::thread([this]() {
        // stream_ lama udah invalid & closed oleh Oboe sebelum callback ini,
        // jadi aman langsung buka yang baru menggantikannya.
        openStream();
        restarting_.store(false);
    });
}

void PadEngine::loadSample(int preset, int pad, const int16_t* pcm, int numFrames, int channels) {
    int idx = indexOf(preset, pad);
    if (idx < 0) return;

    SampleBuffer buf;
    buf.channels = channels;
    buf.data.resize((size_t)numFrames * channels);
    for (size_t i = 0; i < buf.data.size(); i++) {
        buf.data[i] = pcm[i] / 32768.0f;
    }

    std::lock_guard<std::mutex> lock(samplesMutex_);
    samples_[idx] = std::move(buf);
}

void PadEngine::trigger(int preset, int pad) {
    int idx = indexOf(preset, pad);
    if (idx < 0) return;

    std::lock_guard<std::mutex> lock(samplesMutex_);
    if (samples_[idx].data.empty()) return;

    // Prioritaskan voice yang lagi nganggur (udah kelar muter / belum pernah dipake)
    // biar sample panjang yang masih jalan gak ke-steal cuma gara-gara giliran
    // round-robin nyampe ke slotnya lagi. Round-robin cuma dipake sebagai fallback
    // kalau semua voice bener-bener lagi kepake bareng (jarang, tapi bisa kejadian
    // kalau maen super rame/cepet).
    int v = -1;
    for (int i = 0; i < kMaxVoices; i++) {
        if (!voices_[i].active.load()) {
            v = i;
            break;
        }
    }
    if (v < 0) {
        v = nextVoice_.fetch_add(1) % kMaxVoices;
    }

    voices_[v].buffer = &samples_[idx];
    voices_[v].position = 0;
    voices_[v].active.store(true);
}

oboe::DataCallbackResult PadEngine::onAudioReady(oboe::AudioStream *stream, void *audioData, int32_t numFrames) {
    float *out = static_cast<float*>(audioData);
    int outChannels = stream->getChannelCount();
    std::fill(out, out + (size_t)numFrames * outChannels, 0.0f);

    // try_lock, bukan lock_guard biasa: audio thread ini gak boleh sampe
    // keblokir nunggu loadSample()/trigger() di thread lain. Kalau lagi
    // kebentur, mending skip 1 buffer (senyap sekejap) daripada nge-stall
    // dan bikin delay ke seluruh playback (termasuk yang kerekam layar).
    std::unique_lock<std::mutex> lock(samplesMutex_, std::try_to_lock);
    if (!lock.owns_lock()) return oboe::DataCallbackResult::Continue;

    for (auto &v : voices_) {
        if (!v.active.load() || v.buffer == nullptr) continue;
        int srcChannels = v.buffer->channels;
        int totalFrames = (int)(v.buffer->data.size() / srcChannels);
        float kendangVol = kendangVolume_.load();

        for (int frame = 0; frame < numFrames; frame++) {
            if (v.position >= totalFrames) { v.active.store(false); break; }
            for (int ch = 0; ch < outChannels; ch++) {
                int srcCh = (srcChannels == 1) ? 0 : (ch % srcChannels);
                out[frame * outChannels + ch] += v.buffer->data[(size_t)v.position * srcChannels + srcCh] * kendangVol;
            }
            v.position++;
        }
    }

    // Mix track musik (kalau lagi play) tepat di sini -> sebelum clamp & sebelum
    // capture rekaman, jadi lagu otomatis ikut ke-record bareng pukulan kendang,
    // persis kayak yang kedengeran. try_lock juga di sini biar loadMusic() (bisa
    // makan waktu, filenya bisa gede) gak pernah nge-block audio thread.
    if (musicPlaying_.load()) {
        std::unique_lock<std::mutex> mlock(musicMutex_, std::try_to_lock);
        if (mlock.owns_lock() && !music_.data.empty()) {
            float musicVol = musicVolume_.load();
            int64_t pos = musicPosition_.load();
            int64_t totalFrames = music_.totalFrames;
            for (int frame = 0; frame < numFrames; frame++) {
                if (pos >= totalFrames) {
                    musicPlaying_.store(false); // lagu abis -> auto-stop
                    break;
                }
                for (int ch = 0; ch < outChannels; ch++) {
                    int srcCh = ch % 2; // music_ selalu stereo
                    float sample = music_.data[(size_t)pos * 2 + srcCh] / 32768.0f;
                    out[frame * outChannels + ch] += sample * musicVol;
                }
                pos++;
            }
            musicPosition_.store(pos);
        }
    }

    // soft clamp biar gak crackling kalau beberapa pad numpuk
    for (int i = 0; i < numFrames * outChannels; i++) {
        out[i] = std::max(-1.0f, std::min(1.0f, out[i]));
    }

    // Kalau lagi rekam: tangkep persis buffer yang barusan di-mix di atas (post-clamp),
    // jadi hasil rekaman = persis apa yang kedengeran. try_lock supaya recording gak
    // pernah bikin audio thread nge-stall; kalau kebentur, buffer ini cuma dilewatin
    // (jarang banget kejadian, gak kedengeran di hasil akhir).
    if (recording_.load()) {
        std::unique_lock<std::mutex> recLock(recordMutex_, std::try_to_lock);
        if (recLock.owns_lock()) {
            // push_back ke deque, BUKAN resize+index ke vector: deque nambah data
            // per-chunk dan gak pernah realloc+copy seluruh histori rekaman, jadi
            // biaya per buffer tetep konstan walau rekamannya udah jalan lama.
            size_t samplesThisBuffer = (size_t)numFrames * outChannels;
            for (size_t i = 0; i < samplesThisBuffer; i++) {
                recordBuffer_.push_back((int16_t)std::lround(out[i] * 32767.0f));
            }
        }
    }

    return oboe::DataCallbackResult::Continue;
}
