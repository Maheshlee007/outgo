package app.outgo.core

data class Category(val id: String, val label: String, val icon: String, val color: Long)

/** The order is the order of the picker: most used first. */
val BUILT_IN = listOf(
    Category("food", "Food", "utensils", 0xFFFF8A5C),
    Category("groceries", "Groceries", "basket", 0xFF6FD08C),
    Category("cafe", "Tea & café", "coffee", 0xFFD9A06B),
    Category("transport", "Transport", "car", 0xFF5CB8FF),
    Category("fuel", "Fuel", "fuel", 0xFFFF6B6B),
    Category("shopping", "Shopping", "bag", 0xFFF286C4),
    Category("bills", "Bills", "plug", 0xFFFFC857),
    Category("rent", "Rent", "key", 0xFF9C8CFF),
    Category("health", "Health", "heart", 0xFF4FD6C2),
    Category("subscriptions", "Subscriptions", "repeat", 0xFF7C9BFF),
    Category("fun", "Going out", "movie", 0xFFC77DFF),
    Category("travel", "Travel", "plane", 0xFF4CC9F0),
    Category("education", "Education", "cap", 0xFFA3C16D),
    Category("care", "Personal care", "scissors", 0xFFE5A4B4),
    Category("gifts", "Gifts", "gift", 0xFFFF9EAA),
    Category("other", "Other", "shapes", 0xFF9AA6C4),
)

private val COMPANY_WORDS = Regex("\\b(?:pvt|private|ltd|limited|india|llp|inc|technologies|payments?)\\b")

/** "swiggy@axb" and "SWIGGY LIMITED" are one shop to your rules. */
fun merchantKey(name: String): String =
    name.substringBefore('@').lowercase().replace(COMPANY_WORDS, " ").filter { it.isLetterOrDigit() }

/**
 * First match wins, so the specific word comes before the general one (instamart before swiggy, jiomart before jio).
 * The seed list is from UPI Expense Tracker (GPL-3.0), extended.
 */
private val WORDS: List<Pair<String, String>> = listOf(
    "groceries" to "instamart blinkit zepto bigbasket bbnow jiomart dmart avenuesupermart dunzo supermarket supermart kirana grocery groceries provision vegetable ratnadeep morestore naturesbasket freshtohome licious countrydelight milk dairy",
    "cafe" to "cafe chaayos chaipoint starbucks cafecoffeeday thirdwave bluetokai teastall teashop chai tea coffee juice",
    "food" to "swiggy zomato eatsure dominos mcdelivery mcdonald burgerking subway behrouz faasos freshmenu restaurant biryani pizza bakery kfc eatclub haldiram dhaba canteen tiffin foods kitchen sweets",
    "subscriptions" to "jiohotstar hotstar netflix spotify youtube primevideo appstore applecom googleplay googleone subscription zee5 sonyliv openai claude anthropic github",
    "education" to "byjus unacademy vedantu udemy coursera school college university tuition physicswallah",
    "fuel" to "indianoil hppetrol hpcl bpcl iocl fillingstation petrol fuel bharatpetroleum hindustanpetroleum",
    "transport" to "nammayatri rapido irctc redbus abhibus fastag metro travels uberindia uber olacabs olamoney ola toll parking apsrtc tsrtc ksrtc blusmart",
    "rent" to "nobroker rentpay housing houserent rent",
    "fun" to "bookmyshow pvr inox cinema movie cinepolis playo",
    "health" to "pharmeasy tata1mg 1mg netmeds medplus apollo pharmacy hospital clinic diagnostic medical dental chemist cultfit curefit gym",
    "travel" to "makemytrip goibibo cleartrip ixigo indigo airindia vistara spicejet akasa airbnb yatra hotel oyo resort",
    "care" to "salon spa parlour urbancompany barber lakme",
    "shopping" to "flipkart myntra meesho nykaa reliancedigital tatacliq decathlon croma amazon ajio ikea lenskart firstcry westside zudio maxfashion",
    "bills" to "bharatbillpay bbps electricity bescom tneb tsspdcl apspdcl msedcl broadband postpaid prepaid recharge tatasky tataplay hathway actfibernet actcorp vodafone airtel jio dth gas insurance lic bsnl",
).flatMap { (cat, words) -> words.split(' ').map { it to cat } }

fun guessCategory(merchant: String): String {
    val key = merchantKey(merchant)
    val words = merchant.lowercase().split(Regex("[^a-z0-9]+"))
    // Short words must stand alone: "chai" is a tea shop, Chaitanya is a person.
    return WORDS.firstOrNull { (w, _) -> if (w.length <= 4) w in words else w in key }?.second ?: "other"
}
