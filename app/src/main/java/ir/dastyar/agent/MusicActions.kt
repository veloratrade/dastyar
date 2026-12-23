package ir.dastyar.agent

import android.Manifest
import android.app.SearchManager
import android.content.ContentUris
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.view.KeyEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * پخش موزیک با تأیید واقعی:
 * ۱) راه مستقیم (پخش فایل محلی، یا MEDIA_PLAY_FROM_SEARCH به اپ درست)،
 * ۲) بررسی AudioManager.isMusicActive (فقط وقتی صدای خود دستیار پخش نمی‌شود)،
 * ۳) اگر پخش نشد: کلید KEYCODE_MEDIA_PLAY، بعد زدن دکمه‌ی Play روی صفحه، و دوباره بررسی،
 * ۴) در آخر اگر هنوز پخش نشد، صادقانه NOT_PLAYING — هیچ‌وقت «در حال پخش» بدون isMusicActive()==true گفته نمی‌شود.
 * موزیک «خود گوشی» هرگز به یوتیوب/یوتیوب موزیک نمی‌رود مگر کاربر اسمش را بیاورد یا آنلاین بخواهد.
 */
class MusicActions(private val service: AgentService) {
    companion object {
        /** سقف صبر برای اولین صدای پخش‌کننده‌ی داخلی (بعدش اگر بی‌خطا هنوز در حال شروع است، باز هم پخش حساب می‌شود) */
        const val OWN_START_TIMEOUT_MS = 6000L
    }
    private val am get() = service.getSystemService(AudioManager::class.java)

    /** آخرین نتیجه‌ی بررسی پخش در همین کار (برای دروازه‌ی finish). */
    @Volatile var lastVerified: Boolean? = null

