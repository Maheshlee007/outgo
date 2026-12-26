# Where Outgo's code comes from

Outgo is free software under the GNU Affero General Public License v3.0 (see `LICENSE`). It stands on three open source apps.
Outgo is not made or endorsed by any of them.

| Project | What is used here | Licence |
|---|---|---|
| [PennyWise](https://github.com/sarim2000/pennywiseai-tracker) by Sarim Ahmed, commit `57ae9a0b` | `parser-core/`: the bank message parsers and their tests. The sources are copied unchanged on 26 December 2026; the build file is new, and tests that needed PennyWise's own documents or iPhone fixtures were left out. Credit card billing rules were a reference for `CardCycle.kt`; the rules and limits for repeating payments, bills that settle themselves, budget alerts and observations for `Repeats.kt` and `Tips.kt`. | AGPL-3.0, `LICENSE` |
| [JustMoney](https://github.com/iaryasharma/justmoney) by Arya Sharma, commit `8e9e9f51` | Ideas and patterns, rewritten in Kotlin: bank email reading, sender rules, reference number patterns, matching several alerts to one payment, reconnecting the notification listener, search in plain words, several payments in one line. | MIT, `licenses/JustMoney-MIT.txt` |
| [UPI Expense Tracker](https://github.com/xxwarwolfxx/UPI-Expense-Tracker) by Goushik, commit `0c9a46fc` | The starting list of Indian merchants and their categories in `Categories.kt`; rules for which message time to trust and for recognising a payment to yourself. | GPL-3.0, `licenses/UPI-Expense-Tracker-GPL-3.0.txt` |

Also included: the [Anek Latin](https://github.com/EkType/Anek) typeface by Ek Type (SIL Open Font License,
`licenses/AnekLatin-OFL.txt`) and icons from [Lucide](https://lucide.dev) (ISC, `licenses/Lucide-ISC.txt`).
