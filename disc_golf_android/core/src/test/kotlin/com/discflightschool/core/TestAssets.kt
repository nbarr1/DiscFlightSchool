package com.discflightschool.core

import java.io.File

internal object TestAssets {
    fun dataFile(name: String): File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .flatMap { dir ->
                sequenceOf(
                    File(dir, "app/src/main/assets/data/$name"),
                    File(dir, "disc_golf_android/app/src/main/assets/data/$name"),
                )
            }
            .first { it.isFile }

    fun readDataText(name: String): String = dataFile(name).readText()
}
