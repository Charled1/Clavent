package dev.clavent.budget

/** A [Pool] with only the numbers a test cares about. */
fun testPool(
    spendable: Long = 0,
    limit: Long = 0,
    todayLeft: Long = limit,
    known: Boolean = true,
    shortfall: Long = 0,
    savingShare: Long = 0,
    daysLeft: Int = 10,
) = Pool(
    carried = 0,
    income = 0,
    out = 0,
    fixedLeft = 0,
    fixedLeftCount = 0,
    savingShare = savingShare,
    savingMoved = 0,
    spendable = spendable,
    shortfall = shortfall,
    daysLeft = daysLeft,
    limit = limit,
    todaySpent = limit - todayLeft,
    todayLeft = todayLeft,
    known = known,
)
