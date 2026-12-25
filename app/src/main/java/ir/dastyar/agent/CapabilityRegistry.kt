package ir.dastyar.agent

/**
 * 2.32.32 — §119 CapabilityRegistry (docs/specs/policy-rules.md §119, test CapabilityRegistryTest).
 *
 * One honest record per model tool that exists today: what it does, its inputs (the schema keys in [Tools.declarations], without the
 * cross-cutting `description`/`risk`), the Android permissions and special access it needs, its minimum SDK, its status, its risk, how
 * its result is verified, and what it cannot do. Pure data — nothing reads it at run time yet (no behaviour change); the test keeps it
 * equal to the declarations the model sees and to the handlers that run them, so no tool is advertised without an executor.
 *
 * Verification is stated as it really is: `open_url` returns «[تأییدشده]» but only proves the browser intent started ([Verify.INTENT_STARTED]),
 * which is why GoalGate §118 never counts it as evidence for a download.
 */
object CapabilityRegistry {
    enum class Status { IMPLEMENTED, PARTIALLY_IMPLEMENTED, NOT_IMPLEMENTED, BLOCKED_BY_ANDROID, REQUIRES_EXTERNAL_INTEGRATION, TEMPORARILY_UNAVAILABLE }
    enum class Risk { NONE, LOW, SCREEN, SENSITIVE }
    /** How the tool's own result is checked (not whether the user's goal is met — that is GoalGate). */
    enum class Verify {
        NONE,              // read-only / control / pause: nothing to verify
        NEXT_SCREEN,       // the next step reads the screen again (ScreenDiff); success shows there
        API_RESULT,        // the platform call returned success (performGlobalAction, setTorchMode)
        FOREGROUND_APP,    // the target package came to the foreground
        INTENT_STARTED,    // startActivity did not throw; the destination is not checked
        AUDIO_PLAYING,     // AudioManager / own player says music is playing
        CALL_STATE,        // CallMonitor saw the dialing state
        REGISTERED,        // stored in the task database + AlarmManager, read back
        QUERY_RESULT,      // MediaStore / file walk returned these rows
        USER_SELECTION,    // the user picked it in a system picker
        SCREEN_EVIDENCE,   // FinishGate needs on-screen evidence (sent message, saved label)
        STORED,            // written to the encrypted memory store
        FILE_EXISTS,       // 2.32.35: the file itself was opened — size > 0 (= announced size), not HTML, MediaStore IS_PENDING = 0
        READ_BACK,         // 2.32.41: the value/text was read back from the screen after the move (RangeInfo or on-screen clock/text)
    }
    /** Who runs the tool: ActionExecutor.execute, or AgentRunner itself (control tools). */
    enum class Handler { EXECUTOR, RUNNER }

    data class Capability(
        val name: String,
        val description: String,
        val inputs: Set<String>,
        val permissions: Set<String> = emptySet(),
        val specialAccess: Set<String> = emptySet(),
        val minSdk: Int = MIN_SDK,
        val status: Status = Status.IMPLEMENTED,
        val risk: Risk = Risk.NONE,
        val verify: Verify,
        val handler: Handler = Handler.EXECUTOR,
        val limitations: String = "",
    )

    const val MIN_SDK = 26
    const val A11Y = "accessibility service (user-enabled)"
    const val ALL_FILES = "all-files access (MANAGE_EXTERNAL_STORAGE, documents on API 30+)"
    private const val P = "android.permission."
    private val MEDIA_READ = setOf("${P}READ_MEDIA_AUDIO", "${P}READ_MEDIA_IMAGES", "${P}READ_MEDIA_VIDEO", "${P}READ_EXTERNAL_STORAGE")
    private val SCHED = setOf("${P}SCHEDULE_EXACT_ALARM", "${P}USE_EXACT_ALARM", "${P}RECEIVE_BOOT_COMPLETED", "${P}POST_NOTIFICATIONS")