    private fun start(i: Intent): Boolean = try { i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); service.startActivity(i); true } catch (_: Exception) { false }

    /** تا timeoutMs منتظر می‌ماند تا موزیک واقعاً پخش شود. صدای خود دستیار (TTS) حساب نمی‌شود. */
    suspend fun waitPlaying(timeoutMs: Long): Boolean {
        val t0 = System.currentTimeMillis()
        var hits = 0
        while (System.currentTimeMillis() - t0 < timeoutMs) {
            delay(250)
            // ۲.۲۴: پخش‌کننده‌ی خود ولورا دقیق شناخته می‌شود (در حال شروع هم پخش است) و صدای TTS همزمان ردش نمی‌کند؛
            // فقط isMusicActive اپ‌های دیگر وقتی ولورا حرف می‌زند نامعتبر است (OwnPlayback)
            val own = LocalPlayer.ownState()
            val speaking = service.speaker.isSpeaking
            if (OwnPlayback.sample(own, speaking, !speaking && am.isMusicActive)) { if (++hits >= OwnPlayback.hitsNeeded(own)) return true } else hits = 0
        }
        return false
    }

    private fun key(code: Int) {
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }

    /** دکمه‌ی Play/پخش/Shuffle روی صفحه (نه Pause، نه Playlist). */
    private suspend fun tapVisiblePlay(): Boolean {
        val st = service.readScreen()
        val words = listOf("play", "پخش", "shuffle", "پخش تصادفی", "پخش همه", "play all", "shuffle play", "resume", "ادامه پخش")
        val bad = listOf("pause", "توقف", "playlist", "لیست پخش", "playlists", "player", "play store", "plays", "مکث", "replay")
        val cand = st.elements.filter { e ->
            val l = (e.label + " " + (e.node.viewIdResourceName?.substringAfter(":id/") ?: "")).lowercase()
            (e.clickable || e.role == "Button" || e.role == "Image") && words.any { l.contains(it) } && bad.none { l.contains(it) }
        }.sortedBy { e -> if (e.label.lowercase().let { it == "play" || it == "پخش" || it.contains("shuffle") || it.contains("تصادفی") }) 0 else 1 }
        val e = cand.firstOrNull() ?: return false
        return service.actions.tapNode(e)
    }

    /** بعد از راه مستقیم: بررسی ← کلید Play ← دکمه‌ی Play روی صفحه ← بررسی. */
    private suspend fun ensurePlaying(firstWaitMs: Long = 4500): Boolean {
        if (waitPlaying(firstWaitMs)) return true
        key(KeyEvent.KEYCODE_MEDIA_PLAY)
        if (waitPlaying(2500)) return true
        service.waitForUiIdle(300, 1500, needEvent = false)
        if (tapVisiblePlay() && waitPlaying(3500)) return true
        return false
    }

    private fun ok(msg: String): String { lastVerified = true; service.mediaStarted = true; return "${FinishGate.VERIFIED} $msg (پخش با AudioManager تأیید شد)" }
    private fun notPlaying(msg: String): String {
        // ۲.۲۴: پخش‌کننده‌ی خود ولورا همین حالا در حال شروع/پخش است: NOT_PLAYING نده (مسیر سریع به کار روی صفحه نمی‌رود)
        val own = LocalPlayer.ownState()
        if (OwnPlayback.overridesNotPlaying(own, LocalPlayer.sinceStartMs())) {
            AudioDiag.log("player", "not-playing verdict overridden: own player $own")
            return ok("«${LocalPlayer.title}» با پخش‌کننده‌ی داخلی ولورا در حال پخش است.")
        }
        lastVerified = false; return LockedMusic.notPlayingText(msg, UnlockGate.locked(service)) }

    data class Track(val uri: Uri, val title: String)

    @Suppress("DEPRECATION")
    private suspend fun localTracks(query: String): List<Track> = withContext(Dispatchers.IO) {
        val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        if (!HelperActivity.has(service, perm)) return@withContext emptyList()
        val words = query.split(Regex("\\s+")).filter { it.length >= 2 && it !in setOf("آهنگ", "اهنگ", "موزیک", "از", "رو", "را", "پخش", "کن", "بذار", "گوشی", "خود", "های", "song", "music", "play") }
        val sel = StringBuilder("${MediaStore.Audio.Media.IS_MUSIC} != 0"); val args = ArrayList<String>()
        // ۲.۳۲.۴: اسم آلبوم هم (اسم خواننده گاهی فقط در آلبوم است)
        for (w in words) { sel.append(" AND (${MediaStore.Audio.Media.TITLE} LIKE ? OR ${MediaStore.Audio.Media.ARTIST} LIKE ? OR ${MediaStore.Audio.Media.DISPLAY_NAME} LIKE ? OR ${MediaStore.Audio.Media.ALBUM} LIKE ?)"); repeat(4) { args.add("%$w%") } }
        val out = ArrayList<Track>()
        try {
            service.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DISPLAY_NAME),
                sel.toString(), args.toTypedArray(), "${MediaStore.Audio.Media.DATE_ADDED} DESC")?.use { c ->
                while (c.moveToNext() && out.size < 200) out.add(Track(ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, c.getLong(0)), TrackTitle.label(c.getString(1), c.getString(2), c.getString(3))))
            }
        } catch (_: Exception) {}
        out
    }

    /** ۲.۲۵.۲: جست‌وجو با شکل‌های اسم خواننده (فارسی چسبانده‌شده، بعد لاتین برچسب فایل‌ها) */
    private suspend fun localTracksAny(query: String): List<Track> {
        for (v in ArtistNames.searchForms(query)) { val t = localTracks(v); if (t.isNotEmpty()) return t }
        return emptyList()
    }

    /**
     * 2.32.37 §123 play_file: this exact file by its own URI with the in-app player, verified by the first real audio buffer.
     * Which file and whether it can be played is [FilePlay.check]'s decision; this only starts the player and waits.
     */
    suspend fun playFile(arg: String): String {
        lastVerified = null
        val store = try { DastyarApp.app.memory.files } catch (_: Throwable) { null }
        val ref = FilePlay.resolve(arg, { store?.get(it) }, { store?.latestDownload(FileRef.Verification.VERIFIED) })
        val v = FilePlay.check(ref, arg)
        AudioDiag.log("player", "play_file(${arg.ifBlank { "latest download" }}) → ${ref?.id ?: "—"} ${ref?.mime ?: ""} ${ref?.verification ?: ""}: $v")
        if (v != FilePlay.Verdict.OK || ref == null) { lastVerified = false; return FilePlay.refusal(v, ref, arg) }
        val uri = try { Uri.parse(ref.uri) } catch (_: Exception) { null }
        val started = uri != null && LocalPlayer.play(service, listOf(uri), listOf(ref.displayName.substringBeforeLast('.'))) &&
            LocalPlayer.awaitStarted(OWN_START_TIMEOUT_MS)
        if (!started) {
            if (OwnPlayback.overridesNotPlaying(LocalPlayer.ownState(), LocalPlayer.sinceStartMs())) {
                lastVerified = true; service.mediaStarted = true; return FilePlay.okText(ref)
            }
            lastVerified = false; return FilePlay.notStartedText(ref)
        }
        lastVerified = true; service.mediaStarted = true
        return FilePlay.okText(ref)
    }

    /** play_media */
    suspend fun play(query0: String, app: String, kind: String, request: String): String {
        lastVerified = null
        // ۲.۲۵.۲: «شاد مهر» → «شادمهر» (ArtistNames)
        val query = if (kind == "video") query0 else ArtistNames.normalize(query0)
        if (kind == "video") return playVideo(query)
        val named = app.isNotBlank()
        val source = MusicIntent.classify(request + " " + query, app)
        val namedPkg = if (named) (service.apps.match(app) as? AppMatcher.Result.Found)?.pkg else null
        if (namedPkg != null && !MusicIntent.isStreaming(namedPkg)) service.prefs.musicApp = namedPkg   // انتخاب کاربر یادش بماند
        if (source == MusicIntent.Source.ONLINE || (namedPkg != null && MusicIntent.isStreaming(namedPkg))) return playOnline(query, namedPkg)
        return playLocal(query, namedPkg, source)
    }

    /** ۲.۲۹.۳: دلیل گفته‌شده + صفحه‌ی باز کردن قفل؛ true = حالا باز است */
    private suspend fun unlockFor(reason: String, spoken: String): Boolean {
        try { service.notifyStep(reason); service.speaker.speak(spoken) } catch (_: Throwable) {}
        val ok = UnlockGate.request(service)
        AudioDiag.log("player", "locked: unlock requested ($reason) → ${if (ok) "unlocked" else "not unlocked"}")
        return ok
    }

    private suspend fun playLocal(query: String, namedPkg: String?, source: MusicIntent.Source): String {
        val audioPerm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        // ۲.۲۹.۳: پنجره‌ی اجازه (HelperActivity) روی صفحه‌ی قفل دیده نمی‌شود و ۶۰ ثانیه بی‌صدا منتظر می‌ماند:
        // اجازه هست ← بی‌درنگ؛ نیست و قفل است ← اول با دلیل گفته‌شده قفل باز شود؛ باز نشد ← نتیجه‌ی صادق (نه «قفل است» کلی)
        val locked0 = UnlockGate.locked(service)
        when (LockedMusic.permission(HelperActivity.has(service, audioPerm), locked0)) {
            LockedMusic.Perm.HAVE -> {}
            LockedMusic.Perm.PROMPT -> HelperActivity.ensure(service, "ولورا برای پخش آهنگ‌های گوشی به اجازه‌ی «موسیقی و صدا» نیاز دارد", audioPerm)
            LockedMusic.Perm.UNLOCK_THEN_PROMPT -> {
                if (!unlockFor("برای اجازه‌ی «موسیقی و صدا» قفل گوشی را باز کنید…", "بَرایِ دادنِ اِجازه‌یِ موسیقی، قُفلِ گوشی رو باز کُن."))
                    { lastVerified = false; return LockedMusic.PERM_NEEDS_UNLOCK }
                HelperActivity.ensure(service, "ولورا برای پخش آهنگ‌های گوشی به اجازه‌ی «موسیقی و صدا» نیاز دارد", audioPerm)
            }
        }
        val player = namedPkg ?: service.apps.localMusicPlayer()
        val generic = MusicIntent.isLocalPlayerName(query) || query.isBlank() || source == MusicIntent.Source.LOCAL && localTracksAny(query).isEmpty() && query.split(" ").size <= 3
        val tracks = if (generic) emptyList() else localTracksAny(query)
        if (!generic && tracks.isEmpty() && source == MusicIntent.Source.AUTO)
            return "NOT_FOUND: آهنگ «$query» روی خود گوشی پیدا نشد. یوتیوب/اسپاتیفای را خودسرانه باز نکن؛ با ask_user بپرس «این آهنگ روی گوشیت نیست؛ از یوتیوب موزیک (یا اپ آنلاین دیگری) پخشش کنم؟» و فقط اگر گفت آره، play_media را با app همان اپ بزن."
        val list = if (tracks.isNotEmpty()) tracks else localTracks("")
        // ۰. پس‌زمینه: آهنگ‌های خود گوشی با پخش‌کننده‌ی داخلی (هیچ اپی باز نمی‌شود)، یا MediaBrowser پخش‌کننده‌ی گوشی
        val bg = service.prefs.backgroundTasks
        val locked = UnlockGate.locked(service)
        val routes = BackgroundPolicy.musicRoutes(bg, local = true, haveTracks = list.isNotEmpty(), namedPlayer = namedPkg != null,
            hasBrowser = player != null && BackgroundMedia.browserService(service, player) != null, locked = locked)
        AudioDiag.log("player", "local music: locked=$locked background=$bg tracks=${list.size} generic=$generic player=${player ?: "—"} routes=${routes.joinToString("/")}")
        // ۲.۲۹.۳: پشت قفل ترتیب همان routes است: MediaBrowser ← پخش‌کننده‌ی داخلی ← (فقط با باز کردن قفل) اپ پخش‌کننده
        if (locked && routes != listOf(BackgroundPolicy.MusicRoute.IN_APP_PLAYER)) {
            for (r in routes) when (r) {
                BackgroundPolicy.MusicRoute.MEDIA_BROWSER -> if (player != null && BackgroundMedia.playFromSearch(service, player, if (generic) "" else query) && waitPlaying(4500)) {
                    AudioDiag.log("player", "locked: route MEDIA_BROWSER ok"); return ok("آهنگ در ${service.apps.label(player)} در پس‌زمینه پخش شد (اپ جلو نیامد).") }
                BackgroundPolicy.MusicRoute.IN_APP_PLAYER -> {
                    val q = if (generic) list.shuffled() else list
                    if (LocalPlayer.play(service, q.map { it.uri }, q.map { it.title }) && LocalPlayer.awaitStarted(OWN_START_TIMEOUT_MS)) {
                        AudioDiag.log("player", "locked: route IN_APP_PLAYER ok"); return ok("«${LocalPlayer.title}» از آهنگ‌های خود گوشی با پخش‌کننده‌ی داخلی ولورا پخش شد (گوشی قفل ماند).") }
                }
                BackgroundPolicy.MusicRoute.FOREGROUND_INTENT -> {
                    val label = player?.let { service.apps.label(it) } ?: "پخش‌کننده"
                    if (!unlockFor("برای باز کردن $label قفل گوشی را باز کنید…", "بَرایِ باز کَردَنِ $label، قُفلِ گوشی رو باز کُن.")) {
                        lastVerified = false; return LockedMusic.foregroundNeedsUnlock(label)
                    }
                    AudioDiag.log("player", "locked: unlocked → FOREGROUND_INTENT ($label)")
                    break
                }
            }
        }
        if (routes == listOf(BackgroundPolicy.MusicRoute.IN_APP_PLAYER)) {
            AudioDiag.log("player", "route IN_APP_PLAYER (locked=$locked)")
            val q = if (generic) list.shuffled() else list
            // ۲.۲۴: منتظر اولین بافر واقعی (یا «در حال شروع» بی‌خطا) تا مسیریاب پیش از شروع پخش به کار روی صفحه نرود
            if (LocalPlayer.play(service, q.map { it.uri }, q.map { it.title }) && LocalPlayer.awaitStarted(OWN_START_TIMEOUT_MS))
                return ok("«${LocalPlayer.title}» از آهنگ‌های خود گوشی در پس‌زمینه با پخش‌کننده‌ی داخلی ولورا پخش شد (هیچ اپی باز نشد؛ کاربر همان‌جا که بود ماند).")
            return notPlaying("پخش‌کننده‌ی داخلی ولورا پخش را شروع نکرد.")
        }
        if (player != null && BackgroundPolicy.MusicRoute.MEDIA_BROWSER in routes) {
            if (BackgroundMedia.playFromSearch(service, player, if (generic) "" else query) && waitPlaying(4500))
                return ok("آهنگ در ${service.apps.label(player)} در پس‌زمینه پخش شد (اپ جلو نیامد).")
        }
        // ۱. پخش‌کننده‌ی خود گوشی
        if (player != null) {
            val label = service.apps.label(player)
            if (list.isNotEmpty() && !generic) {
                val v = Intent(Intent.ACTION_VIEW).setDataAndType(list[0].uri, "audio/*").setPackage(player).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (v.resolveActivity(service.packageManager) != null && start(v) && ensurePlaying()) return ok("«${list[0].title}» در $label پخش شد.")
            } else {
                val s = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(SearchManager.QUERY, "").setPackage(player)
                val launched = (s.resolveActivity(service.packageManager) != null && start(s)) || service.apps.launchIntent(player)?.let { start(it) } == true
                if (launched) {
                    service.waitForUiIdle(400, 3000, needEvent = true)
                    if (ensurePlaying()) return ok("آهنگ‌های گوشی در $label پخش شد.")
                }
            }
        }
        // ۲. پخش‌کننده‌ی داخلی دستیار (بدون رفتن سراغ یوتیوب)
        if (list.isNotEmpty()) {
            val q = if (generic) list.shuffled() else list
            if (LocalPlayer.play(service, q.map { it.uri }, q.map { it.title }) && LocalPlayer.awaitStarted(OWN_START_TIMEOUT_MS))
                return ok("«${LocalPlayer.title}» از آهنگ‌های خود گوشی با پخش‌کننده‌ی داخلی ولورا پخش شد${if (player == null) " (پخش‌کننده‌ی موزیکی روی گوشی پیدا نشد)" else ""}.")
        }
        if (list.isEmpty() && !HelperActivity.has(service, audioPerm)) return notPlaying("اجازه‌ی «موسیقی و صدا» داده نشد، پس آهنگ‌های گوشی خوانده نشد.")
        if (list.isEmpty()) return notPlaying("هیچ فایل آهنگی روی گوشی پیدا نشد.")
        return notPlaying("پخش‌کننده‌ی گوشی باز شد ولی پخش شروع نشد.")
    }

    private suspend fun playOnline(query: String, pkg: String?): String {
        val target = pkg ?: service.prefs.musicApp.takeIf { it.isNotBlank() && MusicIntent.isStreaming(it) && service.apps.installed(it) }
            ?: listOf("com.google.android.apps.youtube.music", "com.spotify.music").firstOrNull { service.apps.installed(it) }
        // پس‌زمینه: اول MediaBrowser (اپ جلو نمی‌آید)؛ اگر اپ اتصال را رد کرد، راه قدیمی و بعد برگشت خودکار به اپ قبلی (AgentService)
        if (target != null && query.isNotBlank()) {
            val routes = BackgroundPolicy.musicRoutes(service.prefs.backgroundTasks, local = false, haveTracks = false, namedPlayer = pkg != null,
                hasBrowser = BackgroundMedia.browserService(service, target) != null, locked = UnlockGate.locked(service))
            AudioDiag.log("player", "online music: locked=${UnlockGate.locked(service)} target=$target routes=${routes.joinToString("/")}")
            if (BackgroundPolicy.MusicRoute.MEDIA_BROWSER in routes && BackgroundMedia.playFromSearch(service, target, query) && waitPlaying(5000))
                return ok("«$query» در ${service.apps.label(target)} در پس‌زمینه پخش شد (اپ جلو نیامد).")
        }
        // ۲.۲۹.۳: پشت قفل اپ آنلاین جلو نمی‌آید: اول با دلیل گفته‌شده قفل باز شود
        if (UnlockGate.locked(service)) {
            val label = target?.let { service.apps.label(it) } ?: "اپ موزیک"
            if (!unlockFor("برای باز کردن $label قفل گوشی را باز کنید…", "بَرایِ باز کَردَنِ $label، قُفلِ گوشی رو باز کُن.")) {
                // ۲.۳۲.۴ (لاگ ۲.۳۲.۳، ۱۵:۰۵:۴۳): قفل باز نشد ← اگر همین آهنگ روی خود گوشی هست، با پخش‌کننده‌ی داخلی (روی قفل مجاز) و گفته شود
                val local = if (query.isNotBlank()) localTracksAny(query) else emptyList()
                AudioDiag.log("player", "locked: $label needs unlock, not unlocked → local fallback: ${local.size} matching track(s)")
                if (local.isNotEmpty() && LocalPlayer.play(service, local.map { it.uri }, local.map { it.title }) && LocalPlayer.awaitStarted(OWN_START_TIMEOUT_MS))
                    return ok(LockedMusic.onlineFellBackToLocal(label, LocalPlayer.title))
                lastVerified = false; return LockedMusic.foregroundNeedsUnlock(label, localTried = query.isNotBlank())
            }
        }
        if (target != null && query.isNotBlank()) {
            val i = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(SearchManager.QUERY, query)
                .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*").setPackage(target)
            if (i.resolveActivity(service.packageManager) != null && start(i)) {
                service.waitForUiIdle(400, 3500, needEvent = true)
                if (ensurePlaying()) return ok("«$query» در ${service.apps.label(target)} پخش شد.")
                return notPlaying("${service.apps.label(target)} باز شد ولی خودش پخش نکرد.")
            }
        }
        val enc = java.net.URLEncoder.encode(query, "UTF-8")
        val ytm = "com.google.android.apps.youtube.music"
        val v = if (service.apps.installed(ytm) && (target == null || target == ytm)) Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/search?q=$enc")).setPackage(ytm)
            else Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$enc"))
        if (!start(v)) return "خطا: اپی برای پخش آنلاین پیدا نشد."
        return notPlaying("نتایج جستجوی «$query» باز شد؛ اولین نتیجه‌ی درست را تپ کن، بعد media_control(status).")
    }

    private fun playVideo(query: String): String {
        val enc = java.net.URLEncoder.encode(query, "UTF-8")
        val v = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$enc"))
        if (service.apps.installed("com.google.android.youtube")) v.setPackage("com.google.android.youtube")
        return if (start(v)) "نتایج جستجوی ویدیوی «$query» باز شد؛ مناسب‌ترین نتیجه را تپ کن، بعد media_control(status) تا پخش تأیید شود." else "خطا: اپی برای ویدیو پیدا نشد."
    }

    /** media_control: پخش/توقف/بعدی… و status. برای play/next/previous پخش واقعی بررسی می‌شود. */
    suspend fun control(action: String): String {
        if (action == "status") {
            val p = waitPlaying(2500)
            lastVerified = p
            if (p) service.mediaStarted = true
            return if (p) "${FinishGate.VERIFIED} موزیک الان واقعاً در حال پخش است." else "NOT_PLAYING: الان هیچ موزیکی پخش نمی‌شود."
        }
        // فرمان به همان پخش‌کننده‌ای می‌رسد که واقعاً پخش می‌کند (MediaRoute): قبلاً اگر پخش‌کننده‌ی داخلی صف مکث‌شده داشت،
        // «بعدی» وسط پخش اسپاتیفای آهنگ خود ولورا را روی آن پخش می‌کرد و اسپاتیفای عوض نمی‌شد
        val localPlaying = LocalPlayer.isPlaying()
        val otherPlaying = !localPlaying && (am.isMusicActive || BackgroundMedia.controllerPlaying())
        val target = MediaRoute.target(LocalPlayer.active, localPlaying, otherPlaying, MediaFocus.lastOwnerLocal)
        val local = target == MediaRoute.Target.LOCAL && LocalPlayer.active
        if (local) when (action) {
            "pause", "stop" -> { if (action == "stop") LocalPlayer.stop(service) else LocalPlayer.pause(); return "انجام شد ($action)." }
            "play", "toggle" -> { if (LocalPlayer.isPlaying() && action == "toggle") LocalPlayer.pause() else LocalPlayer.resume() }
            "next" -> LocalPlayer.next(service)
            "previous" -> LocalPlayer.previous(service)
        }
        val code = when (action) {
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY; "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE; "toggle" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT; "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS; "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> null
        }
        if (code != null) {
            if (!local) {
                // اپ دیگر: اول نشست همان اپ (اگر ولورا پخشش کرده بود)، وگرنه کلید رسانه به نشست فعال
                if (!BackgroundMedia.transport(action)) key(code)
            }
            if (action in setOf("play", "next", "previous")) {
                return if (waitPlaying(3000)) ok("انجام شد ($action).") else notPlaying("کلید $action فرستاده شد ولی")
            }
            return "انجام شد ($action)."
        }
        val dir = when (action) { "volume_up" -> AudioManager.ADJUST_RAISE; "volume_down" -> AudioManager.ADJUST_LOWER; "mute" -> AudioManager.ADJUST_MUTE; "unmute" -> AudioManager.ADJUST_UNMUTE; else -> return "خطا: action نامعتبر." }
        repeat(if (action.startsWith("volume")) 2 else 1) { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI) }
        return "${FinishGate.VERIFIED} صدا تنظیم شد."
    }
}


