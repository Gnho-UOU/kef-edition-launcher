package dev.home.kefedition

import android.animation.ValueAnimator
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors

// shortcut: laid out in pixels for a 1920x1080 UI, which this TV uses; scale the root for other sizes.
class MainActivity : Activity() {

    private class App(val component: ComponentName, val name: String, val art: Bitmap, val logo: Bitmap?)

    // Separate threads, so that neither the app list nor a slow weather answer holds back the pictures.
    private val pictures = Executors.newFixedThreadPool(3)
    private val appList = Executors.newSingleThreadExecutor()
    private val net = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("home", Context.MODE_PRIVATE) }
    private val fonts by lazy { Fonts(this) }
    private val weather by lazy { WeatherSource(this) }
    private val greetings by lazy { readGreetings() }

    private lateinit var stage: FrameLayout
    private lateinit var home: FrameLayout
    private lateinit var lead: LeadView
    private lateinit var volume: VolumeView
    private lateinit var songText: SongView
    private lateinit var cone: ConeView
    private lateinit var played: PlayedView
    private lateinit var buttons: SongButtons
    private lateinit var dock: FrameLayout
    private lateinit var status: FrameLayout
    private lateinit var wifi: PillView
    private lateinit var allApps: FrameLayout
    private lateinit var grid: FrameLayout

    private var apps = emptyList<App>()
    private var light: Light? = null
    private var greetingSlot = -1
    private var woken = false // just powered on or out of sleep
    private var wokenAt = 0L
    private var film: FilmView? = null
    private var resumed = false
    private var introRunning = false
    private val songs by lazy { SongSource(this) { onSong() } }
    private var song: Song? = null
    private var songMove: ValueAnimator? = null
    private var restMove: ValueAnimator? = null
    private var restTo = 0f
    private var coverRun = 0
    private var coverArt: Bitmap? = null // what the cone shows now, and in which light
    private var coverLight: Light? = null
    private var coverShown = false
    @Volatile private var introRun = 0

    // ---- lifecycle

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        buildViews()
        val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)
        woken = prefs.getInt("introBoot", -1) != boot
        prefs.edit().putInt("introBoot", boot).apply()

        registerReceiver(onPackages, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED); addDataScheme("package")
        })
        registerReceiver(onScreenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        registerReceiver(onScreenOn, IntentFilter(Intent.ACTION_SCREEN_ON))
        loadApps()
    }

    override fun onDestroy() {
        unregisterReceiver(onPackages)
        unregisterReceiver(onScreenOff)
        unregisterReceiver(onScreenOn)
        listOf(pictures, appList, net).forEach { it.shutdownNow() }
        super.onDestroy()
    }

    override fun onStart() {
        super.onStart()
        registerReceiver(onTick, IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK); addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
        })
        registerReceiver(onWifi, IntentFilter().apply {
            addAction(WifiManager.RSSI_CHANGED_ACTION); addAction(WifiManager.NETWORK_STATE_CHANGED_ACTION)
        })
        registerReceiver(onVolume, volumeChanges())
        VolumeService.onGoal = ::showVolume
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(onSpeakers, null)
        songs.start()
        song = songs.song()
        placeSong(if (song == null) 0f else 1f) // no change of places in sight
        song?.let(songText::show)
        offerButtons()
        restMove?.cancel()
        restTo = if (song?.playing == false) 1f else 0f
        placeRest(restTo)
        onSecond.run()
        onNeedle.run()
        greetingSlot = -1 // a new greeting each time the home screen comes back
        playIntro()
        tick()
        showWifi()
        showVolume()
    }

    override fun onStop() {
        unregisterReceiver(onTick)
        unregisterReceiver(onWifi)
        unregisterReceiver(onVolume)
        VolumeService.onGoal = null
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(onSpeakers)
        songs.stop()
        songText.removeCallbacks(onSecond)
        played.removeCallbacks(onNeedle)
        songText.removeCallbacks(songOver)
        songText.removeCallbacks(coverLate)
        songMove?.cancel()
        dropCover()
        if (song == null) buttons.release()
        film = null
        stage.removeAllViews() // the light is played again on return, so the picture need not stay in memory
        super.onStop()
    }

    override fun onResume() { super.onResume(); resumed = true; noteDial() }
    override fun onPause() { resumed = false; noteDial(); super.onPause() }
    private fun noteDial() {
        VolumeService.homePicture = light?.takeIf { resumed && allApps.visibility != View.VISIBLE }?.let(::imageOf) ?: 0
        moveCone()
    }

    override fun onNewIntent(intent: Intent?) { // Home pressed while already here
        super.onNewIntent(intent)
        // "am start -n dev.home.kefedition/.MainActivity --ez intro true" replays the film. Never add -S: it switches the volume service off.
        if (intent?.getBooleanExtra("intro", false) == true) { woken = true; wokenAt = 0; playIntro() }
        closeAllApps()
        dock.getChildAt(0)?.requestFocus()
    }

    /** Any button ends the film. The volume buttons keep their work. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val playing = film ?: return super.dispatchKeyEvent(e)
        if (e.keyCode in VOLUME_KEYS) return super.dispatchKeyEvent(e)
        if (e.action == KeyEvent.ACTION_DOWN) playing.skip()
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = closeAllApps() // a home screen never exits

    private fun receiver(block: () -> Unit) = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = block()
    }

    private val onTick = receiver { tick() }
    private val onWifi = receiver { showWifi() }
    private val onVolume = receiver { showVolume() }

    // After power-on the speakers connect a few seconds later than the home screen appears.
    private val onSpeakers = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = showVolume()
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = showVolume()
    }
    private val onPackages = receiver { loadApps() }
    private val onScreenOff = receiver { woken = true; wokenAt = 0 }
    private val onScreenOn = receiver { wokenAt = SystemClock.elapsedRealtime() }

    // ---- layout

    private fun buildViews() {
        val root = FrameLayout(this)
        stage = FrameLayout(this)
        home = FrameLayout(this)
        lead = LeadView(this, fonts)
        volume = VolumeView(this, fonts)
        songText = SongView(this, fonts)
        cone = ConeView(this)
        played = PlayedView(this)
        buttons = SongButtons(this, fonts).apply {
            id = View.generateViewId()
            isFocusable = false
            onSkip = songs::skip
            setOnClickListener { if (playing) songs.pause() else songs.play() }
        }
        dock = FrameLayout(this).apply { clipChildren = false }
        status = FrameLayout(this).apply {
            clipChildren = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS // until the dock has taken the first focus
        }
        // Only as large as needed: each one becomes a GPU layer while it fades in.
        home.clipChildren = false
        home.addView(cone, ConeView.AREA.run { FrameLayout.LayoutParams(width(), height()).also { it.leftMargin = left; it.topMargin = top } })
        home.addView(played, FrameLayout.LayoutParams(PlayedView.W, PlayedView.H).apply { leftMargin = PlayedView.LEFT; topMargin = PlayedView.TOP })
        home.addView(buttons, FrameLayout.LayoutParams(SongButtons.W, SongButtons.H).apply { leftMargin = SongButtons.LEFT })
        home.addView(songText, FrameLayout.LayoutParams(SongView.W, SongView.H).apply { topMargin = SongView.TOP })
        home.addView(lead, FrameLayout.LayoutParams(1000, 420).apply { topMargin = LeadView.TOP })
        home.addView(volume, FrameLayout.LayoutParams(VolumeView.W, VolumeView.H).apply {
            leftMargin = VolumeView.LEFT; topMargin = VolumeView.TOP
        })
        home.addView(dock, FrameLayout.LayoutParams(MATCH, 1080 - DOCK_TOP).apply { topMargin = DOCK_TOP })
        home.addView(status, FrameLayout.LayoutParams(900, 130, Gravity.TOP or Gravity.END))

        wifi = PillView(this, fonts, null).apply {
            setOnClickListener { open(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        }
        val saver = PillView(this, fonts, getDrawable(R.drawable.ic_saver)).apply {
            contentDescription = "화면 보호기"
            setOnClickListener { open(Intent().setClassName("com.android.systemui", "com.android.systemui.Somnambulator")) }
        }
        val gear = PillView(this, fonts, getDrawable(R.drawable.ic_settings)).apply {
            contentDescription = "설정"
            setOnClickListener { open(Intent(Settings.ACTION_SETTINGS)) }
        }
        wifi.id = View.generateViewId()
        buttons.nextFocusUpId = wifi.id
        listOf(gear to 96, saver to 164, wifi to 232).forEach { (v, right) ->
            v.nextFocusDownId = buttons.id // without a song they are no target, and the dock is next
            status.addView(v, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP or Gravity.END).apply {
                topMargin = 58 - PillView.M; marginEnd = right - PillView.M
            })
        }

        grid = FrameLayout(this).apply { clipChildren = false; clipToPadding = false; setPadding(0, 150, 0, 60) }
        allApps = FrameLayout(this).apply {
            background = GradientDrawable().apply { // opaque, so the home screen behind costs nothing
                gradientType = GradientDrawable.RADIAL_GRADIENT
                colors = intArrayOf(0xFF1D1613.toInt(), 0xFF070606.toInt())
                gradientRadius = 1300f
                setGradientCenter(.66f, 0f)
            }
            visibility = View.GONE
            addView(ScrollView(context).apply {
                clipChildren = false; isVerticalScrollBarEnabled = false; isFocusable = false
                addView(grid, ViewGroup.LayoutParams(MATCH, WRAP))
            }, full())
            addView(caption("모든 앱", 38f, INK), at(96, 62))
            addView(caption("길게 누르면 홈에 추가하거나 뺄 수 있어요", 21f, DIM), at(262, 76))
        }

        root.addView(stage, full()); root.addView(home, full()); root.addView(allApps, full())
        setContentView(root)
    }

    private fun caption(s: String, size: Float, color: Int) = TextView(this).apply {
        text = s; typeface = fonts.face(500, size); setTextColor(color); includeFontPadding = false
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, size)
    }

    private fun full() = FrameLayout.LayoutParams(MATCH, MATCH)
    private fun at(x: Int, y: Int) = FrameLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = x; topMargin = y }

    // ---- clock, greeting, weather, lighting

    private fun tick() {
        val now = LocalDateTime.now()
        lead.date = now.format(DATE)
        lead.time = now.format(TIME)
        val slot = greetings.slotStart(now.hour)
        if (slot != greetingSlot) {
            greetingSlot = slot
            val line = greetings.pick(now.hour, now.dayOfWeek.value >= 6, prefs.getString("greeting", null))
            prefs.edit().putString("greeting", line).apply()
            lead.name = greetings.name
            lead.greeting = line
        }
        if (song?.playing == false) onSong() // paused for too long?
        showWeather()
        if (!introRunning) showLight(lightFor(now.hour))
        net.execute {
            weather.refresh(System.currentTimeMillis())
            runOnUiThread { showWeather() }
        }
    }

    private fun showWeather() {
        val w = weather.cached(System.currentTimeMillis())
        lead.weather = w
        lead.weatherIcon = w?.let { getDrawable(iconOf(it)) }
        lead.refresh()
    }

    private fun iconOf(w: Weather) = when (w.sky) {
        Sky.CLEAR -> if (w.isDay) R.drawable.w_sun else R.drawable.w_moon
        Sky.PARTLY -> if (w.isDay) R.drawable.w_partly_day else R.drawable.w_partly_night
        Sky.CLOUDY -> R.drawable.w_cloud
        Sky.FOG -> R.drawable.w_fog
        Sky.DRIZZLE, Sky.RAIN -> R.drawable.w_rain
        Sky.SNOW -> R.drawable.w_snow
        Sky.THUNDER -> R.drawable.w_thunder
    }

    private fun imageOf(l: Light) = when (l) {
        Light.MORNING -> R.drawable.bg_morning
        Light.DAY -> R.drawable.bg_day
        Light.EVENING -> R.drawable.bg_evening
        Light.NIGHT -> R.drawable.bg_night
    }

    private fun decode(id: Int): Bitmap =
        BitmapFactory.decodeResource(resources, id, BitmapFactory.Options().apply {
            inScaled = false
            inPreferredConfig = Bitmap.Config.HARDWARE // goes to the GPU here, not during the animation
        })

    private fun layer(b: Bitmap) = ImageView(this).apply {
        setImageBitmap(b); scaleType = ImageView.ScaleType.FIT_XY; alpha = 0f
        stage.addView(this, full())
    }

    /** Drops the pictures that this one now hides. */
    private fun dropBelow(v: View) { stage.indexOfChild(v).let { if (it > 0) stage.removeViews(0, it) } }

    private fun showLight(next: Light) {
        if (next == light) return
        val first = light == null
        light = next
        noteDial()
        showCover()
        pictures.execute {
            val b = decode(imageOf(next))
            runOnUiThread {
                val v = layer(b)
                v.animate().alpha(1f).setDuration(if (first) 250 else 2500).withEndAction { dropBelow(v) }
            }
        }
    }

    /** After power-on or sleep the film, else the light waking up on the driver. The interface follows. */
    private fun playIntro() {
        val run = ++introRun // leaving and coming back quickly starts it again
        // Another app may have been in front after waking: then coming home later is an ordinary return.
        val filmed = woken && (wokenAt == 0L || SystemClock.elapsedRealtime() - wokenAt < 15_000)
        woken = false
        introRunning = true
        stage.removeAllViews()
        listOf(cone, played, buttons).forEach { it.animate().cancel(); it.alpha = 0f }
        // Drawn into pictures now, in the dark. Made as they appear, they would hold up the light for some frames.
        for (v in interfaceParts()) { v.animate().cancel(); v.alpha = if (filmed) 0f else UNSEEN; v.setLayerType(View.LAYER_TYPE_HARDWARE, null) }
        lead.translationX = -28f
        songText.translationX = -28f
        dock.translationY = 34f
        if (filmed) playFilm(run) else playSweep(run, 250)
    }

    /** The film has the sweep of light in it, made from the same pictures, and ends with driver and logo where the home screen has them. */
    private fun playFilm(run: Int) {
        light = null
        noteDial() // the volume shows its own dial over the film
        film = FilmView(this) { whole ->
            film = null
            if (run != introRun) return@FilmView
            if (!whole) return@FilmView playSweep(run, 250) // skipped or not playable
            showInterface(0)
            read(run, imageOf(setLight())) { arrive(run, layer(it), 0) }
        }.also { stage.addView(it, full()) }
    }

    private fun playSweep(run: Int, uiDelay: Long) {
        val target = setLight()
        val sweep = SweepView(this)
        stage.addView(sweep, FrameLayout.LayoutParams(SweepView.W, SweepView.H).apply { leftMargin = SweepView.LEFT })
        showInterface(uiDelay)
        SWEEP.forEachIndexed { i, id -> read(run, id) { sweep.add(i, it) } }
        read(run, imageOf(target)) { arrive(run, layer(it), sweep.startedAt + SweepView.MS - 350 - SystemClock.uptimeMillis()) }
    }

    private fun setLight() = lightFor(LocalDateTime.now().hour).also { light = it; noteDial() }

    private fun read(run: Int, id: Int, use: (Bitmap) -> Unit) = pictures.execute { // skipped once a newer run has started
        if (run != introRun) return@execute
        val b = decode(id)
        runOnUiThread { if (run == introRun) use(b) }
    }

    /** The picture of the home screen takes over from what plays below it. */
    private fun arrive(run: Int, v: View, wait: Long) {
        val speed = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        v.postDelayed({
            v.animate().alpha(1f).setDuration((800 / speed.coerceAtLeast(.1f)).toLong())
                .withEndAction { dropBelow(v); if (run == introRun) { introRunning = false; tick(); showCover() } }
        }, wait.coerceAtLeast(0))
    }

    private fun interfaceParts() = listOf(lead, songText, volume, status, dock)

    private fun showInterface(delay: Long) {
        for (v in listOf(lead, songText)) v.animate().alpha(1f).translationX(0f).setStartDelay(delay).setDuration(650).setInterpolator(EASE)
        for (v in listOf(cone, played, buttons)) v.animate().alpha(1f).setStartDelay(delay + 450).setDuration(600)
        dock.animate().alpha(1f).translationY(0f).setStartDelay(delay + 100).setDuration(650).setInterpolator(EASE)
        status.animate().alpha(1f).setStartDelay(delay + 250).setDuration(500)
        volume.animate().alpha(1f).setStartDelay(delay + 450).setDuration(600)
    }

    // ---- the song that is playing

    private val songOver: Runnable = Runnable {
        song = null; offerButtons(); moveSong(0f); moveCone()
        songText.postDelayed(longOver, 60_000) // it may go on in a moment
    }
    private val longOver = Runnable { dropCover(); buttons.release() }

    private fun dropCover() {
        songText.removeCallbacks(longOver)
        coverRun++; coverShown = false; coverArt = null; cone.clear()
    }
    private val onSecond = object : Runnable {
        override fun run() {
            val s = song ?: return
            val at = s.position()
            songText.time = if (s.length > 0) "${minutes(at)}  /  ${minutes(s.length)}" else ""
            songText.removeCallbacks(this)
            if (s.playing) songText.postDelayed(this, 1000 - at % 1000)
        }
    }

    private val onNeedle = object : Runnable {
        override fun run() {
            val s = song ?: return
            played.show(if (s.length > 0) s.position() / s.length.toFloat() else 0f)
            played.removeCallbacks(this)
            if (s.playing) played.postDelayed(this, 100)
        }
    }

    private fun onSong() {
        songText.removeCallbacks(songOver)
        val s = songs.song()
        if (s == null) { if (song != null) songText.postDelayed(songOver, if (buttons.hasFocus()) 4000 else 1500); return } // not for the gap between two songs
        songText.removeCallbacks(longOver)
        val first = song == null
        song = s
        offerButtons()
        moveRest(if (s.playing) 0f else 1f)
        songText.show(s)
        onSecond.run()
        onNeedle.run()
        if (first) moveSong(1f)
        showCover()
    }

    private fun placeSong(at: Float) { lead.song = at; songText.part = at; cone.part = at; played.part = at }

    /** The driver takes the focus only while there is a song, and never before the dock has had it. */
    private fun offerButtons() {
        val on = song != null && dock.childCount > 0
        buttons.playing = song?.playing != false
        if (on == buttons.isFocusable) return
        if (on) pictures.execute(buttons::prepare)
        else if (buttons.hasFocus()) (dock.findViewById<View>(buttons.nextFocusDownId) ?: dock.getChildAt(0))?.requestFocus()
        buttons.isFocusable = on
    }

    private fun placeRest(at: Float) { songText.rest = at; cone.rest = at; played.rest = at }

    private fun moveRest(to: Float) {
        if (to == restTo) return
        restTo = to
        restMove?.cancel()
        restMove = ValueAnimator.ofFloat(cone.rest, to).apply {
            duration = 600; interpolator = EASE
            addUpdateListener { placeRest(it.animatedValue as Float) }
            start()
        }
    }
    private fun moveSong(to: Float) {
        songMove?.cancel()
        songMove = ValueAnimator.ofFloat(cone.part, to).apply {
            duration = 800; interpolator = EASE
            addUpdateListener { placeSong(it.animatedValue as Float) }
            start()
        }
    }

    /** The cone follows the bass, but only while it can be seen. */
    private fun moveCone() {
        cone.moving = resumed && song?.playing == true && !introRunning && allApps.visibility != View.VISIBLE
        // What stands still around it is then kept as pictures, or each frame would draw every line and letter again.
        for (v in interfaceParts() + played) v.setLayerType(if (cone.moving || introRunning) View.LAYER_TYPE_HARDWARE else View.LAYER_TYPE_NONE, null)
    }

    /** After the light has passed over the driver, the cover spreads on it. */
    private fun showCover() {
        moveCone()
        songText.removeCallbacks(coverLate)
        if (song?.art != null) paintCover() else if (song != null) songText.postDelayed(coverLate, 1500) // often the cover comes a little later
    }

    private val coverLate = Runnable { paintCover() }

    private fun paintCover() {
        val art = song?.art
        val now = light
        if (introRunning || song == null || now == null) return
        val run = ++coverRun
        val same = coverShown && now == coverLight
        val shown = coverArt
        pictures.execute {
            if (same && (art === shown || art != null && shown != null && shown.sameAs(art))) return@execute
            val d = ConeView.paint(this, art, imageOf(now))
            runOnUiThread { if (run == coverRun) { coverArt = art; coverLight = now; coverShown = true; cone.show(d) } else d.free() }
        }
    }

    // ---- volume

    private fun showVolume() = volume.show(volume())

    // ---- Wi-Fi

    private fun showWifi() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true) {
            wifi.text = "유선 연결"; wifi.level = 4
        } else {
            val wm = applicationContext.getSystemService(WifiManager::class.java)
            @Suppress("DEPRECATION") val info = wm.connectionInfo
            if (info == null || info.networkId == -1 && caps == null) {
                wifi.text = "연결 안 됨"; wifi.level = 0
            } else {
                // Android hides the name when the location permission or location itself is off.
                wifi.text = info.ssid.removeSurrounding("\"").takeUnless { it == WifiManager.UNKNOWN_SSID } ?: "Wi-Fi"
                wifi.level = (wm.calculateSignalLevel(info.rssi) * 4 / wm.maxSignalLevel).coerceIn(1, 4)
            }
        }
        wifi.contentDescription = "와이파이 ${wifi.text}, 신호 ${wifi.level}칸"
    }

    // ---- apps

    private fun loadApps() = appList.execute {
        TileView.prepare(fonts, 213, 119)
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
        val pinned = pins
        val (first, rest) = packageManager.queryIntentActivities(q, 0)
            .filter { it.activityInfo.packageName !in HIDDEN }
            .partition { it.activityInfo.packageName in pinned }
        val docked = first.map(::readApp)
        runOnUiThread { show(docked) } // the dock does not wait for the other apps
        val all = (docked + rest.map(::readApp)).sortedBy { it.name.lowercase() }
        runOnUiThread {
            apps = all
            if (allApps.visibility == View.VISIBLE) fillGrid()
        }
    }

    private fun show(docked: List<App>) {
        apps = docked + apps.filter { it.component.packageName !in pins } // a removed app must leave the dock
        fillDock()
    }

    private fun readApp(r: ResolveInfo): App {
        val info = r.activityInfo
        val w = 300; val h = 168
        val art = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val banner: Drawable? = info.loadBanner(packageManager) ?: info.applicationInfo.loadBanner(packageManager)
        val logo: Bitmap?
        if (banner != null) {
            banner.setBounds(0, 0, w, h); banner.draw(Canvas(art))
            val px = IntArray(w * h).also { art.getPixels(it, 0, w, 0, 0, w, h) }
            logo = copperLogo(px, w, h)?.let { Bitmap.createBitmap(it, w, h, Bitmap.Config.ARGB_8888).onGpu() }
        } else {
            Canvas(art).apply {
                drawColor(0xFF211E1D.toInt())
                r.loadIcon(packageManager).apply { setBounds(102, 36, 198, 132) }.draw(this)
            }
            logo = null
        }
        return App(ComponentName(info.packageName, info.name), r.loadLabel(packageManager).toString(), art.onGpu(), logo)
    }

    private var pins: List<String>
        get() = prefs.getString("dock", null)?.split("\n")?.filter { it.isNotEmpty() } ?: DEFAULT_DOCK
        set(v) = prefs.edit().putString("dock", v.joinToString("\n")).apply()

    private fun tile(app: App, w: Int, h: Int, nameAlways: Boolean) = TileView(this, w, h, fonts, nameAlways).apply {
        name = app.name; logo = app.logo; art = app.art
        setOnClickListener { open(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER).setComponent(app.component)) }
    }

    private fun fillDock() {
        val focused = dock.indexOfChild(dock.focusedChild)
        val elsewhere = status.hasFocus() || buttons.hasFocus() // asked now: without the cards it goes to one of them
        dock.removeAllViews()
        val shown = pins.mapNotNull { p -> apps.find { it.component.packageName == p } }
        val tiles = shown.map { tile(it, 213, 119, false) } + TileView(this, 213, 119, fonts, false).apply {
            name = "모든 앱"; glyph = getDrawable(R.drawable.ic_apps)
            setOnClickListener { openAllApps() }
        }
        tiles.forEachIndexed { i, t ->
            t.id = View.generateViewId()
            t.nextFocusUpId = buttons.id
            t.setOnFocusChangeListener { v, on -> if (on) buttons.nextFocusDownId = v.id } // and back to where one came from
            dock.addView(t, at((125 + i * 242.9f).toInt() - TileView.PAD, 838 - DOCK_TOP - TileView.PAD))
        }
        if (allApps.visibility != View.VISIBLE && !elsewhere) {
            dock.getChildAt(focused.coerceIn(0, tiles.lastIndex)).requestFocus()
        }
        status.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        offerButtons()
    }

    private fun fillGrid() {
        val focused = grid.indexOfChild(grid.focusedChild)
        grid.removeAllViews()
        val pinned = pins
        apps.forEachIndexed { i, app ->
            val t = tile(app, 258, 144, true)
            t.pinned = app.component.packageName in pinned
            t.setOnLongClickListener { togglePin(app, t); true }
            grid.addView(t, at(96 + i % 6 * 294 - TileView.PAD, i / 6 * 236 + 20 - TileView.PAD + 30))
        }
        if (focused >= 0) grid.getChildAt(focused.coerceAtMost(grid.childCount - 1))?.requestFocus()
    }

    private fun togglePin(app: App, t: TileView) {
        val p = app.component.packageName
        val now = pins.filter { id -> apps.any { it.component.packageName == id } }
        when {
            p in now -> { pins = now - p; t.pinned = false }
            now.size < 6 -> { pins = now + p; t.pinned = true }
            else -> return toast("홈에는 6개까지 놓을 수 있어요. 먼저 하나를 빼 주세요")
        }
        toast(if (t.pinned) "${app.name}: 홈에 추가했어요" else "${app.name}: 홈에서 뺐어요")
        fillDock()
    }

    private fun openAllApps() {
        home.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        fillGrid()
        allApps.alpha = 0f
        allApps.visibility = View.VISIBLE
        noteDial()
        allApps.animate().alpha(1f).setDuration(200).withEndAction(null)
        grid.getChildAt(0)?.requestFocus()
    }

    private fun closeAllApps() {
        if (allApps.visibility != View.VISIBLE) return
        home.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        dock.getChildAt(dock.childCount - 1)?.requestFocus()
        allApps.animate().alpha(0f).setDuration(160).withEndAction {
            allApps.visibility = View.GONE
            noteDial()
            grid.removeAllViews()
        }
    }

    private fun open(i: Intent) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
        } catch (e: Exception) { // app removed or disabled, or a system screen this TV does not allow
            android.util.Log.w("KefEdition", "open failed", e)
            toast("열 수 없어요")
        }
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun readGreetings(): Greetings {
        val o = JSONObject(assets.open("greetings.json").bufferedReader().readText())
        fun lines(a: JSONArray) = List(a.length()) { a.getString(it) }
        val slots = o.getJSONArray("slots")
        val weekend = o.getJSONObject("weekend")
        return Greetings(
            o.getString("name"),
            List(slots.length()) { slots.getJSONObject(it).run { Slot(getInt("from"), lines(getJSONArray("lines"))) } },
            weekend.getInt("from") until weekend.getInt("to"),
            lines(weekend.getJSONArray("lines")),
        )
    }

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val DOCK_TOP = 760
        const val UNSEEN = .004f // but drawn, which a view at 0 is not
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("M월 d일 EEEE", Locale.KOREAN)
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
        // This app, and TCL's "TCL Channel" tile: its package also handles a remote button, so it stays on but out of sight.
        val HIDDEN = setOf("dev.home.kefedition", "com.tcl.partnercustomizer")
        val VOLUME_KEYS = setOf(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE)
        val SWEEP = intArrayOf(
            R.drawable.sweep0, R.drawable.sweep1, R.drawable.sweep2, R.drawable.sweep3, R.drawable.sweep4, R.drawable.sweep5,
            R.drawable.sweep6, R.drawable.sweep7, R.drawable.sweep8, R.drawable.sweep9, R.drawable.sweep10, R.drawable.sweep11,
        )
        val DEFAULT_DOCK = listOf(
            "com.netflix.ninja", "com.google.android.youtube.tv", "net.cj.em.tving",
            "com.disney.disneyplus", "kr.co.captv.pooq.tv", "com.spotify.tv.android",
        )
    }
}
