package app.outgo.data

import androidx.room3.ConstructedBy
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.execSQL
import kotlinx.coroutines.flow.Flow

@Dao
interface OutgoDao {
    // ponytail: screens read whole tables into memory. Fine for years of one person's payments; page it past ~50,000 rows.
    @Query("SELECT * FROM txn ORDER BY at DESC") fun txns(): Flow<List<Txn>>
    @Query("SELECT * FROM txn WHERE id = :id") suspend fun txn(id: String): Txn?
    @Query("SELECT * FROM txn WHERE at BETWEEN :from AND :to OR (ref IS NOT NULL AND ref = :ref)") suspend fun near(from: Long, to: Long, ref: String?): List<Txn>
    @Upsert suspend fun save(t: Txn)
    @Query("DELETE FROM txn WHERE id = :id") suspend fun deleteTxn(id: String)
    /** Entries made because the balance said money was gone. */
    @Query("SELECT * FROM txn WHERE accountId = :account AND sources = 'balance' AND status != 'DISMISSED'") suspend fun gaps(account: String): List<Txn>
    @Query("UPDATE txn SET accountId = NULL WHERE accountId = :id") suspend fun forgetAccount(id: String)

    @Query("SELECT * FROM account ORDER BY sort, name") fun accounts(): Flow<List<Account>>
    @Query("SELECT * FROM account") suspend fun accountList(): List<Account>
    @Upsert suspend fun save(a: Account)
    @Query("DELETE FROM account WHERE id = :id") suspend fun deleteAccount(id: String)

    @Query("SELECT * FROM merchant_rule") fun rules(): Flow<List<MerchantRule>>
    @Query("SELECT * FROM merchant_rule WHERE `key` = :key") suspend fun rule(key: String): MerchantRule?
    @Upsert suspend fun save(r: MerchantRule)

    @Query("DELETE FROM merchant_rule WHERE `key` = :key") suspend fun deleteRule(key: String)

    @Query("SELECT * FROM word_rule") fun wordRules(): Flow<List<WordRule>>
    @Query("SELECT * FROM word_rule") suspend fun wordRuleList(): List<WordRule>
    @Upsert suspend fun save(r: WordRule)
    @Query("DELETE FROM word_rule WHERE id = :id") suspend fun deleteWordRule(id: String)

    @Query("SELECT * FROM budget") fun budgets(): Flow<List<Budget>>
    @Upsert suspend fun save(b: Budget)
    @Query("DELETE FROM budget WHERE category = :category") suspend fun deleteBudget(category: String)

    @Query("SELECT * FROM category") fun categories(): Flow<List<CustomCategory>>
    @Upsert suspend fun save(c: CustomCategory)

    @Query("SELECT * FROM bill ORDER BY dueAt") fun bills(): Flow<List<Bill>>
    @Query("SELECT * FROM bill") suspend fun billList(): List<Bill>
    @Upsert suspend fun save(b: Bill)
    @Query("DELETE FROM bill WHERE id = :id") suspend fun deleteBill(id: String)

    @Query("SELECT * FROM loan ORDER BY at DESC") fun loans(): Flow<List<Loan>>
    @Query("SELECT * FROM loan") suspend fun loanList(): List<Loan>
    @Upsert suspend fun save(l: Loan)
    @Query("DELETE FROM loan WHERE id = :id") suspend fun deleteLoan(id: String)
    /** What others owe for one split payment. Their part payments stay, for Undo. */
    @Query("DELETE FROM loan WHERE id LIKE :txn || '/%'") suspend fun deleteSplit(txn: String)
    @Query("DELETE FROM loan_payment WHERE loanId = :id") suspend fun deleteLoanPayments(id: String)
    @Query("SELECT * FROM loan_payment ORDER BY at") fun loanPayments(): Flow<List<LoanPayment>>
    @Query("SELECT * FROM loan_payment") suspend fun loanPaymentList(): List<LoanPayment>
    @Upsert suspend fun save(p: LoanPayment)

