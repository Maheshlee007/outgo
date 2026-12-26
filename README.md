# Outgo

**Pay however you like. Outgo notices and writes it down.**

An expense tracker for Android, made for India. It reads bank SMS, bank emails and payment app alerts on your phone, turns
each payment into an expense, and asks you to confirm it with one tap. No account, no ads, and no internet permission.

## What it does

- **Catches payments by itself**, also while the app is closed: UPI, debit and credit cards, net banking.
- **One payment, one entry.** The SMS, the email and the app alert for the same payment become one expense. You are asked once.
- **Ask or add.** Choose "Ask me first" or "Add it for me". Or let it add only the shops you trust.
- **Paid from and paid by are separate**, so a RuPay credit card used through UPI counts on the card's bill.
- **Credit card bills by their real dates.** Add the statement day and due day, and see each bill, its due date and your limit.
- **Doesn't count your own money twice.** Card bills, cash withdrawals, savings and transfers between your own accounts are kept but
  not added to spending.
- **Notices what is missing.** When your bank's balance fell by more than the alerts explain, it says how much. It also asks about
  double charges, and about money from someone who owes you.
- **Finds what repeats.** Subscriptions and autopay become reminders, and a bill is ticked off when its payment is seen.
- **Budgets that start on payday**, with what is safe to spend each day after bills, and a warning at 80%.
- **Search in plain words** ("swiggy last month", "over 500 #goa"), change many payments at once, and rules for shops and words.
- **Insights**: where it went, what is unusual, where the month is heading, and a ribbon that shows every day at a glance.
- **Dues.** Bills and subscriptions with reminders, money lent or borrowed with part payments, and splitting a payment with others.
- **What Outgo read** shows each alert and why it was or wasn't counted.
- **Home screen widget, lock, hidden amounts, light and dark, daily backup with a password, CSV.** Imports personal expenses, budget and lending from SplitTrip.

## Install on Android

Needs Android 8 or newer.

1. Open [Releases](../../releases/latest) on the phone and download `outgo-v….apk`.
2. Open the file. Allow installing from this source when Android asks.
3. Open Outgo and turn on **Bank SMS**, **App and email alerts** and **Tell me**.

**A switch is greyed out.** Android holds these back for apps from outside the Play Store. Open App info for Outgo, tap the
three dots at the top right, choose **Allow restricted settings**, and try again. The dots appear after you have tried once.

**Play Protect blocks the install.** In India it can block apps that read SMS or alerts when they are downloaded with a
browser, WhatsApp or a file manager. Installing from a computer with USB debugging on avoids that: `adb install outgo-v….apk`.
Read the code or build it yourself first if you are unsure; that is what the warning is for.

**Email alerts.** Your email must be registered with the bank, and notifications must be on for those mails in your mail app.
Several banks no longer send an SMS for payments up to ₹500, so this matters for small ones.

**Payments are missed after a while.** Xiaomi, Oppo, Vivo, Samsung and others stop apps in the background. Settings, **Keep Outgo
awake** shows what to change on your phone.

Updates install over the old version and keep your data. Turn on **Backup every day** in Settings: your data is on this phone only.

## iPhone

Not available yet. The app's code is written so that an iPhone version can share it, but none has been built or tested.
Apple does not let apps read SMS or other apps' notifications. An iPhone version could only get them through the Shortcuts app,
set up by hand, so it will miss some of what the Android version does.

## Good to know

- It can only record payments that something tells the phone about. A payment with no SMS, no email and no alert has to be added
  by hand: use **+**, the quick settings tile, or a long press on the app icon.
- A credit card bill here adds up the payments Outgo has seen. Check it against the bank's bill.
- Amounts are in rupees. For a purchase in another currency it asks once how many rupees it came to and works out the next ones.
- A bank can change its wording at any time. If a payment is missed, open an issue with the message, with account and
  reference numbers removed.

## Privacy

Messages are read on the phone and thrown away. Kept are the amount, name, time, account ending, balance and reference number. The one
exception is a bank message that looks like a payment but can't be read: its words are kept for 30 days so that you can check it. The app has
no internet permission, which you can check in App info. Android may include the app's data in your own phone backup, only when
that backup is encrypted with your screen lock.

## Build

JDK 21 and the Android SDK, then `./gradlew :app:assembleDebug`. Tests: `./gradlew :shared:jvmTest :parser-core:jvmTest`. The first one
also draws every screen into `shared/build/screens`. Every push is built and tested by GitHub Actions, including a run on an
Android emulator (`scripts/smoke-test.sh`). A tag `v1.2.3` publishes a release.

| Folder | What is in it |
|---|---|
| `shared` | Data, capture engine and all screens (Kotlin Multiplatform, Compose) |
| `app` | Android: SMS receiver, alert listener, notifications, reminders, lock |
| `parser-core` | Bank message parsers from PennyWise |

## Licence

AGPL-3.0. Outgo builds on PennyWise, JustMoney and UPI Expense Tracker: see [NOTICE.md](NOTICE.md).
