package ua.svitlo.app.background

/** Чи видно застосунок на екрані: тоді зміни видно й без сповіщення. */
object AppVisibility {
    @Volatile var visible = false
}