    val all: List<Capability> = listOf(
        Capability("tap", "tap a numbered element on screen", setOf("index"), specialAccess = setOf(A11Y), risk = Risk.SCREEN, verify = Verify.NEXT_SCREEN,
            limitations = "only elements the accessibility tree exposes; sensitive taps go through SafetyGuard"),
        Capability("long_press", "long-press a numbered element (2.32.41: hold_ms = a touch held that long)", setOf("index", "hold_ms"), specialAccess = setOf(A11Y),
            risk = Risk.SCREEN, verify = Verify.NEXT_SCREEN, limitations = "hold ≤ 10 s"),
        Capability("tap_xy", "tap a point (0–1000 scale); 2.32.41: count = double/triple tap, hold_ms = long press at the point", setOf("x", "y", "count", "hold_ms"),
            specialAccess = setOf(A11Y), risk = Risk.SCREEN, verify = Verify.NEXT_SCREEN, limitations = "dispatchGesture; no element identity"),
        Capability("type_text", "type into an editable field (paste via clipboard)", setOf("index", "text", "mode", "submit"), specialAccess = setOf(A11Y),
            risk = Risk.SCREEN, verify = Verify.NEXT_SCREEN, limitations = "never into password fields"),
        Capability("scroll", "scroll the screen or a list", setOf("direction", "index"), specialAccess = setOf(A11Y), verify = Verify.NEXT_SCREEN),
        Capability("swipe", "drag/swipe along two points, a path (≤ 40 points) or element → element, with speed/duration and holds at start/end (§134)",
            setOf("x1", "y1", "x2", "y2", "path", "from_index", "to_index", "speed", "duration_ms", "hold_start_ms", "hold_end_ms"), specialAccess = setOf(A11Y),
            risk = Risk.SCREEN, verify = Verify.NEXT_SCREEN, limitations = "one finger; total ≤ 55 s (platform 60 s); SafetyGuard checks labels under up to 8 path points"),
        Capability("pinch", "two-finger pinch/spread and rotate around a point or element (§134)", setOf("index", "x", "y", "scale", "rotate_deg", "span", "duration_ms"),
            specialAccess = setOf(A11Y), risk = Risk.SCREEN, verify = Verify.NEXT_SCREEN, limitations = "fingers kept on screen and ≥ 48 px apart, so a large scale near an edge is reduced (the result says the spans used)"),
        Capability("set_value", "set a slider/seekbar/timeline to an exact value, percent or time; read back and corrected (§135)", setOf("index", "x1", "y1", "x2", "y2", "target", "kind"),
            specialAccess = setOf(A11Y), risk = Risk.SCREEN, verify = Verify.READ_BACK,
            limitations = "exact only when RangeInfo or an on-screen clock («00:03 / 00:14») is readable; otherwise UNVERIFIED/UNREADABLE; ≤ 5 moves"),
        Capability("global_action", "system buttons: back/home/recents/notifications/quick settings/screenshot/lock/power/split", setOf("action"),
            specialAccess = setOf(A11Y), verify = Verify.API_RESULT, limitations = "screenshot and lock_screen need API 28+"),
        Capability("open_app", "open an installed app by name (fuzzy Persian/English)", setOf("name", "remember_as"), verify = Verify.FOREGROUND_APP,
            limitations = "package visibility via <queries>/launcher; opening an app is not doing the task in it"),
        Capability("wait", "wait for a text to appear/disappear (≤ 30 s), for the screen to settle, or 1–10 s (§138)", setOf("seconds", "until_text", "until_gone", "until"),
            verify = Verify.READ_BACK, limitations = "polls the accessibility text every ≈ 300 ms; text drawn only in pixels is not seen"),
        Capability("find_beats", "tempo, beat times and strong beats of an audio file or a video's audio track (§137)", setOf("file", "from_s", "to_s", "max"),
            verify = Verify.NONE, limitations = "first 180 s from from_s; onset/tempo estimate with a confidence; music with no clear pulse gives few or wrong beats"),
        Capability("edit_plan", "edit director: style, length, beat cuts, audio, look and ≤ 2 questions from the clips + music (§144)",
            setOf("clips", "music", "request", "platform", "talking", "answers"), permissions = MEDIA_READ, verify = Verify.NONE,
            limitations = "a plan, not an edit: the editing is done with the hands in the user's editor; speech in clips is not detected (asked or told); effect/filter names are generic"),
        Capability("app_memory", "self-learning app knowledge per package + version: learn/wrong/show/forget, tutorial → workflow, step replay (§136, §145)",
            setOf("op", "kind", "key", "text", "app", "source", "goal", "n"),
            risk = Risk.LOW, verify = Verify.STORED, limitations = "UI knowledge only — e-mails, URL paths, digit runs ≥ 5 and the user's own words are refused; ≤ 40 apps × 48 entries, 64 KB"),
        Capability("play_media", "play a song/video by text query (local library first, then an online app)", setOf("query", "app", "kind"),
            permissions = setOf("${P}READ_MEDIA_AUDIO", "${P}READ_EXTERNAL_STORAGE", "${P}FOREGROUND_SERVICE_MEDIA_PLAYBACK"),
            status = Status.PARTIALLY_IMPLEMENTED, verify = Verify.AUDIO_PLAYING,
            limitations = "text query only (TITLE/ARTIST/DISPLAY_NAME) — an exact file goes through play_file (§123); video = YouTube search only, not verified until media_control(status)"),
        Capability("media_control", "play/pause/next/previous/stop/volume/mute/status", setOf("action"), verify = Verify.AUDIO_PLAYING,
            limitations = "other apps only through media keys / own session; pause/stop not verified"),
        Capability("camera", "open the camera in photo or video mode", setOf("mode"), verify = Verify.INTENT_STARTED,
            limitations = "the shutter is tapped through the screen; no output URI is recorded"),
        Capability("open_url", "open a link or a Google search in the browser", setOf("url"), permissions = setOf("${P}INTERNET"), verify = Verify.INTENT_STARTED,
            limitations = "result says [تأییدشده] but only the intent is checked; opening a page is never a download (GoalGate §118)"),
        Capability("set_alarm", "set an alarm (next 24 h / weekly) or a timer in the clock app", setOf("kind", "hour", "minute", "days", "seconds", "label"),
            permissions = setOf("com.android.alarm.permission.SET_ALARM"), verify = Verify.INTENT_STARTED,
            limitations = "AlarmClock has no date; other days go through schedule_task"),
        Capability("flashlight", "torch on/off", setOf("on"), verify = Verify.API_RESULT, limitations = "phones without a flash unit"),
        Capability("find_file", "find files by name/extension/kind/recent days (ids f1…)", setOf("query", "extension", "kind", "days", "limit"),
            permissions = MEDIA_READ + "${P}MANAGE_EXTERNAL_STORAGE", specialAccess = setOf(ALL_FILES), verify = Verify.QUERY_RESULT,
            limitations = "MediaStore + walk of Download/Documents/Telegram (depth 3); ids are persistent FileRefs (§121), rows are UNVERIFIED query results"),
        Capability("pick_file", "system file picker (SAF)", setOf("mime"), verify = Verify.USER_SELECTION,
            limitations = "no persistable URI permission taken: the FileRef is kept (§121) but the URI may not open after a restart"),
        Capability("share_file", "share a found/picked file to an app (ACTION_SEND + FileProvider)", setOf("file", "app", "message"), risk = Risk.SENSITIVE,
            verify = Verify.SCREEN_EVIDENCE, limitations = "the send in the target app is a screen step"),
        Capability("download_file", "download a file from its direct http(s) URL into the public Download folder (DownloadManager), wait and verify it",
            setOf("url", "file_name"), permissions = setOf("${P}INTERNET", "${P}WRITE_EXTERNAL_STORAGE"), risk = Risk.LOW, verify = Verify.FILE_EXISTS,
            limitations = "direct file URLs only (a page/search URL is refused or fails as NOT_A_FILE); streaming services refused; waits ≤ 45 s then IN_PROGRESS; " +
                "WRITE_EXTERNAL_STORAGE only on API 26–28; same URL reused (24 h / same task)"),
        Capability("await_download", "wait for a running download_file (≤ 120 s) and verify the file; 2.32.39 §127: with none running, find and verify this task's browser download in Download", setOf("file", "seconds"), verify = Verify.FILE_EXISTS,
            limitations = "a browser download is found only once complete (other apps' IS_PENDING rows are hidden) and only for media files without all-files access (API 33+)"),
        // 2.32.37 §123: one exact file by its FileRef URI (not a text query); verified by the in-app player's first real audio buffer
        Capability("play_file", "play one audio file by its FileRef id (download_file/find_file/pick_file) with the in-app player", setOf("file"),
            permissions = setOf("${P}READ_MEDIA_AUDIO", "${P}READ_EXTERNAL_STORAGE", "${P}FOREGROUND_SERVICE_MEDIA_PLAYBACK"), verify = Verify.AUDIO_PLAYING,
            limitations = "audio only (video/image/document refused); empty id = newest VERIFIED download; a PENDING/FAILED download is not played; " +
                "a picked URI may not open after a restart (§121); guests denied, locked phone needs unlock (default tiers)"),
        Capability("place_call", "call a contact or number", setOf("who", "choice", "sim"), permissions = setOf("${P}CALL_PHONE", "${P}READ_CONTACTS", "${P}READ_PHONE_STATE"),
            risk = Risk.SENSITIVE, verify = Verify.CALL_STATE, limitations = "never claims the other side answered"),
        Capability("smart_call", "AI call that talks to the other side for the user's goal", setOf("who", "goal", "choice", "sim"),
            permissions = setOf("${P}CALL_PHONE", "${P}READ_CONTACTS", "${P}READ_PHONE_STATE", "${P}RECORD_AUDIO"), status = Status.PARTIALLY_IMPLEMENTED,
            risk = Risk.SENSITIVE, verify = Verify.CALL_STATE, limitations = "call audio needs the wireless-ADB helper; otherwise SMART_CALL_UNAVAILABLE → normal call"),
        Capability("schedule_task", "schedule a call/SMS/WhatsApp/Telegram/reminder/alarm/Wi-Fi/weather task", setOf("op", "who", "goal", "text", "time_text", "when", "sim",
            "recurrence", "weekdays", "day_of_month", "calendar", "interval_minutes", "city", "choice"), permissions = SCHED + "${P}SEND_SMS",
            risk = Risk.SENSITIVE, verify = Verify.REGISTERED, limitations = "Wi-Fi off on API 29+ only via notification + panel; Telegram schedule needs the phone unlocked"),
        Capability("list_tasks", "list scheduled tasks", emptySet(), verify = Verify.REGISTERED),
        Capability("cancel_task", "cancel a scheduled task", setOf("id", "who"), verify = Verify.REGISTERED),
        Capability("pause_task", "pause a scheduled task", setOf("id", "who"), verify = Verify.REGISTERED),
        Capability("resume_task", "resume a paused task", setOf("id", "who"), verify = Verify.REGISTERED),
        Capability("edit_task", "change a scheduled task's time/recurrence", setOf("id", "who", "time_text", "recurrence", "day_of_month", "calendar", "interval_minutes"),
            verify = Verify.REGISTERED, limitations = "recipient and text are not editable"),
        Capability("send_message", "prepare an SMS/WhatsApp message to a contact", setOf("who", "text", "app", "choice"), permissions = setOf("${P}READ_CONTACTS"),
            specialAccess = setOf(A11Y), risk = Risk.SENSITIVE, verify = Verify.SCREEN_EVIDENCE,
            limitations = "opens a draft; the send is a tap on screen; Telegram/Eitaa/Bale only through the app UI"),
        Capability("read_page", "read the whole text of the current screen (masked)", setOf("why"), specialAccess = setOf(A11Y), verify = Verify.NONE,
            limitations = "screens with a password field are not read; text is untrusted data"),
        Capability("say", "a short spoken line while working", setOf("text"), verify = Verify.NONE),
        Capability("remember", "store a lasting fact about the user", setOf("fact", "kind", "days", "replaces"), risk = Risk.LOW, verify = Verify.STORED,
            limitations = "never passwords/codes/card numbers"),
        Capability("forget", "remove a fact from memory", setOf("fact"), risk = Risk.LOW, verify = Verify.STORED),
        Capability("ask_user", "ask the user something only they know", setOf("question", "speech", "person", "topic", "place", "pending_task", "tone", "confirm_risk", "confirm_target"),
            verify = Verify.NONE, handler = Handler.RUNNER),
        Capability("finish", "end the task and tell the result", setOf("message", "speech", "success", "evidence", "person", "topic", "place", "pending_task", "tone", "end_conversation"),
            verify = Verify.SCREEN_EVIDENCE, handler = Handler.RUNNER, limitations = "held by GoalGate §118 and FinishGate without evidence"),
        Capability("escalate", "quick route → full task route with the screen", setOf("reason"), verify = Verify.NONE, handler = Handler.RUNNER),
    )

    private val byName: Map<String, Capability> = all.associateBy { it.name }

    fun get(name: String): Capability? = byName[name]

    /** Status on this device's SDK: a tool needing a newer SDK is BLOCKED_BY_ANDROID here. */
    fun availability(name: String, sdk: Int): Status {
        val c = byName[name] ?: return Status.NOT_IMPLEMENTED
        return if (sdk < c.minSdk) Status.BLOCKED_BY_ANDROID else c.status
    }

    /** Usable at all (implemented fully or partly) — what may be advertised to the model. */
    fun usable(name: String, sdk: Int = MIN_SDK): Boolean =
        availability(name, sdk).let { it == Status.IMPLEMENTED || it == Status.PARTIALLY_IMPLEMENTED }
}
