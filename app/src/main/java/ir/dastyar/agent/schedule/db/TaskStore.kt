package ir.dastyar.agent.schedule.db

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** ذخیره‌ی کار (Room در اپ؛ [MemoryTaskStore] در تست JVM). منطق در TaskRepository است، نه این‌جا. */
interface TaskStore {
    suspend fun <T> tx(block: suspend () -> T): T
    suspend fun task(id: String): TaskEntity?
    suspend fun allTasks(): List<TaskEntity>
    suspend fun insertTask(t: TaskEntity)
    suspend fun updateTask(t: TaskEntity)
    suspend fun run(taskId: String, occ: Long): RunEntity?
    /** false اگر (task_id, occurrence_at) از قبل بود */
    suspend fun insertRun(r: RunEntity): Boolean
    suspend fun updateRun(r: RunEntity)
    suspend fun runs(taskId: String, limit: Int): List<RunEntity>
    suspend fun runsInState(state: String): List<RunEntity>
    suspend fun addEvent(e: EventEntity)
    suspend fun events(taskId: String, limit: Int): List<EventEntity>
    /** ۲.۲۹: حذف کار با اجراها و رویدادهایش */
    suspend fun deleteTask(id: String)
}

/** همان قراردادها (UNIQUE و تراکنش) در حافظه؛ برای تست و هم‌ارز رفتاری Room */
class MemoryTaskStore : TaskStore {
    private val lock = Mutex()
    private val tasks = LinkedHashMap<String, TaskEntity>()
    private val runs = LinkedHashMap<String, RunEntity>()
    private val events = ArrayList<EventEntity>()
    private var seq = 0L

    override suspend fun <T> tx(block: suspend () -> T): T = lock.withLock { block() }
    override suspend fun task(id: String) = synchronized(this) { tasks[id] }
    override suspend fun allTasks() = synchronized(this) { tasks.values.sortedByDescending { it.createdAt } }
    override suspend fun insertTask(t: TaskEntity) = synchronized(this) { require(t.id !in tasks) { "duplicate task" }; tasks[t.id] = t }
    override suspend fun updateTask(t: TaskEntity) = synchronized(this) { if (t.id in tasks) tasks[t.id] = t }
    override suspend fun run(taskId: String, occ: Long) = synchronized(this) { runs.values.firstOrNull { it.taskId == taskId && it.occurrenceAt == occ } }
    override suspend fun insertRun(r: RunEntity): Boolean = synchronized(this) {
        if (runs.values.any { it.taskId == r.taskId && it.occurrenceAt == r.occurrenceAt }) false else { runs[r.id] = r; true }
    }
    override suspend fun updateRun(r: RunEntity) = synchronized(this) { if (r.id in runs) runs[r.id] = r }
    override suspend fun runs(taskId: String, limit: Int) = synchronized(this) { runs.values.filter { it.taskId == taskId }.sortedByDescending { it.occurrenceAt }.take(limit) }
    override suspend fun runsInState(state: String) = synchronized(this) { runs.values.filter { it.state == state } }
    override suspend fun addEvent(e: EventEntity) = synchronized(this) { events.add(e.copy(id = ++seq)); Unit }
    override suspend fun events(taskId: String, limit: Int) = synchronized(this) { events.filter { it.taskId == taskId }.sortedByDescending { it.at }.take(limit) }
    override suspend fun deleteTask(id: String) = synchronized(this) {
        tasks.remove(id); runs.values.removeAll { it.taskId == id }; events.removeAll { it.taskId == id }; Unit
    }
}