/**
 * ۲.۲۹.۱ (اسکرین‌شات ۲۱:۵۲: اعلان پخش «Day Night 05 – ??? @A_z9_Danc ????????»): اسکنر رسانه‌ی اندروید تگ‌های ID3 فارسیِ
 * ذخیره‌شده با Latin-1/بی‌کدگذاری را یا به «?» تبدیل می‌کند یا به نویسه‌های درهم (Ù…Ø³…). منطق خالص، با تست:
 *  - درهمِ UTF-8-خوانده‌شده-با-Latin-1 تعمیر می‌شود (بایت‌ها دوباره UTF-8 خوانده می‌شوند)؛
 *  - بخشی که «?»/� دارد (اطلاعاتش از دست رفته) کنار می‌رود و اسم فایل (DISPLAY_NAME، که درست ذخیره می‌شود) جایش می‌آید.
 */
object TrackTitle {
    private val lost = Regex("\\?{2,}|\uFFFD|(^|\\s)\\?+(\\s|$)")

    fun broken(s: String): Boolean = lost.containsMatchIn(s)

    /** «Ø³Ø§Ø±Ø§» → «سارا»؛ متن سالم دست نمی‌خورد */
    fun repair(s: String): String {
        if (s.isEmpty() || s.any { it.code > 0xFF } || s.none { it.code in 0x80..0xFF }) return s
        return try {
            val bytes = ByteArray(s.length) { s[it].code.toByte() }
            val dec = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT).onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            dec.decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) { s }
    }

    private fun fileTitle(displayName: String?): String =
        displayName.orEmpty().substringBeforeLast('.').replace('_', ' ').replace(Regex("\\s+"), " ").trim()

    /** برچسب آهنگ برای اعلان/جواب: «عنوان – خواننده»، بی «???» */
    fun label(title: String?, artist: String?, displayName: String?): String {
        val t = title?.trim()?.let(::repair).orEmpty()
        val a = artist?.trim()?.let(::repair).orEmpty().takeUnless { it.equals("<unknown>", true) }.orEmpty()
        val file = fileTitle(displayName)
        // هر بخشی خراب شده و اسم فایل سالم است: اسم فایل (کامل‌ترین متن درست)
        if ((t.isBlank() || broken(t) || broken(a)) && file.isNotBlank() && !broken(file)) return file
        val parts = listOf(t, a).filter { it.isNotBlank() && !broken(it) }
        return parts.joinToString(" – ").ifBlank { file.ifBlank { t } }
    }
}


