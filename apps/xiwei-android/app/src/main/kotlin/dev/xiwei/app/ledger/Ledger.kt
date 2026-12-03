package dev.xiwei.app.ledger

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.withTransaction
import dev.xiwei.core.Fsrs
import dev.xiwei.core.Seal
import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest

/** 账本里的一道题。同一段题面只记一次（hash 唯一），重复分享不会记出两笔。 */
@Entity(indices = [Index(value = ["hash"], unique = true)])
data class Question(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val hash: String,
    val text: String,
    val parsedJson: String,
    val kcs: String,
    val createdAt: Long,
)

/** 一个抽象前提算子 cₖ 的状态：BKT 掌握度、FSRS 记忆卡、击晕/封印。复测按前提排期，不按题号。 */
@Entity
data class PremiseState(
    @PrimaryKey val kc: String,
    val mastery: Double,
    val stability: Double? = null,
    val difficulty: Double? = null,
    val lastReview: Long? = null,
    val due: Long? = null,
    val streak: Int = 0,
    val lastSuccess: Long? = null,
    val sealed: Boolean = false,
) {
    val card get() = stability?.let { Fsrs.Card(it, difficulty!!, lastReview!!, due!!) }
    val seal get() = Seal.State(streak, lastSuccess, sealed)
}

/** 每次作答一条，封印审计用：看过提示的作答也记，但标成辅助事件。 */
@Entity
data class Attempt(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val questionId: Long,
    val kc: String,
    val at: Long,
    val verdict: String,
    val correct: Boolean,
    val assisted: Boolean,
    val masteryAfter: Double,
)

@Dao
interface LedgerDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(q: Question): Long

    @Query("SELECT id FROM Question WHERE hash = :hash")
    suspend fun idOf(hash: String): Long

    @Query("SELECT * FROM Question ORDER BY createdAt DESC LIMIT 50")
    fun questions(): Flow<List<Question>>

    @Query("SELECT * FROM Question WHERE (',' || kcs || ',') LIKE '%,' || :kc || ',%' ORDER BY createdAt DESC LIMIT 1")
    suspend fun latestWith(kc: String): Question?

    @Query("SELECT * FROM PremiseState")
    fun premises(): Flow<List<PremiseState>>

    @Query("SELECT * FROM PremiseState")
    suspend fun premisesNow(): List<PremiseState>

    @Query("SELECT COUNT(*) FROM PremiseState WHERE NOT sealed AND due IS NOT NULL AND due <= :now")
    suspend fun dueCount(now: Long): Int

    @Upsert
    suspend fun save(states: List<PremiseState>)

    @Insert
    suspend fun log(a: Attempt)

    @Query("SELECT COUNT(*) FROM Attempt WHERE assisted")
    fun assistedCount(): Flow<Int>
}

@Database(entities = [Question::class, PremiseState::class, Attempt::class], version = 1, exportSchema = false)
abstract class LedgerDb : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        fun open(context: Context) = Room.databaseBuilder(context, LedgerDb::class.java, "ledger.db").build()
    }
}

class Ledger(
    private val db: LedgerDb,
) {
    private val dao = db.dao()
    val questions = dao.questions()
    val premises = dao.premises()
    val assistedCount = dao.assistedCount()

    suspend fun mastery(): Map<String, Double> = dao.premisesNow().associate { it.kc to it.mastery }

    suspend fun dueCount(now: Long) = dao.dueCount(now)

    suspend fun latestWith(kc: String) = dao.latestWith(kc)

    /** 记一道题；题面去掉空白后取 SHA-256 去重，已有就返回原来那笔的编号。 */
    suspend fun remember(
        text: String,
        parsedJson: String,
        kcs: List<String>,
        now: Long,
    ): Long {
        val hash =
            MessageDigest
                .getInstance("SHA-256")
                .digest(text.filterNot(Char::isWhitespace).toByteArray())
                .joinToString("") { "%02x".format(it) }
        val id =
            dao.insert(
                Question(hash = hash, text = text, parsedJson = parsedJson, kcs = kcs.distinct().joinToString(","), createdAt = now),
            )
        return if (id > 0) id else dao.idOf(hash)
    }

    /**
     * 一次作答落账（一个事务）：引擎算好的掌握度写回；被考的前提再走 FSRS 排期和封印判据。
     * 看过提示的作答掌握度引擎已经不动，FSRS 记作「没记起来」（Again），封印状态不变。
     */
    suspend fun record(
        questionId: Long,
        kc: String,
        verdict: String,
        correct: Boolean,
        assisted: Boolean,
        mastery: Map<String, Double>,
        now: Long,
    ): PremiseState =
        db.withTransaction {
            val old = dao.premisesNow().associateBy { it.kc }
            val updated =
                mastery.map { (k, p) -> (old[k] ?: PremiseState(k, p)).copy(mastery = p) }.associateBy { it.kc }.toMutableMap()
            val tested = updated[kc] ?: old[kc] ?: PremiseState(kc, mastery[kc] ?: 0.3)
            val rating = if (correct && !assisted) Fsrs.Rating.GOOD else Fsrs.Rating.AGAIN
            val outcome =
                when {
                    assisted -> Seal.Outcome.ASSISTED
                    correct -> Seal.Outcome.SUCCESS
                    else -> Seal.Outcome.FAILURE
                }
            val card = Fsrs.review(tested.card, rating, now)
            val seal = Seal.next(tested.seal, outcome, tested.mastery, now)
            val next =
                tested.copy(
                    stability = card.stability,
                    difficulty = card.difficulty,
                    lastReview = card.lastReviewMillis,
                    due = card.dueMillis,
                    streak = seal.streak,
                    lastSuccess = seal.lastSuccessMillis,
                    sealed = seal.sealed,
                )
            updated[kc] = next
            dao.save(updated.values.toList())
            dao.log(Attempt(0, questionId, kc, now, verdict, correct, assisted, next.mastery))
            next
        }
}
