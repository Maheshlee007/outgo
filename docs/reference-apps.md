# What three open source trackers do, and how

Read on 27 December 2026 so that nobody has to read them again. Nothing here was run; it comes from the source.

| Short name | App | Commit | Licence | Paths below are under |
|---|---|---|---|---|
| **PW** | [PennyWise](https://github.com/sarim2000/pennywiseai-tracker) | `57ae9a0b` | AGPL-3.0 | `app/src/main/java/com/pennywiseai/tracker/` |
| **JM** | [JustMoney](https://github.com/iaryasharma/justmoney) | `8e9e9f51` | MIT | `src/lib/`, or `android/…` where it says so |
| **UT** | [UPI Expense Tracker](https://github.com/xxwarwolfxx/UPI-Expense-Tracker) | `0c9a46fc` | GPL-3.0 | `app/src/main/java/com/goushik/upiwallet/` |

Outgo is AGPL-3.0, so code from all three may be used with credit in `NOTICE.md`. Also read, for parsing ideas only:
`indian-bank-sms-parser` (e536313) and `transaction-sms-parser` (0eb6e6f).

The status of each feature in Outgo is at the end.

## Catching payments

**Order of checks when a message arrives** (PW `data/manager/SmsTransactionProcessor.kt:157`). One lock around all of it: ignored
account, same message seen before (deleted ones included), SMS against app alert within 2 minutes, learned category, cash
withdrawal, rules, subscription match, insert, then balance, transfer pairing, card bill match, widgets, alerts.

**Same payment from two sources** (JM `capture/samePayment.ts:31`, UT `domain/Reconciler.kt:73`, PW `TransactionDeduplication.kt:43`).
Same reference is the same payment; two references of equal length that differ are two payments. Otherwise same amount and
direction within 15 minutes, never when accounts differ or both payees are named and unlike. One source does not repeat itself,
except the same payee within 2 minutes. A later sighting only fills gaps. UT keeps both legs of a self transfer by making
(reference, direction) unique together.

**What is not a payment.** OTP, failed, declined, "will be debited", due, collect request, scheduled, offers, conditional cashback,
wallet or coin credit, "earn points", mandate set-up. UT: match verbs, because bare "debit" is in "Debit Card" and bare "credit" is in
lender names. JM: require evidence such as a masked account, a balance or a reference, which stops "CREDITED: Buy 1 Get 1". Strip
"SMS BLOCK UPI to 7308…" before looking for blocked money.

**Which time to trust** (UT `parse/sms/SmsTiming.kt:18`). The network's sent time, unless it is after arrival, more than 2 days old, or
within 2 minutes of exactly 12 or 24 hours off, which are sender clock slips. Then the arrival time.

**The alert listener goes quiet** (JM `android/…/PaymentNotificationListener.java:54`). Access stays granted while nothing is
delivered. On opening: wait 4 s, `requestRebind`, wait 3 s, switch the component off and on.

**Is it still working?** UT `domain/CaptureWatch.kt`: tells you when catching stops, and says "off since" only when that is known. PW
`widget/TrackingCheckup.kt:31`: worst first, SMS access off, background restricted, messages may be missing, scanning, on. UT
`util/OemGuide.kt`: Samsung Auto Blocker, Xiaomi switching access off after a restart, ColorOS battery limits. "Allow restricted
settings" only appears after the blocked switch was tapped once.

**What did it read?** JM `capture/autocapture.ts:150`: the last 25 alerts as Added, Matched or Ignored, without their text. Its gap: no
reason, and anything the first filter drops is not shown. `indian-bank-sms-parser/src/parser.ts:68` names the reasons: pre-debit notice,
collect request, failed, marketing, statement, mandate, foreign currency, OTP.

**A bank it can't read** (PW `presentation/unrecognized/TeachState.kt`). You tap the amount, shop and account inside the message and it
becomes a template. After 3 confirmations it offers to add by itself. Unread messages are kept 30 days.

**Notification buttons** (PW `receiver/SmsBroadcastReceiver.kt:98`). A quick category, "Not an expense", and the full picker, each with
Undo. Figures are hidden on the lock screen.

**Foreign cards.** A dollar purchase can wrongly pick up the rupee credit limit as its amount. PW keeps one currency per account and
takes rates from the internet, or by hand.

## Whose money was it

**What counts** (PW `data/ledger/TransactionFilters.kt:32`). One function for every screen, budget and widget:
`max(0, amount − others' shares − loan part − refunded)`, 0 when left out. Balances always move by the whole amount.

**Moving your own money.** UT `domain/BalanceCalculator.kt:10`: your name and UPI ids; an id must match exactly, a name word by word with
later words allowed as initials (matching parts of words made "Tarun" the same as "Arun"). PW `TransferPairs.kt`: money out and money in,
same amount, two known accounts, within 60 minutes. Suggested, never automatic.

**Card bills** (PW `CardBillMatcher.kt:50`). The card's "payment received" is matched to one bank debit of the same amount, from 3 days
before to 1 day after, and that debit stops counting. PW `CardBill.kt:69`: due is the first due day strictly after the statement; money
into the card that is not worded refund or cashback pays the bill.

**Cash** (JM `accounts/cash.ts`, PW `AtmCashRouting.kt:31`). A withdrawal fills your pocket, a cash expense empties it. ATM fees are spending.

**Refunds** (PW `domain/refund/MoneyBack.kt`). Linked to the purchase and taken off in the purchase's month. Nothing links them by itself.

**Balances** (PW `BalanceCalculator.kt`). A balance the bank states wins; between those, previous ± amount. Work from the balance just
before the message's own time, so late messages do no harm. On a credit card a stated balance means what is available.

**Something is missing** (PW `BalanceDiscrepancy.kt:48`, `indian-bank-sms-parser/src/balance.ts:108`). The bank's balance against the
previous one plus known movements. Off by more than ₹1 means a payment nobody told you about.

**Charged twice, or far more than usual.** JM `notify/alerts.ts:57`: same payee and amount within 10 minutes. JM `payees/anomaly.ts`: at least
3 earlier payments, 3 times the median and ₹500 more.

**Sharing a cost.** JM `split/split.ts`: equal, exact, percent, shares, itemised, always in paise; a credit with the right name and exact
amount settles it. PW `domain/loan/SplitRules.kt`: shares round down and you take the rest; `upi://pay?pa=&am=&cu=INR&tn=` with spaces as
`%20`. PW `LoanMath.kt`: paying back more than is owed is ordinary money.

## What repeats

**Found in history** (PW `domain/spending/RecurringSuggestions.kt:53`).

| Cycle | Payments needed | Days off allowed | Late before it counts as ended |
|---|---|---|---|
| Weekly | 4 | 1 | 3 |
| Monthly | 3 | 3 | 10 |
| Every 3 months | 3 | 5 | 15 |
| Every 6 months | 2 | 7 | 20 |
| Yearly | 2 | 10 | 30 |

Amounts within 5%, or 25% for electricity, water and phone. Not for food, groceries, transport, shopping, travel. The same amount again
within half a cycle means a habit, not a subscription. Compare each date with the one before and with the latest, or a 31st drifts.
"Not recurring" is remembered.

**Paid by itself** (PW `RecurringCharge.kt:70`). Same shop, within 5%, no earlier than 5 days before due. A new price: within 5 days of due
and between half and twice the old amount. Dates move on from the due date, not the paid date.

**Autopay** (PW `SmsScanClassifier.kt:163`, JM `plan/autopay.ts`). The set-up message is not spending; it gives name, amount and next date.
Cancelling is matched by a shared word.

**Reminders.** PW: the day before, cards 3 and 1 days before, "Mark paid" hidden when an SMS will confirm it. JM: "Snooze 1 day". A repeating
"day 31" rolls over, so each month is set separately.

## Planning

**Start of the month** (PW `BudgetCycle.kt`). 1 to 31, clamped to short months, used everywhere. Payday found from the largest credit in 2
or more months within 5 days.

**Budget alerts** (PW `MoneyAlertRules.kt:21`, UT `domain/budget/BudgetAlerts.kt:26`). At 80% only when less than 80% of the month has passed,
then once when over. Percentages only, for the lock screen. Exactly on it says "at your limit".

**Carry over** (PW `BudgetRollover.kt:35`). What was left or overspent last month, never more than one budget either way.

**Safe to spend** (PW `SpendOutlook.kt`, JM `accounts/cash.ts:46`). Budget or balance, less the bills still to come, divided by days left.
**Forecast**: spent ÷ days gone × days in the month, from day 7.

**Observations** (PW `InsightRules.kt:88`, JM `reports/analysis.ts`). A category at 1.5 times its usual and 5% of all spending. One payment over 3
times its category's median. Card use at 50% and 90% of the limit. Why this month differs: the two categories that moved most.

**Goals, pots, runway, net worth, investments, tax** (JM `plan/`, PW `GoalEntities.kt`, `NetWorth.kt:45`). An account's first balance is carried
backwards so adding it is not a jump in wealth.

## Finding and fixing

**Search** (JM `capture/nlsearch.ts`): "swiggy last month", "over 500 on travel". PW: never match numbers while amounts are hidden.
**Tags** (JM): `#words` in the note. **Bulk edit** (PW, JM): long press, change category, leave out or delete, with Undo.
**Learned categories** (PW `LearnCategoryUseCase.kt:63`): also moves that shop's earlier payments. Generic names such as "UPI Payment" teach
nothing; one such correction renamed unrelated payments in JM.
**Rules** (PW `domain/service/RuleEngine.kt`): conditions on amount, text, account, time; actions set, tag, leave out, block. Compare amounts as
numbers; a bad pattern matches nothing. **Removed payments** (UT `ui/removed/`): a list with "Put back".
**Several at once** (JM `capture/nlparse.ts`): "tea 20, auto 100 and lunch 250".

## Files and safety

**Backup.** UT `util/Backup.kt:163`: write, read back, compare, only then delete the old one; never replace a backup that holds payments the new
one lacks. PW: every day into a folder you pick, 2 older copies kept, AES-GCM with PBKDF2. Every field needs a default or old backups fail.
JM: restoring adds and never overwrites.
**Bank statements** (JM `capture/statement.ts`, PW `data/statement/`). PDF with password. Direction from column position, then the running
balance, then Cr/Dr. The bank is told by its IFSC or header, never by the narration. Match by reference, then amount on the day; each stored
payment takes one line.
**CSV** (UT `util/CsvExport.kt:27`): cells starting with = + - @ get an apostrophe.
**Lock.** PW locks when the clock goes backwards. JM waits longer after each wrong PIN.
**Widgets.** UT: amounts hidden by a tap on the eye, one dot per digit; each PendingIntent needs its own request code. PW: next bills, check-up.
**Recaps** (PW `DailySummaryWorker.kt`): 9 pm, silent on days with nothing; the weekly one checks every morning, so a sleeping phone can't lose it.

## In Outgo

**Built** (file under `shared/src/commonMain/kotlin/app/outgo/` unless it says app)

| Feature | Since | Where | Different from the original |
|---|---|---|---|
| Bank SMS, bank email, payment app alerts | 0.1 | `capture/` | Parsers from PW, the rest rewritten |
| One payment, one entry | 0.1 | `capture/Matcher.kt` | Asks when it can't tell |
| Ask or add, always add a shop | 0.1 | `capture/Intake.kt` | |
| Card bills by statement date | 0.1 | `core/CardCycle.kt` | |
| Budgets, bills, lending, lock, CSV, tile | 0.1 | | |
| Which clock to trust | 0.2 | `capture/Alert.kt` `believable` | |
| Own transfers: by reference, by your name or UPI id, by amount | 0.2 | `Intake.kt` `incoming`, `isMe` | Same reference both ways is certain, so it is not asked |
| Card bill paid from a bank not counted twice | 0.2 | `Intake.kt` `after` | Asked, from ₹1,000 |
| Money into a card marks its bill paid | 0.2 | `core/Sums.kt` `cardStatus` | |
| Balances from messages, cash in your pocket | 0.2 | `Sums.kt` `balanceOf` | One stated balance per account and the payments since; no history table |
| Money gone without an alert | 0.2 | `Intake.kt` `settle` | Only money going out, and as one entry to name |
| Charged twice | 0.2 | `Intake.kt` `after` | From ₹100 |
| Purchases in other money | 0.2 | `Intake.kt` `inRupees` | Rate learned from the rupees you enter; no internet |
| Repaid by someone who owes you | 0.2 | `Intake.kt` `incoming` | |
| Splitting with people | 0.2 | `ui/Upkeep.kt` `SplitSheet` | Equal or exact; your UPI id goes in the reminder |
| What repeats, bills that settle themselves, autopay | 0.2 | `core/Repeats.kt`, `Intake.kt` `saveMandate` | |
| Month from payday, carry over, safe to spend | 0.2 | `core/Dates.kt` `Period`, `Sums.kt` | |
| Budget alerts at 80% and 100% | 0.2 | `core/Tips.kt`, app `Upkeep.kt` | |
| Observations, average week | 0.2 | `core/Tips.kt`, `ui/Insights.kt` | Forecast leaves out rent-sized payments |
| Search in plain words, #tags, bulk edit | 0.2 | `core/Search.kt`, `ui/Lists.kt` | |
| Change earlier payments of a shop too | 0.2 | `ui/State.kt` `saveTxn` | Offered, not automatic |
| Never record a shop, word rules | 0.2 | `ui/Upkeep.kt`, `WordRule` | Any-of words with one result, instead of PW's full rule language |
| Several at once | 0.2 | `core/Search.kt` `readSeveral` | |
| What Outgo read, and why not | 0.2 | `ui/Upkeep.kt` `LogScreen` | With reasons; unread bank messages kept 30 days |
| Removed payments | 0.2 | `ui/Upkeep.kt` | |
| Stopped catching, keep awake, maker steps | 0.2 | app `Upkeep.kt`, `ui/Upkeep.kt` | |
| Daily backup, password | 0.2 | app `Upkeep.kt` `Backups`, `Seal.kt` | Keeps 3 and the fullest |
| Evening or Sunday recap, widget, category on the notification | 0.2 | app `Upkeep.kt`, `Notifier.kt` | |

**Not built yet, and why**

| Feature | Why not | What it needs |
|---|---|---|
| Bank and UPI app statements (PDF) | Each layout must be tested on a real file | One statement from each bank or app, and a PDF library |
| Refund taken off its purchase's month | A refund already lowers the category it came from, in its own month | A link between two payments |
| One payment in two categories | Rare, and it changes every total | A table of parts |
| Teaching it a new message by tapping words | Sharing the message does it for everyone | PW's TeachState.kt is the model |
| Receipt photos | Storage and backup grow a lot | A folder next to the database |
| Goals, pots, net worth history, investments, tax | Planning, not tracking | A decision that Outgo should do this |
| Trips | Planned; `tripId` is reserved | SplitTrip's model |
| QR code to be paid | The UPI id in the reminder does most of it | A QR encoder |
| Names from contacts | One more permission for little | READ_CONTACTS |

**Left out on purpose:** reading the screen (Accessibility), which makes payment apps refuse to run; anything that needs the internet; AI;
badges, challenges and share cards; business profiles.