/**
 * ۲.۲۹.۳: آهنگ خود گوشی روی صفحه‌ی قفل (منطق خالص، با تست). گزارش گوشی: «آهنگ بذار» روی قفل ← «نمی‌شه چون گوشی قفله».
 */
object LockedMusic {
    enum class Perm { HAVE, PROMPT, UNLOCK_THEN_PROMPT }
    fun permission(has: Boolean, locked: Boolean): Perm = when { has -> Perm.HAVE; locked -> Perm.UNLOCK_THEN_PROMPT; else -> Perm.PROMPT }

    const val PERM_NEEDS_UNLOCK = "NOT_PLAYING: اجازه‌ی «موسیقی و صدا» هنوز داده نشده و پنجره‌ی اجازه روی صفحه‌ی قفل نشان داده نمی‌شود؛ کاربر قفل را باز نکرد. " +
        "کوتاه بگو: «برای پخش آهنگ‌های گوشی یک بار باید اجازه‌ی موسیقی رو بدی؛ قفل رو باز کن و دوباره بگو.» ابزار دیگری نزن؛ finish با success=false."

    fun foregroundNeedsUnlock(label: String, localTried: Boolean = false) = "NOT_PLAYING: آهنگ فقط با باز کردن $label پخش می‌شد و $label روی صفحه‌ی قفل باز نمی‌شود؛ کاربر قفل را باز نکرد" +
        (if (localTried) " و این آهنگ روی خود گوشی هم پیدا نشد" else "") + ". " +
        "کوتاه بگو: «برای پخش با $label قفل گوشی رو باز کن" + (if (localTried) "؛ اگه بخوای از آهنگ‌های خود گوشی یه چیزی بذارم" else "") + ".» ابزار دیگری نزن؛ finish با success=false."