    @Query("SELECT * FROM card_payment") fun cardPayments(): Flow<List<CardPayment>>
    @Query("SELECT * FROM card_payment") suspend fun cardPaymentList(): List<CardPayment>
    @Upsert suspend fun save(p: CardPayment)
    @Query("DELETE FROM card_payment WHERE accountId = :id") suspend fun deleteCardPayments(id: String)

    @Query("SELECT EXISTS(SELECT 1 FROM read_sms WHERE print = :print)") suspend fun hasRead(print: Long): Boolean
    @Upsert suspend fun save(r: ReadSms)
    @Query("SELECT print FROM read_sms") suspend fun prints(): List<Long>

    @Query("SELECT * FROM seen_alert ORDER BY at DESC LIMIT 200") fun seenAlerts(): Flow<List<SeenAlert>>
    @Query("SELECT * FROM seen_alert WHERE at BETWEEN :from AND :to") suspend fun seenBetween(from: Long, to: Long): List<SeenAlert>
    @Upsert suspend fun save(a: SeenAlert)
    @Query("SELECT EXISTS(SELECT 1 FROM seen_alert WHERE id = :id)") suspend fun hasSeen(id: String): Boolean
    @Query("DELETE FROM seen_alert WHERE at < :before") suspend fun forgetAlerts(before: Long)
    @Query("DELETE FROM seen_alert WHERE id = :id") suspend fun forgetAlert(id: String)

    @Query("SELECT * FROM setting") fun settings(): Flow<List<Setting>>
    @Query("SELECT value FROM setting WHERE `key` = :key") suspend fun setting(key: String): String?
    @Upsert suspend fun save(s: Setting)
}

@Database(
    entities = [
        Txn::class, Account::class, MerchantRule::class, Budget::class, CustomCategory::class, Bill::class,
        Loan::class, LoanPayment::class, CardPayment::class, Setting::class, ReadSms::class,
        WordRule::class, SeenAlert::class,
    ],
    version = 2,
    exportSchema = false,
)
@ConstructedBy(OutgoDbConstructor::class)
abstract class OutgoDb : RoomDatabase() {
    abstract fun dao(): OutgoDao
}

/** Every change to a table needs a step here, or people lose what they saved. MigrationTest opens a version 1 file. */
val MIGRATIONS = arrayOf(
    Migration(1, 2) { db ->
        listOf(
            "ALTER TABLE txn ADD COLUMN othersShare INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE txn ADD COLUMN hint TEXT",
            "ALTER TABLE txn ADD COLUMN loanId TEXT",
            "ALTER TABLE txn ADD COLUMN abroad TEXT",
            "ALTER TABLE account ADD COLUMN balance INTEGER",
            "ALTER TABLE account ADD COLUMN balanceAt INTEGER",
            "ALTER TABLE merchant_rule ADD COLUMN `ignore` INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE bill ADD COLUMN payee TEXT",
            "ALTER TABLE bill ADD COLUMN autopay INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE bill ADD COLUMN mandate TEXT",
            "CREATE TABLE IF NOT EXISTS word_rule (id TEXT NOT NULL, words TEXT NOT NULL, category TEXT, kind TEXT, `ignore` INTEGER NOT NULL, PRIMARY KEY(id))",
            "CREATE TABLE IF NOT EXISTS seen_alert (id TEXT NOT NULL, at INTEGER NOT NULL, source TEXT NOT NULL, sender TEXT NOT NULL, fate TEXT NOT NULL, " +
                "amount INTEGER, who TEXT, ref TEXT, last4 TEXT, text TEXT, PRIMARY KEY(id))",
            "CREATE INDEX IF NOT EXISTS index_seen_alert_at ON seen_alert (at)",
        ).forEach { db.execSQL(it) }
    },
)

@Suppress("KotlinNoActualForExpect") // Room writes the actual for each platform.
expect object OutgoDbConstructor : RoomDatabaseConstructor<OutgoDb> {
    override fun initialize(): OutgoDb
}
