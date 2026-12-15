package dev.xiwei.app.ledger

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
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

/**
 * 每次作答一条，审计用：hintLevel 是看到第几级提示（0 = 没看），reference 是开着原题作答（带参照），
 * 两者有一个就是辅助事件，单独计数、不抬掌握度。predicted 是「结论变不变」预测得对不对（没预测为空）。
 */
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
    @ColumnInfo(defaultValue = "0") val hintLevel: Int = 0,
    @ColumnInfo(defaultValue = "0") val reference: Boolean = false,
    val predicted: Boolean? = null,
    val role: String? = null,
)

/** 一个前提的分层证据：不报没校准过的掌握度百分比，只数这几种作答各有几次。 */
data class Evidence(
    val kc: String,
    val solo: Int,
    val helped: Int,
    val wrong: Int,
    val skipped: Int,
    val predictedRight: Int,
    val predictions: Int,
)

/** 学生的一版规则和它的检查结果。每一版都留着，修复时把之前各版的反例全部回归一遍。 */
@Entity
data class RuleVersion(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val at: Long,
    val ruleJson: String,
    val text: String,
    val resultJson: String,
)

@Dao
interface LedgerDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(q: Question): Long

    @Delete
    suspend fun delete(q: Question)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun restore(q: Question)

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

    @Query(
        """SELECT kc,
           COALESCE(SUM(correct AND NOT assisted AND verdict != 'whatif'), 0) AS solo,
           COALESCE(SUM(assisted AND verdict NOT IN ('skipped', 'whatif')), 0) AS helped,
           COALESCE(SUM(NOT correct AND NOT assisted AND verdict NOT IN ('skipped', 'whatif')), 0) AS wrong,
           COALESCE(SUM(verdict = 'skipped'), 0) AS skipped,
           COALESCE(SUM(predicted = 1), 0) AS predictedRight,
           COUNT(predicted) AS predictions
           FROM Attempt GROUP BY kc""",
    )
    fun evidence(): Flow<List<Evidence>>

    @Insert
    suspend fun saveRule(r: RuleVersion)

    @Query("SELECT * FROM RuleVersion ORDER BY at")
    fun rules(): Flow<List<RuleVersion>>
}

@Database(entities = [Question::class, PremiseState::class, Attempt::class, RuleVersion::class], version = 2, exportSchema = false)
abstract class LedgerDb : RoomDatabase() {
    abstract fun dao(): LedgerDao

    companion object {
        /** v1 → v2：作答加审计字段（提示级数、带参照、预测、角色），新增规则版本表。旧账本原样保留。 */
        private val V2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE Attempt ADD COLUMN hintLevel INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE Attempt ADD COLUMN reference INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("ALTER TABLE Attempt ADD COLUMN predicted INTEGER")
                    db.execSQL("ALTER TABLE Attempt ADD COLUMN role TEXT")
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `RuleVersion` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                            "`at` INTEGER NOT NULL, `ruleJson` TEXT NOT NULL, `text` TEXT NOT NULL, `resultJson` TEXT NOT NULL)",
                    )
                }
            }

        fun open(context: Context) = Room.databaseBuilder(context, LedgerDb::class.java, "ledger.db").addMigrations(V2).build()
    }
}

class Ledger(
    private val db: LedgerDb,
) {
    private val dao = db.dao()
    val questions = dao.questions()
    val premises = dao.premises()
    val evidence = dao.evidence()
    val rules = dao.rules()

    suspend fun mastery(): Map<String, Double> = dao.premisesNow().associate { it.kc to it.mastery }

    suspend fun dueCount(now: Long) = dao.dueCount(now)

    suspend fun latestWith(kc: String) = dao.latestWith(kc)

    /** 从队列里删掉一道题（作答记下的证据不动）；restore 是撤销，原样放回同一个编号。 */
    suspend fun delete(q: Question) = dao.delete(q)

    suspend fun restore(q: Question) = dao.restore(q)

    suspend fun saveRule(
        ruleJson: String,
        text: String,
        resultJson: String,
        now: Long,
    ) = dao.saveRule(RuleVersion(at = now, ruleJson = ruleJson, text = text, resultJson = resultJson))

    /**
     * 记一道题；按读出的题目结构（key）去掉空白取 SHA-256 去重，已有就返回原来那笔的编号。
     * 同一道题带不带 AI 的解答、换个说法贴进来，读出来是同一题，就只记一笔。
     */
    suspend fun remember(
        text: String,
        parsedJson: String,
        kcs: List<String>,
        now: Long,
        key: String = text,
    ): Long {
        val hash =
            MessageDigest
                .getInstance("SHA-256")
                .digest(key.filterNot(Char::isWhitespace).toByteArray())
                .joinToString("") { "%02x".format(it) }
        val id =
            dao.insert(
                Question(hash = hash, text = text, parsedJson = parsedJson, kcs = kcs.distinct().joinToString(","), createdAt = now),
            )
        return if (id > 0) id else dao.idOf(hash)
    }

    /**
     * 一次作答落账（一个事务）：引擎算好的掌握度写回；被考的前提再走 FSRS 排期和封印判据。
     * 辅助作答（看了提示或带参照）掌握度引擎已经不动，FSRS 记作「没记起来」（Again），封印状态不变。
     * 跳过的只记一笔，不排期也不碰封印。
     */
    suspend fun record(
        a: Attempt,
        mastery: Map<String, Double>,
    ): PremiseState =
        db.withTransaction {
            val old = dao.premisesNow().associateBy { it.kc }
            val updated =
                mastery.map { (k, p) -> (old[k] ?: PremiseState(k, p)).copy(mastery = p) }.associateBy { it.kc }.toMutableMap()
            val tested = updated[a.kc] ?: old[a.kc] ?: PremiseState(a.kc, mastery[a.kc] ?: 0.3)
            val next = if (a.verdict == SKIPPED) tested else review(tested, a)
            updated[a.kc] = next
            dao.save(updated.values.toList())
            dao.log(a.copy(masteryAfter = next.mastery))
            next
        }

    /**
     * 「你来改一处」的一次预测：只记一笔（算进「判断对几次」），不动掌握度、不排期、不碰封印。
     * 题是学生自己改的，不是系统出的复测，不能拿来证明掌握。
     */
    suspend fun note(a: Attempt) = dao.log(a.copy(verdict = WHATIF))

    private fun review(
        s: PremiseState,
        a: Attempt,
    ): PremiseState {
        val rating = if (a.correct && !a.assisted) Fsrs.Rating.GOOD else Fsrs.Rating.AGAIN
        val outcome =
            when {
                a.assisted -> Seal.Outcome.ASSISTED
                a.correct -> Seal.Outcome.SUCCESS
                else -> Seal.Outcome.FAILURE
            }
        val card = Fsrs.review(s.card, rating, a.at)
        val seal = Seal.next(s.seal, outcome, s.mastery, a.at)
        return s.copy(
            stability = card.stability,
            difficulty = card.difficulty,
            lastReview = card.lastReviewMillis,
            due = card.dueMillis,
            streak = seal.streak,
            lastSuccess = seal.lastSuccessMillis,
            sealed = seal.sealed,
        )
    }

    companion object {
        const val SKIPPED = "skipped"
        const val WHATIF = "whatif"
    }
}
