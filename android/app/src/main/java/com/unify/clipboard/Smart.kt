package com.unify.clipboard

import com.unify.phone.webLink

private val phone = Regex("""^\+?[0-9(][0-9(). -]{7,24}[0-9]$""")
private val address =
    Regex(
        """(?i)^\d{1,6}[\s,]+[^\n]{1,100}\b(street|st|lane|ln|avenue|ave|road|rd|boulevard|blvd|drive|dr|way|place|court|ct)\b[^\n]{0,90}$"""
    )
private val code =
    Regex(
        """(?m)^\s*(?:\x60\x60\x60|def |function |fn |const |let |import |class |public |SELECT |#include )"""
    )

enum class Smart(val label: String) {
    WEB("Open in browser"),
    DIAL("Open dialer"),
    ADDRESS("Search Maps"),
    CODE("Copy clean code"),
}

fun smartAction(text: String): Smart? {
    val s = text.trim()
    return when {
        s == text && webLink(s) -> Smart.WEB
        phone.matches(s) && s.count { it.isDigit() } in 9..15 -> Smart.DIAL
        address.matches(s) -> Smart.ADDRESS
        code.containsMatchIn(s) -> Smart.CODE
        else -> null
    }
}

fun cleanCode(text: String): String {
    val s = text.trim()
    val fence = "\u0060\u0060\u0060"
    return if (s.startsWith(fence) && s.endsWith(fence) && s.contains('\n'))
        s.substringAfter('\n').removeSuffix(fence).trimEnd()
    else s
}
