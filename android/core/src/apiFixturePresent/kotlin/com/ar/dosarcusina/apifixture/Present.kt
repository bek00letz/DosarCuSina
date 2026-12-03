package com.ar.dosarcusina.apifixture

// A fixture of the Animal Sniffer check, never part of the app (core's build.gradle.kts): the same
// work as the lacking fixture, with what Android 11 has. The check must pass here.
fun writtenOut(codePoint: Int): String = String(Character.toChars(codePoint))
