package com.galgame.portalvr.krkr

import java.io.File

/** The standard SDL entry point accepts a loose project directory or its main archive. */
internal object ClassicStartup {
    fun candidates(directory: File): List<File> {
        val files = directory.listFiles()?.filter {
            (it.name.endsWith(".xp3", true) || it.name.equals("startup.tjs", true)) && it.isFile && it.canRead()
        }.orEmpty()
        if (files.any { it.name.equals("startup.tjs", ignoreCase = true) }) return listOf(directory)
        val archives = files.filter { it.extension.equals("xp3", ignoreCase = true) }
            .sortedWith(compareBy<File> { it.name.lowercase() }.thenBy { it.name })
        for (name in listOf("data.xp3", "startup.xp3")) {
            archives.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { return listOf(it) }
        }
        return archives
    }
}
