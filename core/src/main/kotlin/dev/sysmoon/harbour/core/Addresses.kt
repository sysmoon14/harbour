package dev.sysmoon.harbour.core

private val SCHEME = Regex("^https?://", RegexOption.IGNORE_CASE)

/** A server's address as somebody typed it on a phone, made whole. Most leave off the start, and that means the plain kind, as it's what anything at home answers to. */
fun address(typed: String): String = typed.trim().trimEnd('/').let { if (it.isEmpty() || SCHEME.containsMatchIn(it)) it else "http://$it" }
