package com.randaladams.bingocaller

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import java.io.File
import java.util.Locale
import kotlin.concurrent.thread

enum class Character(
    val label: String, val male: Boolean, val pitch: Float = 1f, val rate: Float = 1f,
    val sound: String = "", val effect: VoiceFx.Effect? = null
) {
    WOMAN("Woman", false),
    MAN("Man", true),
    ROBOT("Robot", true, 0.8f, 0.95f, effect = VoiceFx.Effect.ROBOT),
    COW("Cow", false, 0.6f, 0.85f, "Moo!"),
    DOG("Dog", true, 0.85f, 1.1f, "Woof woof!"),
    CAT("Cat", false, 1.6f, 0.95f, "Meow!"),
    DUCK("Duck", false, 1.5f, 1f, "Quack quack!", VoiceFx.Effect.DUCK),
    CHIPMUNK("Chipmunk", false, 2f, 1.15f, "Squeak!"),
    BEAR("Bear", true, 0.45f, 0.85f, "Roar!");

    val isHuman get() = this == WOMAN || this == MAN
}

/** Speaks through the phone's text-to-speech engine. Use from the main thread. */
class Caller(private val context: Context, private val onProblem: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var player: MediaPlayer? = null
    private var hush: AudioTrack? = null
    private var spoken = ""
    private var pending: String? = null
    /** Said after a pause once the current words are finished. */
    private var repeat: String? = null
    private var token = 0
    private var busy = false
    private var busySince = 0L

    var character = Character.WOMAN
    var speed = 1f
    /** Which of the available woman's or man's voices to use. */
    var womanIndex = 0
    var manIndex = 0

    /** True while talking. Gives up after 20 seconds so a stuck engine cannot stall the game. */
    val isBusy get() = busy && SystemClock.elapsedRealtime() - busySince < 20_000

    init { connect(GOOGLE) }

    private fun connect(engine: String?) {
        var self: TextToSpeech? = null
        self = TextToSpeech(context, { status -> main.post { onInit(self, status, engine) } }, engine)
        tts = self
    }

    private fun onInit(engine: TextToSpeech?, status: Int, name: String?) {
        if (engine == null || engine !== tts) return
        if (status != TextToSpeech.SUCCESS) {
            engine.shutdown()
            if (name != null) connect(null) else {
                tts = null
                busy = false
                onProblem("This phone has no speech engine. Install \"Speech Services by Google\" from the Play Store.")
            }
            return
        }
        engine.setAudioAttributes(attributes)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { main.post { finished(id) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) { main.post { failed(id) } }
            override fun onError(id: String?, code: Int) { main.post { failed(id) } }
        })
        val language = engine.setLanguage(Locale.US)
        if (language == TextToSpeech.LANG_MISSING_DATA || language == TextToSpeech.LANG_NOT_SUPPORTED)
            onProblem("English speech is not installed. Add it in your phone's text-to-speech settings.")
        ready = true
        pending?.let { pending = null; speak(it) }
    }

    /** One choice behind "Try a different man" or woman: a phone voice and how high it speaks. */
    class Variant(val voice: Voice?, val pitch: Float)

    /**
     * Phones often list men's voices that are not downloaded and play the same one for all of them.
     * Nothing reports that, so each man also gets his own pitch and always sounds different.
     */
    fun variants(male: Boolean): List<Variant> {
        val list = voices(male)
        if (!male && list.size > 1) return list.map { Variant(it, 1f) }
        // With no known man's voice, start from the default one and lower it.
        val base = if (male && list.isEmpty()) 0.75f else 1f
        return List(maxOf(list.size, PITCHES.size)) {
            Variant(list.getOrNull(if (list.isEmpty()) 0 else it % list.size), base * PITCHES[it % PITCHES.size])
        }
    }

    fun voices(male: Boolean): List<Voice> {
        val all = runCatching { tts?.voices }.getOrNull().orEmpty().filter {
            it.locale.language == "en" && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }
        val home = Locale.getDefault().country
        return all.filter { isMale(it.name) == male }.sortedWith(
            compareBy<Voice> { if (it.locale.country == home) 0 else if (it.locale.country == "US") 1 else 2 }
                .thenByDescending { it.quality }.thenBy { it.name })
    }

    /** Says the words and then, after a pause, the repeat if there is one. Busy until both are done. */
    fun say(words: String, repeat: String? = null) {
        stop()
        this.repeat = repeat
        speak(if (character.sound.isEmpty()) words else "${character.sound} $words")
    }

    private fun speak(text: String) {
        token++
        busy = true
        busySince = SystemClock.elapsedRealtime()
        val engine = tts
        if (engine == null) { busy = false; return }
        if (!ready) { pending = text; return }
        val list = variants(character.male)
        val index = if (character == Character.WOMAN) womanIndex else if (character == Character.MAN) manIndex else 0
        val variant = list[index % list.size]
        val voice = variant.voice
        val pitch = character.pitch * variant.pitch
        if (voice != null) engine.voice = voice else engine.setLanguage(Locale.US)
        engine.setPitch(pitch)
        engine.setSpeechRate(character.rate * speed)
        Log.i(TAG, "say [${character.label}, ${voice?.name}, pitch $pitch] $text")
        val id = token.toString()
        spoken = text
        if (engine.synthesizeToFile(text, Bundle(), file(id), id) != TextToSpeech.SUCCESS) speakDirectly()
    }

    private fun quiet() {
        Log.i(TAG, "quiet")
        val next = repeat
        repeat = null
        if (next == null) { busy = false; return }
        val waiting = token
        // stop() changes the token, which cancels the repeat.
        main.postDelayed({ if (token == waiting) speak(next) }, REPEAT_PAUSE_MS - VoiceFx.LEAD_MS)
    }

    private fun file(id: String) = File(context.cacheDir, "call-$id.wav")

    private fun finished(id: String?) {
        if (id != token.toString()) { id?.let { file(it).delete() }; return }
        val effect = character.effect
        val source = file(id)
        // No file: this was spoken directly.
        if (!source.exists()) { quiet(); return }
        thread {
            runCatching { source.readBytes() }.onSuccess { Log.i(TAG, "raw ${it.size} bytes, ${it.contentHashCode()}") }
            val result = runCatching { VoiceFx.apply(source.readBytes(), effect)?.also { source.writeBytes(it) } }.getOrNull()
            if (result != null) Log.i(TAG, "opening loudness %.2f -> %.2f".format(Locale.US, VoiceFx.openingBefore, VoiceFx.openingAfter))
            main.post { play(id, source) }
        }
    }

    /** Plain speech, for engines that cannot record to a file. */
    private fun speakDirectly() {
        Log.w(TAG, "speaking directly")
        token++
        if (tts?.speak(spoken, TextToSpeech.QUEUE_FLUSH, Bundle(), token.toString()) != TextToSpeech.SUCCESS) busy = false
    }

    /** Keeps the phone's audio running between calls, so it does not fade in on the next letter. */
    fun keepAwake(on: Boolean) {
        hush?.release()
        hush = null
        if (!on) return
        hush = runCatching {
            val sound = VoiceFx.hush(24000)
            AudioTrack.Builder().setAudioAttributes(attributes).setTransferMode(AudioTrack.MODE_STATIC)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(24000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(sound.size * 2).build().apply {
                    write(sound, 0, sound.size)
                    setLoopPoints(0, sound.size, -1)
                    play()
                }
        }.onFailure { Log.w(TAG, "keep awake failed", it) }.getOrNull()
    }

    private fun play(id: String, source: File) {
        if (id != token.toString()) { source.delete(); return }
        val done = { source.delete(); if (id == token.toString()) quiet() }
        try {
            player = MediaPlayer().apply {
                setAudioAttributes(attributes)
                setDataSource(source.path)
                setOnCompletionListener { done() }
                setOnErrorListener { _, _, _ -> done(); true }
                prepare()
                start()
                Log.i(TAG, "playing")
            }
        } catch (e: Exception) {
            Log.w(TAG, "playback failed", e)
            done()
        }
    }

    private fun failed(id: String?) {
        if (id != token.toString()) return
        Log.w(TAG, "speech failed")
        // A file means that recording failed: try once more without one.
        if (file(id).delete()) speakDirectly() else busy = false
    }

    fun stop() {
        token++
        pending = null
        repeat = null
        busy = false
        tts?.stop()
        player?.release()
        player = null
    }

    fun shutdown() { stop(); keepAwake(false); tts?.shutdown(); tts = null }

    companion object {
        const val TAG = "BingoCaller"
        private val PITCHES = floatArrayOf(1f, 0.82f, 1.16f, 0.7f, 0.91f, 1.3f)
        private const val REPEAT_PAUSE_MS = 3000L
        private const val GOOGLE = "com.google.android.tts"
        private val MEN = setOf("iom", "iol", "tpd", "rjs", "gbb", "gbd", "aub", "aud", "end", "ene")
        private val WOMEN = setOf("tpc", "iob", "iog", "tpf", "sfg", "gba", "gbc", "gbg", "aua", "auc", "ena", "enc")

        /** Android does not say whether a voice is a man's or a woman's, so go by the known names. */
        fun isMale(name: String): Boolean? {
            val n = name.lowercase()
            val code = Regex("-x-([a-z]{3})").find(n)?.groupValues?.get(1)
            return when {
                code in MEN -> true
                code in WOMEN -> false
                "female" in n || Regex("smtf\\d").containsMatchIn(n) -> false
                "male" in n || Regex("smtm\\d").containsMatchIn(n) -> true
                else -> null
            }
        }
    }
}
