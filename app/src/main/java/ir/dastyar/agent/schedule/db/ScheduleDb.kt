package ir.dastyar.agent.schedule.db

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.withTransaction

/**
 * ۲.۲۸: پایگاه کارهای زمان‌بندی‌شده (Room؛ ممیزی بخش ۹). ستون‌های حساس (پارامترها: اسم، شماره، هدف؛ متن درخواست؛ نتیجه‌ها)
 * با AES-256-GCM و کلید Android Keystore رمزگذاری می‌شوند (FieldCrypto)، نه SQLCipher. ستون‌های کوئری (status، next_run_at) ساده‌اند.
 */
@Entity(tableName = "scheduled_task", indices = [Index("status"), Index("next_run_at")])
data class TaskEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "owner_id") val ownerId: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val version: Int,
    @ColumnInfo(name = "op_type") val opType: String,
    @ColumnInfo(name = "params_enc") val paramsEnc: String,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "wall_time") val wallTime: String,
    @ColumnInfo(name = "first_date") val firstDate: String,
    val anchor: String,
    val recurrence: String,
    /** occurrence فعلی (کلید ضدتکرار همراه id) */
    @ColumnInfo(name = "next_run_at") val nextRunAt: Long?,
    /** زمان آلارم (برابر next_run_at، یا دیرتر برای «دوباره امتحان») */
    @ColumnInfo(name = "fire_at") val fireAt: Long?,
    val status: String,
    val precision: String,
    @ColumnInfo(name = "confirm_policy") val confirmPolicy: String,
    @ColumnInfo(name = "auth_hash") val authHash: String?,
    @ColumnInfo(name = "grace_ms") val graceMs: Long,
    @ColumnInfo(name = "retry_max") val retryMax: Int,
    val source: String,
    @ColumnInfo(name = "source_text_enc") val sourceTextEnc: String?,
    @ColumnInfo(name = "last_result_enc") val lastResultEnc: String?,
    @ColumnInfo(name = "last_error") val lastError: String?,
    @ColumnInfo(name = "last_run_at") val lastRunAt: Long?
)

@Entity(
    tableName = "task_run",
    foreignKeys = [ForeignKey(entity = TaskEntity::class, parentColumns = ["id"], childColumns = ["task_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("task_id"), Index(value = ["task_id", "occurrence_at"], unique = true), Index("state")]
)
data class RunEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "task_id") val taskId: String,
    @ColumnInfo(name = "occurrence_at") val occurrenceAt: Long,
    @ColumnInfo(name = "fired_at") val firedAt: Long,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
    val attempt: Int,
    val state: String,
    val stage: String,
    val verified: Boolean,
    /** کد کوتاه مدرک، بدون محتوا (LINE_OFFHOOK، AUDIO_MODE، NONE، …) */
    val evidence: String,
    @ColumnInfo(name = "result_enc") val resultEnc: String?,
    @ColumnInfo(name = "error_code") val errorCode: String?
)

/** audit بدون محتوا (الگوی ActionLog) */
@Entity(tableName = "task_event", indices = [Index("task_id")])
data class EventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "task_id") val taskId: String,
    val at: Long,
    val event: String,
    val actor: String,
    val detail: String
)

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM scheduled_task WHERE id = :id")
    suspend fun task(id: String): TaskEntity?

    @Query("SELECT * FROM scheduled_task ORDER BY created_at DESC")
    suspend fun allTasks(): List<TaskEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTask(t: TaskEntity)

    @Update
    suspend fun updateTask(t: TaskEntity)

    @Query("SELECT * FROM task_run WHERE task_id = :taskId AND occurrence_at = :occ")
    suspend fun run(taskId: String, occ: Long): RunEntity?

    /** UNIQUE(task_id, occurrence_at): تکراری = -1 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRun(r: RunEntity): Long

    @Update
    suspend fun updateRun(r: RunEntity)

    @Query("SELECT * FROM task_run WHERE task_id = :taskId ORDER BY occurrence_at DESC LIMIT :limit")
    suspend fun runs(taskId: String, limit: Int): List<RunEntity>

    @Query("SELECT * FROM task_run WHERE state = :state")
    suspend fun runsInState(state: String): List<RunEntity>

    @Insert
    suspend fun addEvent(e: EventEntity)

    @Query("SELECT * FROM task_event WHERE task_id = :taskId ORDER BY at DESC LIMIT :limit")
    suspend fun events(taskId: String, limit: Int): List<EventEntity>

    @Query("DELETE FROM task_run WHERE task_id = :id")
    suspend fun deleteRuns(id: String)

    @Query("DELETE FROM task_event WHERE task_id = :id")
    suspend fun deleteEvents(id: String)

    @Query("DELETE FROM scheduled_task WHERE id = :id")
    suspend fun deleteTask(id: String)
}

@Database(entities = [TaskEntity::class, RunEntity::class, EventEntity::class], version = 1, exportSchema = true)
abstract class ScheduleDb : RoomDatabase() {
    abstract fun dao(): ScheduleDao

    companion object {
        @Volatile private var inst: ScheduleDb? = null
        fun get(ctx: Context): ScheduleDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, ScheduleDb::class.java, "velora_schedule.db").build().also { inst = it }
        }
    }
}

/** TaskStore روی Room */
class RoomTaskStore(private val db: ScheduleDb) : TaskStore {
    private val d = db.dao()
    override suspend fun <T> tx(block: suspend () -> T): T = db.withTransaction { block() }
    override suspend fun task(id: String) = d.task(id)
    override suspend fun allTasks() = d.allTasks()
    override suspend fun insertTask(t: TaskEntity) = d.insertTask(t)
    override suspend fun updateTask(t: TaskEntity) = d.updateTask(t)
    override suspend fun run(taskId: String, occ: Long) = d.run(taskId, occ)
    override suspend fun insertRun(r: RunEntity): Boolean = d.insertRun(r) != -1L
    override suspend fun updateRun(r: RunEntity) = d.updateRun(r)
    override suspend fun runs(taskId: String, limit: Int) = d.runs(taskId, limit)
    override suspend fun runsInState(state: String) = d.runsInState(state)
    override suspend fun addEvent(e: EventEntity) = d.addEvent(e)
    override suspend fun events(taskId: String, limit: Int) = d.events(taskId, limit)
    override suspend fun deleteTask(id: String) { d.deleteRuns(id); d.deleteEvents(id); d.deleteTask(id) }
}
