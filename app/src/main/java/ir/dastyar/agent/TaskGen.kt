package ir.dastyar.agent

/**
 * نسل کار (منطق خالص، با تست واحد).
 * کار لغوشده ممکن است دیرتر از شروع کار تازه به finally برسد (فراخوانی شبکه هنوز برنگشته بود)؛
 * فقط کاری که هنوز آخرین کار است اجازه دارد میکروفون را رها کند، وضعیت را «بیکار» کند یا نوبت حافظه را ببندد.
 */
object TaskGen {
    fun isCurrent(myGen: Long, latestGen: Long) = myGen == latestGen
}
