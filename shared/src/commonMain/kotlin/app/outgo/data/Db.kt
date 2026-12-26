package app.outgo.data

import androidx.room3.ConstructedBy
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Query
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface OutgoDao {
    // ponytail: screens read whole tables into memory. Fine for years of one person's payments; page it past ~50,000 rows.
    @Query("SELECT * FROM txn ORDER BY at DESC") fun txns(): Flow<List<Txn>>
    @Query("SELECT * FROM txn WHERE id = :id") suspend fun txn(id: String): Txn?
    @Query("SELECT * FROM txn WHERE at BETWEEN :from AND :to OR (ref IS NOT NULL AND ref = :ref)") suspend fun near(from: Long, to: Long, ref: String?): List<Txn>
    @Upsert suspend fun save(t: Txn)
    @Query("DELETE FROM txn WHERE id = :id") suspend fun deleteTxn(id: String)
    @Query("UPDATE txn SET accountId = NULL WHERE accountId = :id") suspend fun forgetAccount(id: String)

    @Query("SELECT * FROM account ORDER BY sort, name") fun accounts(): Flow<List<Account>>
    @Query("SELECT * FROM account") suspend fun accountList(): List<Account>
    @Upsert suspend fun save(a: Account)
    @Query("DELETE FROM account WHERE id = :id") suspend fun deleteAccount(id: String)

    @Query("SELECT * FROM merchant_rule") fun rules(): Flow<List<MerchantRule>>
    @Query("SELECT * FROM merchant_rule WHERE `key` = :key") suspend fun rule(key: String): MerchantRule?
    @Upsert suspend fun save(r: MerchantRule)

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

    @Query("SELECT * FROM setting") fun settings(): Flow<List<Setting>>
    @Query("SELECT value FROM setting WHERE `key` = :key") suspend fun setting(key: String): String?
    @Upsert suspend fun save(s: Setting)
}

@Database(
    entities = [
        Txn::class, Account::class, MerchantRule::class, Budget::class, CustomCategory::class, Bill::class,
        Loan::class, LoanPayment::class, CardPayment::class, Setting::class, ReadSms::class,
    ],
    version = 1,
    exportSchema = false,
)
@ConstructedBy(OutgoDbConstructor::class)
abstract class OutgoDb : RoomDatabase() {
    abstract fun dao(): OutgoDao
}

@Suppress("KotlinNoActualForExpect") // Room writes the actual for each platform.
expect object OutgoDbConstructor : RoomDatabaseConstructor<OutgoDb> {
    override fun initialize(): OutgoDb
}
