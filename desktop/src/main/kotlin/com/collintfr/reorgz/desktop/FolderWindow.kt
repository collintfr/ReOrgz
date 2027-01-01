package com.collintfr.reorgz.desktop

import java.awt.EventQueue
import javax.swing.JFileChooser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lets the user choose a folder in a window. Returns null if they don't. */
suspend fun chooseFolder(title: String): String? = withContext(Dispatchers.IO) {
    var path: String? = null
    EventQueue.invokeAndWait {
        val window = JFileChooser(System.getProperty("user.home")).apply { dialogTitle = title; fileSelectionMode = JFileChooser.DIRECTORIES_ONLY }
        if (window.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) path = window.selectedFile.path
    }
    path
}
