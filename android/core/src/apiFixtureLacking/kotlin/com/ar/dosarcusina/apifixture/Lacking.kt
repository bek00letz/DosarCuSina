package com.ar.dosarcusina.apifixture

// A fixture of the Animal Sniffer check, never part of the app (core's build.gradle.kts):
// Java 11's Character.toString(int), which runs on the JVM but isn't in Android 11. The check
// must find it here, or animalsnifferSelfTest fails.
fun writtenOut(codePoint: Int): String = Character.toString(codePoint)