    /** ۲.۳۲.۴: اپ آنلاین روی قفل باز نشد ولی همان آهنگ روی گوشی بود و با پخش‌کننده‌ی داخلی پخش شد */
    fun onlineFellBackToLocal(label: String, title: String) = "«$title» از آهنگ‌های خود گوشی با پخش‌کننده‌ی داخلی ولورا پخش شد، چون $label روی صفحه‌ی قفل باز نمی‌شود و قفل باز نشد. " +
        "کوتاه به کاربر بگو که از خود گوشی پخشش کردی (نه از $label)."

    /** نتیجه‌ی «پخش نشد»: روی قفل هرگز دستور تپ روی صفحه نمی‌دهد (ابزار صفحه پشت قفل UNLOCK است ← مدل قفل را مقصر می‌دانست) */
    fun notPlayingText(msg: String, locked: Boolean): String =
        if (locked) "NOT_PLAYING: $msg موزیک الان پخش نمی‌شود؛ هرگز نگو «داره پخش می‌شه». علت همین جمله است، نه قفل گوشی: آن را به قفل نسبت نده و ابزار صفحه (read_screen/tap) نزن. " +
            "صادقانه و کوتاه بگو نتونستم پخش رو شروع کنم و علت را بگو (success=false)."
        else "NOT_PLAYING: $msg موزیک الان پخش نمی‌شود؛ هرگز نگو «داره پخش می‌شه». صفحه را ببین و اگر آهنگ/دکمه‌ی پخش دیده می‌شود تپش کن و بعد media_control با status بزن؛ وگرنه صادقانه بگو نتونستم پخش رو شروع کنم (success=false)."
}
