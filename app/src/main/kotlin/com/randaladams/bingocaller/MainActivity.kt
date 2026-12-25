package com.randaladams.bingocaller

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private enum class Screen { GAME, CHECK, WINNER, SETTINGS }

    private lateinit var prefs: SharedPreferences
    private lateinit var fonts: Fonts
    private lateinit var caller: Caller
    private val handler = Handler(Looper.getMainLooper())

    private var game = Game()
    private var screen = Screen.GAME
    private var playing = false
    private var resumeAfterSettings = false
    private var nextAt = 0L

    private var interval = 8
    private var twice = true
    private var keepOn = true
    private var speed = 1

    // Parts of the game screen that change while numbers are called.
    private var countText: TextView? = null
    private var window: WindowView? = null
    private var board: BoardView? = null
    private var recent: TextView? = null

    private val ticker = object : Runnable {
        override fun run() {
            if (!playing) return
            val now = SystemClock.elapsedRealtime()
            // After the voice finishes, wait out the rest of the interval, or a moment if none is left.
            if (caller.isBusy) nextAt = maxOf(nextAt, now + BREATH_MS) else if (now >= nextAt) callNext()
            updateGame()
            if (playing) handler.postDelayed(this, 200)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = AudioManager.STREAM_MUSIC
        prefs = getSharedPreferences("bingo", MODE_PRIVATE)
        fonts = Fonts(this)
        interval = prefs.getInt("interval", 8).coerceIn(MIN_SECONDS, MAX_SECONDS)
        twice = prefs.getBoolean("twice", true)
        keepOn = prefs.getBoolean("keepOn", true)
        speed = prefs.getInt("speed", 1).coerceIn(0, 2)
        game = Game.load(prefs.getString("game", null)) ?: Game()
        caller = Caller(this) { toast(it) }
        caller.character = Character.entries.find { it.name == prefs.getString("voice", null) } ?: Character.WOMAN
        caller.womanIndex = prefs.getInt("woman", 0)
        caller.manIndex = prefs.getInt("man", 0)
        caller.speed = SPEEDS[speed]
        show(Screen.GAME)
    }

    /** Calling stops when the app leaves the screen; the numbers so far are kept. */
    override fun onStop() {
        super.onStop()
        resumeAfterSettings = false
        if (playing) stopCalling()
        caller.stop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        caller.shutdown()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when (screen) {
            Screen.GAME -> @Suppress("DEPRECATION") super.onBackPressed()
            Screen.SETTINGS -> closeSettings()
            else -> show(Screen.GAME)
        }
    }

    // ---- Game actions ----

    private fun startCalling(delay: Long = 0) {
        if (game.finished) return
        Log.i(Caller.TAG, "start in $delay ms")
        playing = true
        caller.keepAwake(true)
        nextAt = SystemClock.elapsedRealtime() + delay
        show(Screen.GAME)
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun pauseCalling() {
        playing = false
        handler.removeCallbacks(ticker)
        caller.stop()
        caller.keepAwake(false)
    }

    private fun stopCalling() { pauseCalling(); show(screen) }

    private fun callNext() {
        val n = game.next()
        if (n == null) {
            stopCalling()
            caller.say("That was the last number.")
            return
        }
        prefs.edit().putString("game", game.save()).apply()
        nextAt = SystemClock.elapsedRealtime() + interval * 1000L
        sayNumber(n)
        board?.refresh()
    }

    private fun sayNumber(n: Int) = caller.say(Game.phrase(n), if (twice) Game.digitPhrase(n) else null)

    private fun repeatLast() { game.current?.let { sayNumber(it) } }

    private fun newGame() {
        pauseCalling()
        game = Game()
        prefs.edit().putString("game", game.save()).apply()
        show(Screen.GAME)
    }

    private fun askNewGame() {
        AlertDialog.Builder(this).setTitle("Start a new game?")
            .setMessage("This clears the ${game.count} numbers called so far.")
            .setPositiveButton("New game") { _, _ -> newGame() }
            .setNegativeButton("Cancel", null).show()
    }

    private fun someoneHasBingo() {
        pauseCalling()
        show(Screen.CHECK)
        caller.say("Bingo! Hold your cards while we check.")
    }

    private fun confirmBingo() {
        show(Screen.WINNER)
        caller.say("Bingo confirmed! We have a winner!")
    }

    private fun openSettings() {
        resumeAfterSettings = playing
        pauseCalling()
        show(Screen.SETTINGS)
    }

    private fun closeSettings() {
        caller.stop()
        if (resumeAfterSettings) startCalling(PAUSE_MS) else show(Screen.GAME)
        resumeAfterSettings = false
    }

    // ---- Screens ----

    private fun show(next: Screen) {
        val scroll = if (next == screen && next == Screen.SETTINGS) (settingsScroll?.scrollY ?: 0) else 0
        screen = next
        countText = null; window = null; board = null; recent = null; settingsScroll = null
        val background = when (next) { Screen.WINNER -> RED; Screen.SETTINGS -> WHITE; else -> LIME }
        getWindow().statusBarColor = background
        getWindow().navigationBarColor = background
        @Suppress("DEPRECATION")
        getWindow().decorView.systemUiVisibility = if (next == Screen.WINNER) 0
            else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if ((playing || next == Screen.CHECK) && keepOn) getWindow().addFlags(flag) else getWindow().clearFlags(flag)
        val view = when (next) {
            Screen.GAME -> gameScreen()
            Screen.CHECK -> checkScreen()
            Screen.WINNER -> winnerScreen()
            Screen.SETTINGS -> settingsScreen()
        }
        view.setBackgroundColor(background)
        setContentView(view)
        if (scroll > 0) settingsScroll?.let { it.post { it.scrollTo(0, scroll) } }
    }

    private fun gameScreen(): View = column(16, 4, 16, 16).apply {
        val header = row()
        countText = text("", 20, fonts.bold).also { header.addView(it, weight(1f)) }
        if (!playing && game.count > 0) header.addView(plainButton("New game") { askNewGame() }, size(WRAP_CONTENT, dp(48)))
        header.addView(plainButton("Settings") { openSettings() }, size(WRAP_CONTENT, dp(48)))
        addView(header, size(MATCH_PARENT, dp(52)))

        val top = row()
        window = WindowView(context, fonts).also {
            it.setOnClickListener { repeatLast() }
            top.addView(it, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        if (game.count > 0 || playing) recent = text("", 23, fonts.bold).also {
            top.addView(it, size(dp(84), WRAP_CONTENT).apply { leftMargin = dp(12) })
        }
        addView(top, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        board = BoardView(context, fonts).also {
            it.game = game
            addView(it, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1.75f).apply { topMargin = dp(8); bottomMargin = dp(12) })
        }

        val buttons = row()
        if (!game.finished) {
            val label = if (playing) "■  Stop" else "▶  Start"
            buttons.addView(button(label, INK, WHITE, 23) { if (playing) stopCalling() else startCalling() }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        if (playing || game.count > 0) buttons.addView(
            button("Bingo!", RED, WHITE, 30, fonts.display) { someoneHasBingo() },
            LinearLayout.LayoutParams(0, MATCH_PARENT, 1.5f).apply { if (!game.finished) leftMargin = dp(12) })
        addView(buttons, size(MATCH_PARENT, dp(68)))
        updateGame()
    }

    private fun updateGame() {
        val count = "${game.count} of 75 called"
        countText?.let { if (it.text.toString() != count) it.text = count }
        val seconds = ((nextAt - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)
        window?.show(game.current, when {
            game.finished -> "All 75 numbers called"
            playing && seconds > 0 -> "Next number in $seconds s"
            playing -> "Next number coming up"
            game.count == 0 -> "A new number every $interval seconds"
            else -> "Stopped. Tap here to hear it again"
        })
        val before = game.called.dropLast(1).takeLast(4).reversed().joinToString("\n") { Game.label(it) }
        recent?.let { if (it.text.toString() != before) it.text = before }
    }

    /** The game is paused: show every called number so the card can be read against the board. */
    private fun checkScreen(): View = column(16, 12, 16, 16).apply {
        addView(text("Game paused", 38, fonts.display))
        val last = game.current?.let { ". Last one: ${Game.label(it)}" }.orEmpty()
        addView(text("${game.count} of 75 called$last", 19, fonts.medium))
        addView(BoardView(context, fonts).also { it.game = game },
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(12); bottomMargin = dp(16) })
        addView(button("Confirm bingo", RED, WHITE, 23) { confirmBingo() }, size(MATCH_PARENT, dp(66)))
        addView(button(if (game.finished) "Back to the board" else "Continue game", INK, WHITE, 21) { keepPlaying() },
            size(MATCH_PARENT, dp(60)).apply { topMargin = dp(10) })
    }

    private fun keepPlaying() {
        caller.stop()
        if (game.finished) show(Screen.GAME) else startCalling(PAUSE_MS)
    }

    private fun winnerScreen(): View = column(16, 12, 16, 16).apply {
        val middle = column(0, 0, 0, 0).apply { gravity = Gravity.CENTER }
        middle.addView(text("Bingo!", 92, fonts.display, WHITE).apply { gravity = Gravity.CENTER }, size(MATCH_PARENT, WRAP_CONTENT))
        middle.addView(text("Confirmed after ${game.count} numbers", 22, fonts.medium, WHITE).apply { gravity = Gravity.CENTER },
            size(MATCH_PARENT, WRAP_CONTENT))
        addView(ScrollView(context).apply { isFillViewport = true; addView(middle) }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        addView(button("New game", 0xFFFFFFFF.toInt(), INK, 24) { newGame() }, size(MATCH_PARENT, dp(66)).apply { topMargin = dp(12) })
        if (!game.finished) addView(button("Keep playing for another bingo", RED, WHITE, 19) { keepPlaying() }.apply {
            background = shape(RED, 10, WHITE)
        }, size(MATCH_PARENT, dp(56)).apply { topMargin = dp(12) })
    }

    private var settingsScroll: ScrollView? = null

    private fun settingsScreen(): View {
        val body = column(16, 4, 16, 24)
        fun heading(label: String) = body.addView(text(label, 20, fonts.bold), size(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(26); bottomMargin = dp(8) })
        fun choices(labels: List<String>, selected: Int, pick: (Int) -> Unit) {
            labels.indices.chunked(3).forEach { line ->
                val r = row()
                line.forEachIndexed { i, index ->
                    val on = index == selected
                    r.addView(button(labels[index], if (on) INK else WHITE, if (on) WHITE else INK, 18) { pick(index) }.apply {
                        background = shape(if (on) INK else WHITE, 8, INK)
                        isSelected = on
                    }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = dp(8) })
                }
                body.addView(r, size(MATCH_PARENT, dp(52)).apply { bottomMargin = dp(8) })
            }
        }
        fun check(label: String, value: Boolean, change: (Boolean) -> Unit) = body.addView(CheckBox(this).apply {
            text = label
            typeface = fonts.bold
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20f)
            setTextColor(INK)
            isChecked = value
            setOnCheckedChangeListener { _, on -> change(on) }
        }, size(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(12); }).also { body.getChildAt(body.childCount - 1).minimumHeight = dp(48) }

        val header = row()
        header.addView(plainButton("←") { closeSettings() }.apply { contentDescription = "Back"; setTextSize(TypedValue.COMPLEX_UNIT_DIP, 28f) }, size(dp(48), dp(48)))
        header.addView(text("Settings", 34, fonts.display))
        body.addView(header, size(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(16) })

        val card = column(16, 16, 16, 16).apply { background = shape(LIME, 10) }
        card.addView(text("Time between numbers", 20, fonts.bold))
        val value = text("$interval seconds", 40, fonts.bold)
        card.addView(value)
        card.addView(SeekBar(this).apply {
            contentDescription = "Seconds between numbers"
            max = MAX_SECONDS - MIN_SECONDS
            progress = interval - MIN_SECONDS
            progressTintList = ColorStateList.valueOf(INK)
            thumbTintList = ColorStateList.valueOf(INK)
            progressBackgroundTintList = ColorStateList.valueOf(INK)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) {
                    interval = p + MIN_SECONDS
                    value.text = "$interval seconds"
                    prefs.edit().putInt("interval", interval).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, size(MATCH_PARENT, dp(48)))
        card.addView(text("If each number is said twice, there are 3 seconds between the two, so the shortest possible time is about 7 seconds.", 16, fonts.medium))
        body.addView(card)

        heading("Voice")
        choices(Character.entries.map { it.label }, caller.character.ordinal) {
            caller.character = Character.entries[it]
            prefs.edit().putString("voice", caller.character.name).apply()
            show(Screen.SETTINGS)
            sample()
        }
        if (caller.character.isHuman) body.addView(button(otherLabel(), LIME, INK, 18) { otherVoice() }, size(MATCH_PARENT, dp(52)))

        heading("Voice speed")
        choices(listOf("Slow", "Normal", "Fast"), speed) {
            speed = it
            caller.speed = SPEEDS[it]
            prefs.edit().putInt("speed", it).apply()
            show(Screen.SETTINGS)
            sample()
        }
        check("Say each number twice", twice) { twice = it; prefs.edit().putBoolean("twice", it).apply() }
        check("Keep screen on while calling", keepOn) { keepOn = it; prefs.edit().putBoolean("keepOn", it).apply() }

        return ScrollView(this).apply { addView(body); settingsScroll = this }
    }

    private fun sample() = caller.say(Game.phrase(14))

    private fun otherLabel(): String {
        val male = caller.character == Character.MAN
        val count = caller.variants(male).size
        val now = (if (male) caller.manIndex else caller.womanIndex) % count + 1
        return "Try a different ${caller.character.label.lowercase()} ($now of $count)"
    }

    private fun otherVoice() {
        val male = caller.character == Character.MAN
        val count = caller.variants(male).size
        if (male) caller.manIndex = (caller.manIndex + 1) % count else caller.womanIndex = (caller.womanIndex + 1) % count
        prefs.edit().putInt("man", caller.manIndex).putInt("woman", caller.womanIndex).apply()
        show(Screen.SETTINGS)
        sample()
    }

    // ---- Small view helpers ----

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun size(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)
    private fun weight(w: Float) = LinearLayout.LayoutParams(0, WRAP_CONTENT, w)
    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private fun column(l: Int, t: Int, r: Int, b: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(l), dp(t), dp(r), dp(b))
    }

    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun text(s: String, size: Int, face: Typeface, color: Int = INK) = TextView(this).apply {
        text = s
        typeface = face
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
    }

    private fun shape(fill: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        stroke?.let { setStroke(dp(2), it) }
    }

    private fun button(label: String, fill: Int, color: Int, size: Int, face: Typeface = fonts.bold, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        typeface = face
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
        setPadding(dp(4), 0, dp(4), 0)
        minWidth = 0
        minimumWidth = 0
        stateListAnimator = null
        background = RippleDrawable(ColorStateList.valueOf(0x40808080), shape(fill, 10), null)
        setOnClickListener { action() }
    }

    private fun plainButton(label: String, action: () -> Unit) = button(label, 0, INK, 17, action = action).apply { setPadding(dp(10), 0, dp(10), 0) }

    private companion object {
        val SPEEDS = floatArrayOf(0.75f, 0.95f, 1.2f)
        const val PAUSE_MS = 3000L
        const val BREATH_MS = 1000L
        const val MIN_SECONDS = 5
        const val MAX_SECONDS = 30
    }
}
