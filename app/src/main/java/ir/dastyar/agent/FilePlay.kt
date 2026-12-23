package ir.dastyar.agent

/**
 * 2.32.37 — §123 play_file (docs/specs/policy-rules.md §123, table test Policy23237Test).
 *
 * Plays one specific file — a persistent [FileRef] (§121) from download_file/await_download (§122), find_file or pick_file — by its own
 * URI with the in-app player ([LocalPlayer.play] with that one URI), instead of a text query that may match another song. One decision
 * point, [check]: which record, and whether it can be played at all; the Android side ([MusicActions.playFile]) only starts the player
 * and waits for the first real audio buffer ([LocalPlayer.awaitStarted]).
 *
 *  - `file` empty ⇒ the newest VERIFIED download («دانلودش کن و پخشش کن»، «پخشش کن» in a later turn).
 *  - A PENDING download is not played (await_download first); a FAILED/BLOCKED one never.
 *  - Only audio is played (the in-app player has no picture); a video/image/document is refused honestly, never «played».
 *  - Success = the player really started (result «[تأییدشده] … پخش شد») — that result is GoalGate's (§118) evidence for PLAY. Anything
 *    else is «خطا: …» and PLAY stays unmet.
 *  - The user's «پخشش نکن» is ActionAgreement's (§8) decision (play_file is in its table as PLAY), not repeated here.
 */
object FilePlay {
    enum class Verdict { OK, NO_DOWNLOAD, UNKNOWN_ID, PENDING, FAILED, NO_URI, NOT_AUDIO }

    private val audioExt = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac", "amr", "wma", "mka", "mid", "midi")

    /** Audio by its type, or — when the type is generic — by its extension. */
    fun isAudio(r: FileRef): Boolean {
        if (r.isAudio) return true
        val m = r.mime.trim().lowercase()
        if (m.isNotBlank() && m != "application/octet-stream" && m != "binary/octet-stream" && !m.startsWith("*/")) return false
        return r.displayName.substringAfterLast('.', "").lowercase() in audioExt
    }

    /** The record [arg] names (id «f3», URI or exact name); empty ⇒ the newest VERIFIED download. */
    fun resolve(arg: String, lookup: (String) -> FileRef?, latestVerifiedDownload: () -> FileRef?): FileRef? =
        if (arg.isBlank()) latestVerifiedDownload() else lookup(arg.trim())

    /** The only decision point: can this record be handed to the player? */
    fun check(ref: FileRef?, arg: String): Verdict = when {
        ref == null -> if (arg.isBlank()) Verdict.NO_DOWNLOAD else Verdict.UNKNOWN_ID
        ref.verification == FileRef.Verification.PENDING -> Verdict.PENDING
        ref.verification == FileRef.Verification.FAILED || ref.verification == FileRef.Verification.BLOCKED -> Verdict.FAILED
        ref.uri.isBlank() -> Verdict.NO_URI
        !isAudio(ref) -> Verdict.NOT_AUDIO
        else -> Verdict.OK
    }

    /** What the model is told when the player is not started (never a success text). */
    fun refusal(v: Verdict, ref: FileRef?, arg: String): String = when (v) {
        Verdict.OK -> ""
        Verdict.NO_DOWNLOAD -> "خطا: فایل دانلودشده‌ی تأییدشده‌ای نیست که پخش شود. اول download_file بزن، یا با find_file فایل را پیدا کن و play_file را با شناسه‌اش بزن."
        Verdict.UNKNOWN_ID -> "خطا: فایل «${arg.trim()}» در فایل‌های شناخته‌شده نیست. اول find_file بزن و play_file را با شناسه‌ی همان نتیجه (مثل f3) بزن."
        Verdict.PENDING -> "خطا: دانلود «${ref?.displayName.orEmpty()}» (${ref?.id}) هنوز تمام نشده؛ پخش نشد. اول await_download بزن و بعد play_file."
        Verdict.FAILED -> "خطا: دانلود «${ref?.displayName.orEmpty()}» (${ref?.id}) ناموفق بود؛ فایلی برای پخش نیست. دوباره دانلود کن یا صادقانه بگو."
        Verdict.NO_URI -> "خطا: نشانی فایل «${ref?.displayName.orEmpty()}» (${ref?.id}) معلوم نیست؛ پخش نشد. find_file بزن تا دوباره پیدا شود."
        Verdict.NOT_AUDIO -> "خطا: «${ref?.displayName.orEmpty()}» (${ref?.id}، ${ref?.mime}) فایل صوتی نیست و play_file فقط صدا پخش می‌کند؛ پخش نشد. صادقانه بگو."
    }

    /** The success text — only after the player really started. */
    fun okText(ref: FileRef): String =
        "${FinishGate.VERIFIED} فایل «${ref.displayName}» (${ref.id}) با پخش‌کننده‌ی داخلی برنامه پخش شد (پخش با AudioManager تأیید شد)"

    /** The player was handed the URI but produced no audio (unreadable, unsupported codec, no permission any more). */
    fun notStartedText(ref: FileRef): String =
        "خطا: پخش فایل «${ref.displayName}» (${ref.id}) شروع نشد (فایل باز نشد یا قالبش پشتیبانی نمی‌شود). صادقانه بگو پخش نشد."
}
